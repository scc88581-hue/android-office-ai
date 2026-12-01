from pathlib import Path
import sys
root=Path(sys.argv[1])
def edit(path, old, new):
    p=root/path
    s=p.read_text()
    assert old in s, (path, old[:90])
    p.write_text(s.replace(old,new,1))

# CJK fonts are an external, pinned OFL build input. Android has no web hosting file-size cap.
p=root/'crates/fonts/build.rs'
p.write_text(p.read_text().replace('let wasm = std::env::var("CARGO_CFG_TARGET_ARCH").is_ok_and(|a| a == "wasm32");','let wasm = false;'))
edit('crates/engine/src/session/run.rs','    pub fn run(&mut self, id: &str, params: &Value) -> Result<Value, CmdError> {','''    pub fn reader_allows(id: &str) -> bool {
        matches!(id, "file.open" | "file.close" | "edit.copy" | "view.zoom" | "view.zoom100" | "view.zoomIn" | "view.zoomOut" | "view.pageWidth" | "view.onePage")
            || id.starts_with("select.") || id.starts_with("move.") || id.starts_with("find.")
    }
    pub fn run(&mut self, id: &str, params: &Value) -> Result<Value, CmdError> {
        if cfg!(target_arch = "wasm32") && !Self::reader_allows(id) {
            return Err(CmdError::Disabled("Read-only viewer".into()));
        }''')
for method in ['run','execute']:
    signature=f'    pub fn {method}(&mut self, id: &str, params: Value) -> Result<Value, String> {{'
    edit('crates/ui-egui/src/app/commands.rs',signature,signature+'''
        if cfg!(target_arch = "wasm32") && !wordcraft_engine::Session::reader_allows(id) { return Err("Read-only viewer".into()); }
''')
edit('crates/ui-egui/src/app/files.rs','        for (name, bytes) in files {','''        for (name, bytes) in files {
            if cfg!(target_arch = "wasm32") { let _ = self.execute("file.close", json!({})); }
''')
edit('crates/ui-egui/src/app/files.rs','''            if r.is_ok() {
                self.ui.backstage = false;
            }''','''            if r.is_ok() {
                self.ui.backstage = false;
                if cfg!(target_arch = "wasm32") {
                    let _ = self.run("view.pageWidth", json!({}));
                    log::info!("EPUB_CRAFT_LOADED documents={}", self.session.documents().len());
                }
            } else if let Err(e) = r {
                log::error!("EPUB_CRAFT_FAILED: {e}");
            }''')
edit('crates/ui-egui/src/app/frame.rs','''        let window = self.windows.shown();
        let moved = |app: &WordApp| app.windows.shown() != window;
        if self.ui.backstage {''','''        if cfg!(target_arch = "wasm32") {
            egui::Panel::top("reader_tools").show(ui, |ui| {
                ui.spacing_mut().interact_size.y = 40.0;
                ui.horizontal_wrapped(|ui| {
                    ui.label("只读");
                    for (label, command) in [("缩小", "view.zoomOut"), ("放大", "view.zoomIn"), ("适合宽度", "view.pageWidth"), ("复制", "edit.copy")] {
                        if ui.button(label).clicked() { let _ = self.run(command, serde_json::json!({})); }
                    }
                });
            });
            egui::CentralPanel::default().frame(egui::Frame::NONE.fill(egui::Color32::WHITE)).show(ui, |ui| { canvas::show(self, ui); });
            return;
        }
        let window = self.windows.shown();
        let moved = |app: &WordApp| app.windows.shown() != window;
        if self.ui.backstage {''')
edit('apps/wordcraft-web/src/web.rs','''        self.app.raw_input_hook(ctx, raw);''','''        raw.events.retain(|e| !matches!(e, egui::Event::Text(_) | egui::Event::Paste(_) | egui::Event::Cut | egui::Event::Ime(_)));
        self.app.raw_input_hook(ctx, raw);''')
edit('apps/wordcraft-web/src/web.rs','''                    app.autosave = false;''','''                    app.autosave = false;
                    app.services.open_async = None;
                    app.services.download = None;
                    app.services.pasted = None;''')
p=root/'apps/wordcraft-web/index.html'
s=p.read_text().replace(' data-wasm-opt="z"','')
import re
s=re.sub(r'<link[^>]+rel="icon"[^>]*>', '', s)
s=s.replace('<title>WordCraft</title>','<title>文档阅读</title>')
p.write_text(s)

edit('crates/ui-egui/src/canvas.rs','let show_ruler = app.session.view.ruler','let show_ruler = !cfg!(target_arch = "wasm32") && app.session.view.ruler')

edit('crates/ui-egui/src/canvas.rs','const GAP: f32 = 18.0;','const GAP: f32 = if cfg!(target_arch = "wasm32") { 2.0 } else { 24.0 };')

edit('crates/ui-egui/src/canvas/geometry.rs','"pageWidth" => scale = ((avail.x - 2.0 * GAP - 20.0) / maxw).clamp(0.1, 6.0),','"pageWidth" => scale = ((avail.x - 2.0 * GAP - if cfg!(target_arch = "wasm32") { 0.0 } else { 20.0 }) / maxw).clamp(0.1, 6.0),')

edit('apps/wordcraft-web/src/web.rs','create.instance_descriptor.backends = eframe::wgpu::Backends::GL;','create.instance_descriptor.backends = eframe::wgpu::Backends::GL;\n            let descriptor = create.device_descriptor.clone();\n            create.device_descriptor = std::sync::Arc::new(move |adapter| {\n                let mut desc = descriptor(adapter);\n                desc.required_limits.max_texture_dimension_2d = desc.required_limits.max_texture_dimension_2d.min(adapter.limits().max_texture_dimension_2d);\n                desc\n            });')

