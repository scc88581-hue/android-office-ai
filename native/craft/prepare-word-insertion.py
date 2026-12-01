"""Apply after Android controls. Idempotent mobile insertion-mode pointer patch."""
from pathlib import Path
import sys

root = Path(sys.argv[1])
# Pointer hit testing uses caret.set before select.word and while dragging.
# It changes selection only; blocking it in reader mode selects the old caret.
p = root / 'crates/engine/src/session/run.rs'
s = p.read_text()
old = 'matches!(id, "caret.pageUp"'
new = 'matches!(id, "caret.set" | "caret.pageUp"'
if new not in s:
    assert s.count(old) == 1
    p.write_text(s.replace(old, new, 1))
p = root / 'crates/ui-egui/src/canvas/input.rs'
s = p.read_text()
anchor = '    if handle_completed_click(app, &pointer) {'
patch = '''    // Android insertion mode: touch places a caret, never grows a selection.
    if cfg!(target_arch = "wasm32") && !app.session.reader_mode && !app.canvas.reader_select {
        app.canvas.dragging = false;
        app.canvas.column_drag = None;
        app.canvas.unit_drag = None;
        app.canvas.last_press = None;
        if ui.input(|i| i.pointer.primary_pressed()) && resp.contains_pointer() {
            if let Some(pos) = layout.hit(page, x, y, story) {
                let pj = serde_json::to_value(&pos).unwrap_or_default();
                let _ = app.run("caret.set", json!({"pos": pj, "extend": false}));
                app.session.page_hint = page;
                app.canvas.caret_visible_since = crate::now_ms();
            }
        }
        return;
    }
'''
if patch not in s:
    assert anchor in s
    p.write_text(s.replace(anchor, patch + anchor))
p = root / 'crates/ui-egui/src/android.rs'
s = p.read_text()
s = s[:s.index('impl crate::WordApp')] + Path(__file__).with_name('android-word.rs').read_text()
p.write_text(s)
