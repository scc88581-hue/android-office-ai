from pathlib import Path
import sys, re
root=Path(sys.argv[1])
def edit(path,old,new):
    p=root/path
    s=p.read_text()
    assert old in s,(path,old[:80])
    p.write_text(s.replace(old,new,1))
p=root/'crates/fonts/build.rs'
p.write_text(p.read_text().replace('let wasm = std::env::var("CARGO_CFG_TARGET_ARCH").is_ok_and(|a| a == "wasm32");','let wasm = false;'))
edit('apps/pdfcraft-web/Cargo.toml','[dependencies]','[dependencies]\nlog = { workspace = true }')
edit('apps/pdfcraft-web/src/main.rs','fn main() {','fn main() {\n    eframe::WebLogger::init(log::LevelFilter::Info).ok();')
edit('apps/pdfcraft-web/src/main.rs','                    Ok(Box::new(app))','''                    app.host_save = None;
                    app.host_dirty = None;
                    Ok(Box::new(app))''')
edit('crates/ui-egui/src/app.rs','''                let activate = !self.startup_superseded;
                if let Err(e) = self.open_bytes_with_focus(&name, None, bytes, activate) {
                    self.notify_fmt("Couldn't open {name}: {e}", &[("name", &name), ("e", &e)]);
                }''','''                while !self.views.is_empty() { self.close_tab(0); }
                self.password_prompt = None;
                match self.open_bytes_with_focus(&name, None, bytes, true) {
                    Ok(()) if !self.views.is_empty() => {
                        self.enter_mode(Mode::Read);
                        if let Some(i) = self.active { self.views[i].set_fit(canvas::Fit::Width); }
                        log::info!("EPUB_CRAFT_LOADED documents={}", self.views.len());
                    }
                    Ok(()) => { self.password_prompt = None; log::error!("EPUB_CRAFT_FAILED: Password-protected or unsupported PDF"); }
                    Err(e) => log::error!("EPUB_CRAFT_FAILED: {e}"),
                }''')
edit('crates/ui-egui/src/app.rs','''        if self.full_screen && self.active.is_some() {''','''        if cfg!(target_arch = "wasm32") {
            self.enter_mode(Mode::Read);
            egui::Panel::top("reader_tools").show(ui, |ui| {
                ui.spacing_mut().interact_size.y = 40.0;
                ui.horizontal_wrapped(|ui| {
                    if let Some(i) = self.active {
                        let view = &mut self.views[i];
                        if ui.button("上一页").clicked() { view.step_page(false); }
                        ui.label(format!("{}", view.current + 1));
                        if ui.button("下一页").clicked() { view.step_page(true); }
                        if ui.button("−").clicked() { view.zoom_step(false); }
                        if ui.button("＋").clicked() { view.zoom_step(true); }
                        if ui.button("适合宽度").clicked() { view.set_fit(canvas::Fit::Width); }
                        if ui.button("复制").clicked() { self.execute("edit.copy"); }
                    }
                });
            });
            egui::CentralPanel::default().frame(egui::Frame::NONE.fill(egui::Color32::WHITE)).show(ui, |ui| {
                if let Some(i) = self.active { canvas::document_area(self, i, ui); }
            });
            self.finish_render_frame(&ctx);
            return;
        }
        if self.full_screen && self.active.is_some() {''')
edit('crates/ui-egui/src/app.rs','''    fn raw_input_hook(&mut self, ctx: &egui::Context, raw: &mut egui::RawInput) {''','''    fn raw_input_hook(&mut self, ctx: &egui::Context, raw: &mut egui::RawInput) {
        if cfg!(target_arch = "wasm32") {
            raw.events.retain(|e| !matches!(e, egui::Event::Text(_) | egui::Event::Paste(_) | egui::Event::Cut | egui::Event::Ime(_)));
            raw.dropped_files.clear();
        }''')
edit('crates/ui-egui/src/commands.rs','''    pub fn execute(&mut self, id: &str) -> bool {''','''    pub fn execute(&mut self, id: &str) -> bool {
        if cfg!(target_arch = "wasm32") && !matches!(id, "edit.copy" | "edit.select_all" | "view.previous_view" | "view.next_view") { return false; }''')
for name,method in [('allowed','annotation'),('can_fill','form_filling'),('can_crop','assembly'),('can_modify','modification')]:
    edit('crates/ui-egui/src/canvas.rs',f'let {name} = doc.allows_{method}();',f'let {name} = !cfg!(target_arch = "wasm32") && doc.allows_{method}();')
edit('crates/ui-egui/src/canvas.rs','''    resp.context_menu(|ui| {''','''    resp.context_menu(|ui| {
        if cfg!(target_arch = "wasm32") { return; }''')
p=root/'apps/pdfcraft-web/index.html'
s=p.read_text().replace(' data-wasm-opt="z"','')
s=re.sub(r'<link[^>]+rel="icon"[^>]*>', '', s).replace('<title>PdfCraft</title>','<title>PDF 阅读</title>')
p.write_text(s)

edit('crates/ui-egui/src/canvas.rs','const SIDE: f32 = 70.0;','const SIDE: f32 = if cfg!(target_arch = "wasm32") { 2.0 } else { 70.0 };')

# Touch-first PDF navigation; selection is an explicit opt-in tool.
edit('crates/ui-egui/src/app.rs','                        self.enter_mode(Mode::Read);\n                        if let Some(i) = self.active','                        self.enter_mode(Mode::Read);\n                        self.quick_tool = QuickTool::Hand;\n                        if let Some(i) = self.active')
edit('crates/ui-egui/src/app.rs','        if cfg!(target_arch = "wasm32") {\n            self.enter_mode(Mode::Read);','        if cfg!(target_arch = "wasm32") {\n            if self.mode != Mode::Read { self.enter_mode(Mode::Read); self.quick_tool = QuickTool::Hand; }')
edit('crates/ui-egui/src/app.rs','                        if ui.button("复制").clicked() { self.execute("edit.copy"); }','                        if ui.selectable_label(self.quick_tool == QuickTool::Hand, "拖拽浏览").clicked() { self.quick_tool = QuickTool::Hand; }\n                        if ui.selectable_label(self.quick_tool == QuickTool::Select, "选择文字").clicked() { self.quick_tool = QuickTool::Select; }\n                        if ui.button("复制").clicked() { self.execute("edit.copy"); }')
