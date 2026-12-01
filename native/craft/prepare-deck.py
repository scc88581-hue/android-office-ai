from pathlib import Path
import sys,re
root=Path(sys.argv[1])
def edit(path,old,new):
    p=root/path;s=p.read_text();assert old in s,(path,old[:80]);p.write_text(s.replace(old,new,1))
p=root/'crates/fonts/build.rs'
p.write_text(p.read_text().replace('let wasm = std::env::var("CARGO_CFG_TARGET_ARCH").is_ok_and(|a| a == "wasm32");','let wasm = false;'))
edit('crates/ui-egui/src/app.rs','''        let t0 = now_ms();
        let t = theme::Tokens::get(&ctx);''','''        if cfg!(target_arch = "wasm32") { self.reader_ui(ui); self.ui_end(&ctx); return; }
        let t0 = now_ms();
        let t = theme::Tokens::get(&ctx);''')
p=root/'crates/ui-egui/src/app.rs'
p.write_text(p.read_text()+'''
impl SlideApp {
    fn reader_ui(&mut self, ui: &mut egui::Ui) {
        let (current, count) = self.session.active().map(|d| (d.selection.slide, d.doc.slides.len())).unwrap_or((0, 0));
        egui::Panel::top("reader_tools").show(ui, |ui| {
            ui.spacing_mut().interact_size.y = 40.0;
            ui.horizontal_wrapped(|ui| {
                ui.label("只读");
                for (label, command) in [("上一页", "slide.previous"), ("下一页", "slide.next")] {
                    if ui.button(label).clicked() { let _ = self.session.execute(command, &json!({})); self.textures.invalidate(); }
                }
                ui.label(format!("{} / {}", current.saturating_add(1).min(count), count));
                if ui.button("缩小").clicked() { self.ui.zoom = Some((self.ui.zoom.unwrap_or(1.0) - 0.25).max(0.25)); }
                if ui.button("放大").clicked() { self.ui.zoom = Some((self.ui.zoom.unwrap_or(1.0) + 0.25).min(4.0)); }
                if ui.button("适合宽度").clicked() { self.ui.zoom = None; }
            });
        });
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(egui::Color32::WHITE)).show(ui, |ui| {
            let Some(d) = self.session.active() else { return };
            let width = ui.available_width().max(1.0) * self.ui.zoom.unwrap_or(1.0);
            let height = width * (d.doc.slide_size.height / d.doc.slide_size.width.max(1.0)) as f32;
            let px = (width * ui.ctx().pixels_per_point()).clamp(1.0, 4096.0) as u32;
            let mut budget = 1;
            if let Some(texture) = self.textures.thumb(ui.ctx(), &d.doc, d.selection.slide, px, &mut budget) {
                egui::ScrollArea::both().auto_shrink([false, false]).show(ui, |ui| {
                    ui.add(egui::Image::new((texture.id(), egui::vec2(width, height))));
                });
            }
        });
    }
}
''')
# Native desktop controls remain unchanged. The WASM shell does not forward editing input.
edit('apps/deckcraft-web/src/web.rs','''        self.app.raw_input_hook(ctx, raw);''','''        let _ = ctx;
        raw.events.retain(|e| !matches!(e, egui::Event::Text(_) | egui::Event::Paste(_) | egui::Event::Cut | egui::Event::Ime(_)));''')
edit('apps/deckcraft-web/src/web.rs','''                    let inbox: Inbox = Inbox::default();''','''                    let inbox: Inbox = Inbox::default();
                    let reader_inbox = reader_bridge(cc.egui_ctx.clone());''')
edit('apps/deckcraft-web/src/web.rs','''                    if !q.contains("blank") {''','''                    if !q.contains("blank") && !q.contains("host=parent") {''')
edit('apps/deckcraft-web/src/web.rs','''                    Ok(Box::new(WebShell { app, inbox }))''','''                    app.services.open_async = None;
                    app.services.download = None;
                    Ok(Box::new(WebShell { app, inbox, reader_inbox }))''')
