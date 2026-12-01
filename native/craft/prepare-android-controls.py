"""Apply after prepare-*.py, once. Shared native controls and isolated edit/read modes."""
from pathlib import Path
import sys, re
root=Path(sys.argv[1]); kind=sys.argv[2]
def edit(path, old, new):
    p=root/path; s=p.read_text(); assert old in s,(path,old[:100]); p.write_text(s.replace(old,new))
def strip_panel(path, panel, end):
    p=root/path;s=p.read_text();a=s.index(panel);b=s.index(end,a);p.write_text(s[:a]+s[b:])
ui=root/'crates/ui-egui'
(ui/'src/android.rs').write_text(Path(__file__).with_name('android-bridge.rs').read_text())
with (ui/'src/lib.rs').open('a') as f:f.write('\n#[cfg(target_arch = "wasm32")]\npub mod android;\n#[cfg(not(target_arch = "wasm32"))]\npub mod android { pub fn editing() -> bool { true } }\n')
edit('crates/ui-egui/Cargo.toml','[dependencies]','[dependencies]\n')
p=ui/'Cargo.toml';s=p.read_text()
if not re.search(r'^base64\s*=',s,re.M):s=s.replace('[dependencies]','[dependencies]\nbase64 = "0.22"')
# These browser-only dependencies already occur in some upstream UI crates.
if not re.search(r'^js-sys\s*=',s,re.M):s+='\n[target.\'cfg(target_arch = "wasm32")\'.dependencies.js-sys]\nversion = "0.3"\n'
if not re.search(r'^wasm-bindgen\s*=',s,re.M):s+='\n[target.\'cfg(target_arch = "wasm32")\'.dependencies.wasm-bindgen]\nversion = "0.2"\n'
if re.search(r'^web-sys\s*=',s,re.M):
    s=re.sub(r'(web-sys\s*=\s*\{[^\n]*features\s*=\s*\[)',r'\1"MessageEvent", "Window", "Location", "EventTarget", ',s)
else:s+='\n[target.\'cfg(target_arch = "wasm32")\'.dependencies.web-sys]\nversion = "0.3"\nfeatures = ["MessageEvent", "Window", "Location", "EventTarget"]\n'
p.write_text(s)

if kind=='word':
    edit('crates/engine/src/session.rs','pub struct Session {','pub struct Session {\n    pub reader_mode: bool,')
    edit('crates/engine/src/session/lifecycle.rs','        Session {\n','        Session {\n            reader_mode: cfg!(target_arch = "wasm32"),\n')
    for p in (root/'crates/engine/src/session').glob('*.rs'):
        s=p.read_text(); p.write_text(s.replace('let Session {', 'let Session { reader_mode: _, '))
    edit('crates/engine/src/session/run.rs','cfg!(target_arch = "wasm32") && !Self::reader_allows(id)','self.reader_mode && !Self::reader_allows(id)')
    edit('crates/engine/src/session/run.rs','matches!(id, "file.open"', 'matches!(id, "caret.pageUp" | "caret.pageDown" | "file.open"')
    edit('crates/ui-egui/src/app/commands.rs','cfg!(target_arch = "wasm32") && !wordcraft_engine::Session::reader_allows(id)','self.session.reader_mode && !wordcraft_engine::Session::reader_allows(id)')
    strip_panel('crates/ui-egui/src/app/frame.rs','            egui::Panel::top("reader_tools")','            egui::CentralPanel::default()')
    # Preserve the exact reader layout; only editing enables input, carets and handles.
    for path in ['crates/ui-egui/src/canvas.rs','crates/ui-egui/src/canvas/input.rs','crates/ui-egui/src/canvas/context_menu.rs']:
        p=root/path;s=p.read_text()
        s=s.replace('!cfg!(target_arch = "wasm32")', '!app.session.reader_mode')
        # Leave constant geometry (GAP) alone: it has no app.
        s=s.replace('if cfg!(target_arch = "wasm32") { return', 'if app.session.reader_mode { return')
        s=s.replace('cfg!(target_arch = "wasm32") && !app.canvas.reader_select','app.session.reader_mode && !app.canvas.reader_select')
        p.write_text(s)
    edit('apps/wordcraft-web/src/web.rs','raw.events.retain(|e| !matches!(e, egui::Event::Text(_) | egui::Event::Paste(_) | egui::Event::Cut | egui::Event::Ime(_)));','if self.app.session.reader_mode { raw.events.retain(|e| !matches!(e, egui::Event::Text(_) | egui::Event::Paste(_) | egui::Event::Cut | egui::Event::Ime(_))); }')
    edit('crates/ui-egui/src/app.rs','    pub fn ui(&mut self, ui: &mut egui::Ui) {','    pub fn ui(&mut self, ui: &mut egui::Ui) {\n        #[cfg(target_arch = "wasm32")] self.android_commands(ui.ctx());')
