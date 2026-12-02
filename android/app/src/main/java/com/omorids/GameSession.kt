package com.omorids

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.Display
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Where the game lives on the device, its key, and the server both screens load from.
 * Shared by the launcher, the game and the bottom screen (one process).
 *
 *   <app files>/OMORI/www/...      the user's game (copied in, or downloaded from Steam)
 *   <app files>/OMORI/.appdata/    the game's own data (achievements.json, ...)
 *   <app files>/omori.key          the 32-character launch key (looked up from Steam, see Steam.ensureKey)
 */
object GameSession {
    @Volatile var server: GameServer? = null
    /** A folder copy is running (launcher). */
    @Volatile var importing = false

    fun baseDir(ctx: Context): File = ctx.getExternalFilesDir(null) ?: ctx.filesDir
    fun gameDir(ctx: Context) = File(baseDir(ctx), "OMORI")
    fun keyFile(ctx: Context) = File(baseDir(ctx), "omori.key")
    private fun downloadMarker(ctx: Context) = File(gameDir(ctx), ".omorids-downloading")

    /** A complete game is on the device (not a Steam download that's still in progress). */
    fun hasGame(ctx: Context) = File(gameDir(ctx), "www/data/System.KEL").isFile && !downloadMarker(ctx).exists()

    /** A Steam download was started and hasn't finished (can be resumed). */
    fun downloadIncomplete(ctx: Context) = downloadMarker(ctx).exists()

    fun setDownloading(ctx: Context, on: Boolean) {
        val m = downloadMarker(ctx)
        if (on) { m.parentFile?.mkdirs(); m.writeText("1") } else m.delete()
        keyCache = null
    }

    fun key(ctx: Context): String =
        keyFile(ctx).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.length == 32 } ?: ""

    /** Decrypts one of the game's AES-CTR files (16-byte IV, then data). */
    private fun decrypt(file: File, key: String): ByteArray {
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(bytes.copyOfRange(0, 16)))
        return cipher.doFinal(bytes, 16, bytes.size - 16)
    }

    private fun systemJson(ctx: Context, key: String = key(ctx)): JSONObject? = runCatching {
        if (key.isEmpty()) return null
        JSONObject(String(decrypt(File(gameDir(ctx), "www/data/System.KEL"), key), Charsets.UTF_8))
    }.getOrNull()

    /** (key, System.KEL size, mtime) -> works? The launcher asks often; decrypting each time is wasteful. */
    @Volatile private var keyCache: Pair<String, Boolean>? = null

    /** True when the key really opens this copy of the game. */
    fun keyWorks(ctx: Context, key: String = key(ctx)): Boolean {
        if (!hasGame(ctx) || key.isEmpty()) return false
        val sys = File(gameDir(ctx), "www/data/System.KEL")
        val id = "$key:${sys.length()}:${sys.lastModified()}"
        keyCache?.let { if (it.first == id) return it.second }
        val ok = systemJson(ctx, key) != null
        keyCache = id to ok
        return ok
    }

    /** The game's image key (for drawing game art outside the game: launcher, bottom screen). */
    fun imageKey(ctx: Context): String? = if (!keyWorks(ctx)) null else systemJson(ctx)?.let {
        if (it.optBoolean("hasEncryptedImages")) it.optString("encryptionKey") else ""
    }

    fun saveKey(ctx: Context, key: String): Boolean {
        val k = key.trim().removePrefix("--")
        if (k.length != 32 || !keyWorks(ctx, k)) return false
        keyFile(ctx).writeText(k)
        refresh(ctx)
        return true
    }

    /** (Re)builds the server; without a game it still serves our own pages. */
    fun refresh(ctx: Context): GameServer {
        keyCache = null
        val fs = if (hasGame(ctx)) GameFs(gameDir(ctx)) else null
        val key = key(ctx)
        return GameServer(ctx.assets, fs, if (key.isEmpty()) emptyList() else listOf("--$key"),
            File(ctx.filesDir, "achicons")).also { server = it }
    }

    fun server(ctx: Context): GameServer = server ?: refresh(ctx)
}

/** Opening the bottom-screen companion (from the launcher or the game). */
object BottomScreen {
    fun open(activity: Activity) {
        if (activity.isFinishing || CompanionBus.companionActivity != null) return
        val dm = activity.getSystemService(DisplayManager::class.java)
        val target = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
            ?: dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
            ?: return
        activity.startActivity(
            Intent(activity, CompanionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ActivityOptions.makeBasic().setLaunchDisplayId(target.displayId).toBundle(),
        )
        // Launching on the bottom display focuses it, which would send controller keys there.
        // A finish-at-once activity on the top display takes focus back.
        activity.window.decorView.postDelayed({
            if (activity.isFinishing) return@postDelayed
            activity.startActivity(
                Intent(activity, FocusTrampolineActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION),
                ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle(),
            )
        }, 400)
    }

    fun close() { CompanionBus.companionActivity?.finish() }
}