# Reader UI must not expose edit affordances even though mutation commands are blocked.
edit('crates/ui-egui/src/app/frame.rs','        if cfg!(target_arch = "wasm32") {\n            egui::Panel::top("reader_tools")','        if cfg!(target_arch = "wasm32") {\n            self.ui.mini_toolbar = false;\n            egui::Panel::top("reader_tools")')
edit('crates/ui-egui/src/canvas.rs','    crate::keys::observe_ime(app, ui.ctx(), ime_geometry, ime_interrupt);','    if !cfg!(target_arch = "wasm32") { crate::keys::observe_ime(app, ui.ctx(), ime_geometry, ime_interrupt); }')
edit('crates/ui-egui/src/canvas.rs','    let with_toolbar = crate::mini_toolbar::context_menu_visible(app);','    let with_toolbar = !cfg!(target_arch = "wasm32") && crate::mini_toolbar::context_menu_visible(app);')
edit('crates/ui-egui/src/canvas.rs','        if !math_caret\n','        if !cfg!(target_arch = "wasm32") && !math_caret\n')
edit('crates/ui-egui/src/canvas.rs','    if !middle_gesture {\n        crate::content_controls::clicks','    if !cfg!(target_arch = "wasm32") && !middle_gesture {\n        crate::content_controls::clicks')
edit('crates/ui-egui/src/canvas/input.rs','    // A pen or the eraser (Draw tab) owns the pointer.','    if cfg!(target_arch = "wasm32") { return resp.interact_pointer_pos().or_else(|| resp.hover_pos()); }\n    // A pen or the eraser (Draw tab) owns the pointer.')
edit('crates/ui-egui/src/canvas/context_menu.rs','pub(super) fn context_menu(app: &mut WordApp, ui: &mut Ui) {','pub(super) fn context_menu(app: &mut WordApp, ui: &mut Ui) {\n    if cfg!(target_arch = "wasm32") {\n        if ui.button("复制").clicked() { let _ = app.run("edit.copy", json!({})); ui.close(); }\n        return;\n    }')
edit('crates/ui-egui/src/canvas.rs','    crate::table_resize::cursor(app, ui, &resp, layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::table_resize::cursor(app, ui, &resp, layout, &rects, geo.scale); }')
edit('crates/ui-egui/src/canvas.rs','    crate::table_mouse::cursor(app, ui, &resp, layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::table_mouse::cursor(app, ui, &resp, layout, &rects, geo.scale); }')
edit('crates/ui-egui/src/canvas.rs','        crate::content_controls::paint(app, &painter, &t, &layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::content_controls::paint(app, &painter, &t, &layout, &rects, geo.scale); }')
edit('crates/ui-egui/src/canvas.rs','        crate::objects::paint(app, &painter, &t, &layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::objects::paint(app, &painter, &t, &layout, &rects, geo.scale); }')
edit('crates/ui-egui/src/canvas.rs','        crate::table_resize::paint(app, &painter, &t, &layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::table_resize::paint(app, &painter, &t, &layout, &rects, geo.scale); }')
edit('crates/ui-egui/src/canvas.rs','        crate::table_mouse::paint(app, &painter, &t, &layout, &rects, geo.scale);','        if !cfg!(target_arch = "wasm32") { crate::table_mouse::paint(app, &painter, &t, &layout, &rects, geo.scale); }')

# Touch-first Word navigation; preserve print layout while making text selection explicit.
edit('crates/ui-egui/src/canvas.rs','pub struct CanvasState {','pub struct CanvasState {\n    pub(crate) reader_select: bool,')
edit('crates/ui-egui/src/canvas.rs','            textures: HashMap::new(),','            reader_select: false,\n            textures: HashMap::new(),')
edit('crates/ui-egui/src/canvas.rs','    ScrollMotion { wheel: wheel_delta, auto: auto_delta, middle: middle_delta }','    let hand_delta = if cfg!(target_arch = "wasm32") && !app.canvas.reader_select {\n        ui.input(|i| {\n            if i.pointer.primary_down() && i.pointer.press_origin().is_some_and(|p| view.area.contains(p)) {\n                i.pointer.delta()\n            } else { egui::Vec2::ZERO }\n        })\n    } else { egui::Vec2::ZERO };\n    ScrollMotion { wheel: wheel_delta + hand_delta, auto: auto_delta, middle: middle_delta }')
edit('crates/ui-egui/src/canvas.rs','    // Double-click the space between two pages (or the line between them) to hide or show it.','    if cfg!(target_arch = "wasm32") && !app.canvas.reader_select { return; }\n    // Double-click the space between two pages (or the line between them) to hide or show it.')
edit('crates/ui-egui/src/canvas.rs','    let secondary_clicked = resp.secondary_clicked() && !middle_gesture;','    let secondary_clicked = resp.secondary_clicked() && !middle_gesture && (!cfg!(target_arch = "wasm32") || app.canvas.reader_select);')
edit('crates/ui-egui/src/app/frame.rs','                    ui.label("只读");','                    if ui.selectable_label(!self.canvas.reader_select, "拖拽浏览").clicked() {\n                        self.canvas.reader_select = false;\n                        self.session.sel = wordcraft_engine::Selection::caret(self.session.sel.focus.clone());\n                    }\n                    if ui.selectable_label(self.canvas.reader_select, "选择文字").clicked() { self.canvas.reader_select = true; }')
edit('crates/ui-egui/src/app/files.rs','                    log::info!("EPUB_CRAFT_LOADED documents={}", self.session.documents().len());','                    self.canvas.reader_select = false;\n                    log::info!("EPUB_CRAFT_LOADED documents={}", self.session.documents().len());')