edit('apps/deckcraft-web/src/web.rs','''    inbox: Inbox,
}''','''    inbox: Inbox,
    reader_inbox: ReaderInbox,
}''')
edit('apps/deckcraft-web/src/web.rs','''        self.app.logic(ctx);''','''        let arrived = self.reader_inbox.lock().map(|mut q| std::mem::take(&mut *q)).unwrap_or_default();
        for (name, bytes) in arrived {
            while !self.app.session.documents().is_empty() { self.app.session.close_document(0); }
            self.app.textures.invalidate();
            self.app.ui.zoom = None;
            match deckcraft_engine::cmd::file::open_presentation(&name, &bytes) {
                Ok(doc) => {
                    deckcraft_engine::cmd::file::add_opened(&mut self.app.session, &name, None, doc);
                    log::info!("EPUB_CRAFT_LOADED documents={}", self.app.session.documents().len());
                }
                Err(e) => log::error!("EPUB_CRAFT_FAILED: {e}"),
            }
        }
        self.app.logic(ctx);''')
edit('apps/deckcraft-web/src/web.rs','''        if let Some(el) = document.get_element_by_id(LOADING_ID) {''','''        if result.is_ok() { reader_ready(); }
        if let Err(e) = &result { log::error!("EPUB_CRAFT_FAILED: {e:?}"); }
        if let Some(el) = document.get_element_by_id(LOADING_ID) {''')
p=root/'apps/deckcraft-web/src/web.rs'
p.write_text(p.read_text()+'''
type ReaderInbox = std::sync::Arc<std::sync::Mutex<Vec<(String, Vec<u8>)>>>;
fn reader_ready() {
    if let Some(w) = web_sys::window() {
        if let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin()) {
            let m = js_sys::Object::new();
            let _ = js_sys::Reflect::set(&m, &"type".into(), &"deckcraft:ready".into());
            let _ = parent.post_message(&m, &origin);
        }
    }
}
fn reader_bridge(ctx: egui::Context) -> ReaderInbox {
    let inbox = ReaderInbox::default();
    let Some(w) = web_sys::window() else { return inbox };
    let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin()) else { return inbox };
    let queue = inbox.clone();
    let callback = wasm_bindgen::closure::Closure::<dyn FnMut(web_sys::MessageEvent)>::new(move |e: web_sys::MessageEvent| {
        if e.origin() != origin || !e.source().is_some_and(|s| js_sys::Object::is(&s, &parent)) { return; }
        let data = e.data();
        let kind = js_sys::Reflect::get(&data, &"type".into()).ok().and_then(|v| v.as_string());
        if kind.as_deref() != Some("deckcraft:open") { return; }
        let name = js_sys::Reflect::get(&data, &"name".into()).ok().and_then(|v| v.as_string()).unwrap_or_else(|| "slides.pptx".into());
        let Ok(buffer) = js_sys::Reflect::get(&data, &"bytes".into()) else { return };
        if !buffer.is_instance_of::<js_sys::ArrayBuffer>() { return; }
        let bytes = js_sys::Uint8Array::new(&buffer);
        if bytes.length() > 64 * 1024 * 1024 { log::error!("EPUB_CRAFT_FAILED: file too large"); return; }
        if let Ok(mut q) = queue.lock() { q.clear(); q.push((name, bytes.to_vec())); }
        ctx.request_repaint();
    });
    if w.add_event_listener_with_callback("message", callback.as_ref().unchecked_ref()).is_ok() { callback.forget(); }
    inbox
}
''')
p=root/'apps/deckcraft-web/index.html';s=p.read_text().replace(' data-wasm-opt="z"','');s=re.sub(r'<link[^>]+rel="icon"[^>]*>','',s);p.write_text(s.replace('<title>DeckCraft</title>','<title>演示文稿阅读</title>'))

edit('apps/deckcraft-web/src/web.rs','create.instance_descriptor.backends = eframe::wgpu::Backends::GL;','create.instance_descriptor.backends = eframe::wgpu::Backends::GL;\n            let descriptor = create.device_descriptor.clone();\n            create.device_descriptor = std::sync::Arc::new(move |adapter| {\n                let mut desc = descriptor(adapter);\n                desc.required_limits.max_texture_dimension_2d = desc.required_limits.max_texture_dimension_2d.min(adapter.limits().max_texture_dimension_2d);\n                desc\n            });')