elif kind=='grid':
    edit('crates/ui-egui/src/app.rs','        if self.session.reader_mode {\n            self.editor = None;','        if cfg!(target_arch = "wasm32") {\n            if self.session.reader_mode { self.editor = None; }')
    strip_panel('crates/ui-egui/src/app.rs','        let mut copy = false;','        let sheets: Vec<String>')
    edit('crates/ui-egui/src/app.rs','        self.editor = None;\n    }\n}', '        if self.session.reader_mode { self.editor = None; }\n    }\n}')
    # Native sheet navigation replaces the canvas toolbar as well.
    strip_panel('crates/ui-egui/src/app.rs','        let sheets: Vec<String>','        egui::CentralPanel::default()')
    edit('crates/ui-egui/src/app.rs','    fn reader_ui(&mut self, ui: &mut egui::Ui) {','    fn reader_ui(&mut self, ui: &mut egui::Ui) {\n        #[cfg(target_arch = "wasm32")] self.android_commands(ui.ctx());')
elif kind=='deck':
    strip_panel('crates/ui-egui/src/app.rs','        let (current, count) = self.session.active().map','        egui::CentralPanel::default()')
    edit('crates/ui-egui/src/app.rs','    fn reader_ui(&mut self, ui: &mut egui::Ui) {','    fn reader_ui(&mut self, ui: &mut egui::Ui) {\n        #[cfg(target_arch = "wasm32")] self.android_commands(ui.ctx());')
    edit('crates/ui-egui/src/app.rs','            let Some(d) = self.session.active() else { return };','            #[cfg(target_arch = "wasm32")] if crate::android::editing() { canvas::show(self, ui); return; }\n            let Some(d) = self.session.active() else { return };')
    edit('apps/deckcraft-web/src/web.rs','        let _ = ctx;\n        raw.events.retain','        if deckcraft_ui_egui::android::editing() { self.app.raw_input_hook(ctx, raw); return; }\n        raw.events.retain')
elif kind=='pdf':
    strip_panel('crates/ui-egui/src/app.rs','            egui::Panel::top("reader_tools")','            egui::CentralPanel::default()')
    edit('crates/ui-egui/src/app.rs','        let ctx = ui.ctx().clone();\n        i18n::set_current','        #[cfg(target_arch = "wasm32")] self.android_commands(ui.ctx());\n        let ctx = ui.ctx().clone();\n        i18n::set_current')
    edit('crates/ui-egui/src/app.rs','if self.mode != Mode::Read { self.enter_mode(Mode::Read); self.quick_tool = QuickTool::Hand; }','if !crate::android::editing() && self.mode != Mode::Read { self.enter_mode(Mode::Read); self.quick_tool = QuickTool::Hand; }')
    edit('crates/ui-egui/src/app.rs','if cfg!(target_arch = "wasm32") {\n            raw.events.retain','if cfg!(target_arch = "wasm32") && !crate::android::editing() {\n            raw.events.retain')
    edit('crates/ui-egui/src/commands.rs','if cfg!(target_arch = "wasm32") && !matches!(id,','if cfg!(target_arch = "wasm32") && !crate::android::editing() && !matches!(id,')
    edit('crates/ui-egui/src/canvas.rs','!cfg!(target_arch = "wasm32") && doc.allows_', 'crate::android::editing() && doc.allows_')
    # No browser-side save dialogs: native export is the only save route.

app={'word':'WordApp','grid':'SheetApp','deck':'SlideApp','pdf':'PdfCraftApp'}[kind]
handler=Path(__file__).with_name('android-'+kind+'.rs').read_text()
with (ui/'src/android.rs').open('a') as f:f.write('\n'+handler)
print('Android controls applied:',kind)

if kind == "word":
    import subprocess
    subprocess.run([sys.executable, str(Path(__file__).with_name("prepare-word-insertion.py")), str(root)], check=True)
    subprocess.run([sys.executable, str(Path(__file__).with_name("prepare-word-pinch.py")), str(root)], check=True)
    subprocess.run([sys.executable, str(Path(__file__).with_name("prepare-mobile-selection.py")), str(root)], check=True)
elif kind in ("pdf", "deck", "grid"):
    import subprocess
    subprocess.run([sys.executable, str(Path(__file__).with_name("prepare-mobile-pinch.py")), str(root), kind], check=True)
