/*
 * OMORI DS: minimal loader for OneLoader-style mods (www/mods/<id>/mod.json).
 * Runs after js/main.js, i.e. after all game plugins, like OneLoader's plugin injection.
 *
 * Supported for now: "files.plugins" (JS plugins). Asset/data/map replacements and image
 * deltas are not applied yet; mods that need them are loaded for their plugins only and
 * the rest is logged.
 * Disable a mod by setting its id to false in www/save/mods.json (same file OneLoader uses).
 */
(function () {
    'use strict';
    var fs = require('fs');
    var path = require('path');
    var base = path.dirname(process.mainModule.filename);
    var modsDir = base + '/mods';
    var log = function (m) { try { window.__dsNative.log('[mods] ' + m); } catch (e) { } };

    var enabled = {};
    try { enabled = JSON.parse(fs.readFileSync(base + '/save/mods.json', 'utf8')) || {}; } catch (e) { }

    var ids = [];
    try { ids = fs.readdirSync(modsDir); } catch (e) { return; }

    ids.forEach(function (dir) {
        var root = modsDir + '/' + dir;
        var manifest;
        try { manifest = JSON.parse(fs.readFileSync(root + '/mod.json', 'utf8')); } catch (e) { return; }
        var id = manifest.id || dir;
        if (id === 'oneloader' || enabled[id] === false) return;

        var files = manifest.files || {};
        var plugins = files.plugins || [];
        // The app has its own widescreen (widescreen.js). Another widescreen plugin on top of it
        // would shift everything twice, so those are skipped.
        plugins = plugins.filter(function (rel) {
            if (/widescreen/i.test(rel) || /widescreen/i.test(id)) { log('skipped ' + id + ': ' + rel + ' (the app has its own widescreen)'); return false; }
            return true;
        });
        plugins.forEach(function (rel) {
            var file = root + '/' + rel;
            try {
                var src = fs.readFileSync(file, 'utf8');
                var s = document.createElement('script');
                s.text = src + '\n//# sourceURL=mods/' + dir + '/' + rel;
                document.body.appendChild(s);
                log('loaded ' + id + ': ' + rel);
            } catch (e) {
                log('failed ' + id + ': ' + rel + ' (' + e.message + ')');
            }
        });
        ['assets', 'files', 'maps', 'text', 'data'].forEach(function (k) {
            if (files[k] && files[k].length) log(id + ': "' + k + '" entries are not supported yet, skipped');
        });
        if (manifest.image_deltas && manifest.image_deltas.length) log(id + ': image deltas not supported yet, skipped');
    });
})();
