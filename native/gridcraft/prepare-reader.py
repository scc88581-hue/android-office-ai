from pathlib import Path
import sys
root=Path(sys.argv[1])
def edit(path, old, new):
 p=root/path;s=p.read_text();assert old in s,path;p.write_text(s.replace(old,new,1))
edit('crates/engine/src/lib.rs','pub struct Session {','pub struct Session {\n    pub reader_mode: bool,')
gate='''    pub fn reader_allows(id: &str) -> bool {
        matches!(id, "file.open" | "selection.set" | "selection.move" | "selection.extend" | "sheet.activate" | "sheet.next" | "sheet.previous" | "edit.copy" | "edit.find" | "view.zoom" | "view.zoom100" | "view.zoomToSelection")
    }
'''
edit('crates/engine/src/lib.rs','    pub fn execute(&mut self, id: &str, params: Json) -> Result<Json> {',gate+'''    pub fn execute(&mut self, id: &str, params: Json) -> Result<Json> {
        if self.reader_mode && !Self::reader_allows(id) {
            return Err(EngineError::Disabled(id.into(), "Read-only viewer".into()));
        }
''')
edit('crates/ui-egui/src/app/commands.rs','    pub fn run(&mut self, id: &str, params: Json) -> Result<Json, String> {','''    pub fn run(&mut self, id: &str, params: Json) -> Result<Json, String> {
        if self.session.reader_mode && !gridcraft_engine::Session::reader_allows(id) { return Err("Read-only viewer".into()); }
''')
edit('crates/ui-egui/src/app/commands.rs','    pub fn run_or_alert(&mut self, id: &str, params: Json) {','''    pub fn run_or_alert(&mut self, id: &str, params: Json) {
        if self.session.reader_mode && !gridcraft_engine::Session::reader_allows(id) { return; }
''')
edit('crates/ui-egui/src/app/editing.rs','    pub fn begin_edit(&mut self, text: Option<String>, from_formula_bar: bool) {','''    pub fn begin_edit(&mut self, text: Option<String>, from_formula_bar: bool) {
        if self.session.reader_mode { return; }
''')
edit('crates/ui-egui/src/app.rs','        let t0 = now_ms();','''        if self.session.reader_mode {
            self.editor = None;
            self.reader_ui(ui);
            return;
        }
        let t0 = now_ms();''')
# Custom compact UI has no file pickers, branding, ribbon, save controls, or editing dialogs.
p=root/'crates/ui-egui/src/app.rs';s=p.read_text();s+='''
impl SheetApp {
    fn reader_ui(&mut self, ui: &mut egui::Ui) {
        let mut copy = false;
        let mut zoom = None;
        egui::Panel::top("reader_tools").min_size(48.0).show(ui, |ui| {
            ui.spacing_mut().interact_size.y = 40.0;
            ui.horizontal_wrapped(|ui| {
                ui.label("只读");
                if ui.button("缩小").clicked() { zoom = Some(-25i32); }
                if ui.button("放大").clicked() { zoom = Some(25i32); }
                if ui.button("100%").clicked() { let _ = self.run("view.zoom100", json!({})); }
                if ui.button("复制选区").clicked() { copy = true; }
            });
        });
        if let Some(delta) = zoom {
            let current = self.session.active().and_then(|d| d.wb.active()).map(|s| s.zoom).unwrap_or(100);
            let _ = self.run("view.zoom", json!({"percent": (i32::from(current) + delta).clamp(25, 400)}));
        }
        if copy { let _ = self.run("edit.copy", json!({})); }
        let sheets: Vec<String> = self.session.active().map(|d| d.wb.sheets.iter().map(|s| s.name.clone()).collect()).unwrap_or_default();
        let active = self.session.active().map(|d| d.wb.active_sheet()).unwrap_or(0);
        egui::Panel::bottom("reader_sheets").min_size(48.0).show(ui, |ui| {
            ui.spacing_mut().interact_size.y = 40.0;
            egui::ScrollArea::horizontal().show(ui, |ui| { ui.horizontal(|ui| {
                for (index, name) in sheets.iter().enumerate() {
                    if ui.selectable_label(index == active, name).clicked() { let _ = self.run("sheet.activate", json!({"sheet": index})); }
                }
            }); });
        });
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(theme::Tokens::get(ui.ctx()).grid_bg)).show(ui, |ui| { grid::show(self, ui); });
        self.editor = None;
    }
}
''';p.write_text(s)
edit('apps/gridcraft-web/src/web.rs','                    let mut app = SheetApp::new(session, services);','''                    let mut app = SheetApp::new(session, services);
                    app.session.reader_mode = true;
                    app.ui.autosave = false;
''')
edit('apps/gridcraft-web/src/web.rs','                    let mut prefs = crate::prefs::PrefsSync::new(stored_ui, stored_prefs);','''                    app.ui.language = gridcraft_ui_egui::i18n::Language::Zh;
                    app.ui.autosave = false;
                    let mut prefs = crate::prefs::PrefsSync::new(stored_ui, stored_prefs);''')
