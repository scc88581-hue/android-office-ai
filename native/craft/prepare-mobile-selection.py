"""Reproducible touch-selection overlay for the pinned WordCraft source."""
from pathlib import Path
import sys

root = Path(sys.argv[1])
canvas = root / 'crates/ui-egui/src/canvas.rs'
s = canvas.read_text()
def edit(old, new):
    global s
    if new in s:
        return
    assert s.count(old) == 1, old
    s = s.replace(old, new)
edit('mod input;', 'mod input;\nmod mobile_selection;')
edit('    if app.session.reader_mode && !app.canvas.reader_select { return; }',
     '    if mobile_selection::pointer(app, ui, resp, layout, rects, geo.scale) { return; }\n    if app.session.reader_mode && !app.canvas.reader_select { return; }')
edit('        // Caret.\n', '        mobile_selection::paint(app, ui, &layout, &rects, geo.scale);\n        // Caret.\n')
edit('    let hand_delta = if app.session.reader_mode && !app.canvas.reader_select {',
     '    let hand_delta = if app.session.reader_mode && !app.canvas.dragging && ui.input(|i| i.multi_touch().is_none()) {')
canvas.write_text(s)
(canvas.parent / 'canvas/mobile_selection.rs').write_text(Path(__file__).with_name('word-mobile-selection.rs').read_text())
