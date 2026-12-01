# Local JSON viewer

Uses JSONEditor 10.4.3 (Apache-2.0), including its Ace highlighter, tree UI,
folding and read-only support. https://github.com/josdejong/jsoneditor

Build: `npm ci --ignore-scripts`, then `npm run build` in this directory.
Generated assets and complete dependency notices are bundled with the APK.
Two npm packages omit separate license files; their published license
declarations and author attribution are recorded in `licenses/`.

The Android viewer reads the original file, never the old ebook conversion.
All assets are local; requests outside the viewer asset paths are rejected.
JSON is data, never inserted as HTML. The CSP permits data scripts because
Ace's bundled JSON worker imports its bundled source through a data URL.
Strict JSON syntax validation uses JSON.parse. Unsafe integer/overflow values
force original-source mode to avoid showing rounded values in the tree.
No writing, translation, speech, or reading theme controls are exposed.

Source mode offers Beautify/Restore, using Microsoft's jsonc-parser 3.3.1
(MIT) whitespace formatter. It preserves duplicate keys, numeric tokens and
string escapes, and never writes back. Folding buttons appear only in tree mode.

Regression: `node scripts/test-json-viewer.cjs` from repository root.