edit('crates/ui-egui/src/theme/font_setup.rs','    append_craft_faces(&mut fonts);','''    append_craft_faces(&mut fonts);
    #[cfg(target_arch = "wasm32")]
    {
        let name = "reader-lxgw".to_string();
        fonts.font_data.insert(name.clone(), Arc::new(FontData::from_static(include_bytes!(env!("READER_CJK_FONT")))));
        for chain in fonts.families.values_mut() { chain.push(name.clone()); }
    }
''')
# Add an explicit document-open acknowledgement, separate from engine-ready.
edit('crates/ui-egui/src/app/files.rs','                    self.show_open_warnings(&r);','''                    self.show_open_warnings(&r);
                    log::info!("EPUB_GRID_LOADED");''')
edit('crates/ui-egui/src/app/files.rs','                Err(e) => self.message = Some(("GridCraft".into(), clean_error(&e))),','''                Err(e) => { log::error!("EPUB_GRID_FAILED: {}", clean_error(&e)); self.message = Some(("GridCraft".into(), clean_error(&e))); },''')
edit('apps/gridcraft-web/index.html','  <link data-trunk rel="icon" href="../../assets/app-icon/gridcraft.ico" />','')
edit('apps/gridcraft-web/index.html','<title>GridCraft</title>','<title>表格阅读</title>')
edit('apps/gridcraft-web/index.html','Loading GridCraft&hellip;','正在加载表格引擎…')
# wasm-opt is optional for the trial build; R8 remains enabled for Android.
edit('apps/gridcraft-web/index.html',' data-wasm-opt="z"','')
print('Applied read-only Android overlay')

edit('crates/ui-egui/src/app/files.rs', '        for (name, bytes) in arrived {\n            let b64 = gridcraft_engine::io::base64_encode(&bytes);', '        for (name, bytes) in arrived {\n            if self.session.reader_mode {\n                // Reader mode has exactly one document, while the renderer/font atlas stays warm.\n                // Close via the engine API so windows, undo groups and references are released.\n                while !self.session.documents().is_empty() { self.session.close_document(0); }\n                self.session.journal.clear();\n                self.editor = None;\n                self.notice = None;\n            }\n            let b64 = gridcraft_engine::io::base64_encode(&bytes);')
edit('crates/ui-egui/src/app/files.rs', '                    self.open_dialog("openPassword", json!({"name": name, "base64": b64}));', '                    if self.session.reader_mode {\n                        log::error!("EPUB_GRID_FAILED: password-protected workbook");\n                    } else {\n                        self.open_dialog("openPassword", json!({"name": name, "base64": b64}));\n                    }')
edit('crates/ui-egui/src/app/files.rs', 'log::info!("EPUB_GRID_LOADED");', 'log::info!("EPUB_GRID_LOADED documents={}", self.session.documents().len());')
