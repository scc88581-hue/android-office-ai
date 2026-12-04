//! Embedded Android command channel. Only the same-origin parent can enqueue requests.
use std::cell::{Cell, RefCell};
use serde_json::{Value, json};
use wasm_bindgen::{JsCast, closure::Closure};
thread_local! {
    static QUEUE: RefCell<Vec<Value>> = const { RefCell::new(Vec::new()) };
    static MODE: Cell<Mode> = const { Cell::new(Mode::Read) };
    static EDITING: Cell<bool> = const { Cell::new(false) };
    static INSTALLED: Cell<bool> = const { Cell::new(false) };
}
thread_local! {
    static HOST_DOCUMENT: Cell<Option<u64>> = const { Cell::new(None) };
}
pub(crate) fn bind_document(id: u64) { HOST_DOCUMENT.with(|v| v.set(Some(id))); }
fn check_document(id: u64) -> Result<(), String> {
    if HOST_DOCUMENT.with(Cell::get) == Some(id) { Ok(()) } else { Err("The open document has changed".into()) }
}
#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode { Read, Edit, Select }

impl Mode {
    fn name(self) -> &'static str {
        match self { Self::Read => "read", Self::Edit => "edit", Self::Select => "select" }
    }
}
pub fn editing() -> bool { EDITING.with(Cell::get) && MODE.with(Cell::get) != Mode::Read }
pub(crate) fn text_editing() -> bool { editing() && MODE.with(Cell::get) == Mode::Edit }
fn notify_mode(mode: Mode) {
    if let Some(w) = web_sys::window()
        && let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin())
        && let Ok(message) = js_sys::JSON::parse(&json!({"type":"deckcraft:interactionMode", "mode":mode.name()}).to_string())
    {
        let _ = parent.post_message(&message, &origin);
    }
}
pub(crate) fn host_document() -> bool { HOST_DOCUMENT.with(Cell::get).is_some() }
pub fn drain(ctx: &egui::Context) -> Vec<Value> {
    INSTALLED.with(|installed| {
        if installed.replace(true) { return; }
        let Some(w) = web_sys::window() else { return };
        let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin()) else { return };
        let ctx = ctx.clone();
        let listener = Closure::<dyn FnMut(web_sys::MessageEvent)>::new(move |e: web_sys::MessageEvent| {
            if e.origin() != origin || !e.source().is_some_and(|s| js_sys::Object::is(&s, &parent)) { return; }
            let Ok(raw) = js_sys::JSON::stringify(&e.data()) else { return };
            let Some(raw) = raw.as_string() else { return };
            let Ok(value) = serde_json::from_str::<Value>(&raw) else { return };
            if value["type"] != "craft:command" { return; }
            QUEUE.with(|q| { if q.borrow().len() < 32 { q.borrow_mut().push(value); } });
            ctx.request_repaint();
        });
        if w.add_event_listener_with_callback("message", listener.as_ref().unchecked_ref()).is_ok() { listener.forget(); }
    });
    QUEUE.with(|q| std::mem::take(&mut *q.borrow_mut()))
}
pub fn reply(request: &Value, result: Result<Value, String>) {
    let value = match result {
        Ok(data) => json!({"type":"craft:reply", "id":request["id"], "ok":true, "data":data}),
        Err(error) => { log::error!("CRAFT_COMMAND_FAILED: {error}"); json!({"type":"craft:reply", "id":request["id"], "ok":false, "error":error}) }
    };
    post_to_host(value);
}
fn post_to_host(value: Value) {
    if let Some(w) = web_sys::window() {
        if let (Ok(Some(parent)), Ok(origin), Ok(message)) = (w.parent(), w.location().origin(), js_sys::JSON::parse(&value.to_string())) {
            let _ = parent.post_message(&message, &origin);
        }
    }
}
pub fn blob(bytes: &[u8]) -> Value {
    use base64::Engine as _;
    json!({"base64":base64::engine::general_purpose::STANDARD.encode(bytes)})
}
impl crate::SlideApp {
    pub(crate) fn begin_text_edit(&mut self, ctx: &egui::Context) {
        self.set_interaction_mode(Mode::Edit, ctx);
    }

    fn set_interaction_mode(&mut self, mode: Mode, ctx: &egui::Context) {
        if MODE.with(|v| v.replace(mode)) != mode {
            self.session.settle_composition();
            self.session.finish_pointer_interaction();
            if self.session.active().is_some_and(|d| d.selection.text.is_some()) {
                let _ = self.session.execute("text.exit", &json!({}));
            }
            self.session.tool.objects_only = mode == Mode::Select;
            self.live_tools = false;
            self.additive = false;
            self.phone_page = crate::mobile::Page::Canvas;
            if let Some(d) = self.dialog.take() {
                crate::dialogs::finish_dialog(self, d, false);
                self.dialog = None;
            }
            egui::Popup::close_all(ctx);
            self.palette = None;
            self.ui.pane = None;
            self.show = None;
            self.reader.invalidate();
            self.ui.zoom = None;
            crate::slide_selection::notify(false, false, false);
            ctx.memory_mut(|m| { if let Some(id) = m.focused() { m.surrender_focus(id); } });
        }
        notify_mode(mode);
        ctx.request_repaint();
    }

    fn dismiss_overlay(&mut self, ctx: &egui::Context) -> bool {
        if self.show.take().is_some() {
            // The slideshow owns Back even when a tool sheet was open underneath.
            ctx.request_repaint();
            return true;
        }
        if egui::Popup::is_any_open(ctx) {
            egui::Popup::close_all(ctx);
        } else if let Some(d) = self.dialog.take() {
            crate::dialogs::finish_dialog(self, d, false);
        } else if self.palette.take().is_some() || self.ui.pane.take().is_some() {
            // The canvas or the tool sheet underneath regains focus.
        } else if self.phone_page != crate::mobile::Page::Canvas {
            use crate::mobile::Page;
            self.phone_page = match self.phone_page {
                Page::Shapes | Page::Transitions | Page::Gallery | Page::Settings | Page::Ribbon => Page::Tools,
                _ => Page::Canvas,
            };
            self.close_backstage();
        } else if self.live_tools {
            self.live_tools = false;
        } else if !crate::mobile::request_return(self, ctx) {
            if !self.ui.notes { return false; }
            let _ = self.run("view.notes", json!({"on":false}));
        }
        ctx.memory_mut(|m| { if let Some(id) = m.focused() { m.surrender_focus(id); } });
        ctx.request_repaint();
        true
    }

    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        thread_local! { static LAST_MODAL: Cell<bool> = const { Cell::new(false) }; }
        thread_local! { static PRESENTING: Cell<bool> = const { Cell::new(false) }; }
        let presenting = self.show.is_some();
        if PRESENTING.with(|previous| previous.replace(presenting) != presenting) {
            post_to_host(json!({"type":"deckcraft:readingBars", "hidden":presenting}));
        }
        let open = self.dialog.is_some();
        if LAST_MODAL.with(|previous| previous.replace(open) != open) {
            post_to_host(json!({"type":"craft:modal", "open":open}));
        }

        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                if action == "save" { check_document(self.session.active().ok_or("No presentation")?.uid)?; }
                match action {
                    "viewState" => {let d=self.session.active().ok_or("No presentation")?; Ok(json!({"slide":d.selection.slide,"dirty":d.is_dirty() || self.has_notes_draft(),"mode":MODE.with(Cell::get).name()}))},
                    "restoreView" => {
                        self.session.execute("slide.go",&json!({"index":p["slide"]})).map_err(|e|e.to_string())?; self.textures.invalidate(); Ok(Value::Null)
                    },
                    "openMobileTools" if editing() => {
                        if self.dialog.is_some() || self.palette.is_some() || self.show.is_some() || egui::Popup::is_any_open(ctx) {
                            return Ok(json!({"handled":false}));
                        }
                        let d = self.session.active().ok_or("No presentation")?;
                        check_document(d.uid)?;
                        let selection = &d.selection;
                        self.phone_category = if self.session.tool.objects_only {
                            crate::mobile::Category::Object
                        } else if selection.text.is_some() {
                            crate::mobile::Category::Text
                        } else if !selection.shapes.is_empty() {
                            crate::mobile::Category::Object
                        } else {
                            crate::mobile::Category::Insert
                        };
                        self.session.settle_composition();
                        self.ui.pane = None;
                        self.live_tools = matches!(self.phone_category, crate::mobile::Category::Object | crate::mobile::Category::Text);
                        self.phone_page = if self.live_tools { crate::mobile::Page::Canvas } else { crate::mobile::Page::Tools };
                        ctx.memory_mut(|m| { if let Some(id) = m.focused() { m.surrender_focus(id); } });
                        ctx.request_repaint();
                        Ok(json!({"handled":true}))
                    }
                    "dismissOverlay" => Ok(json!({"handled":self.dismiss_overlay(ctx)})),
                    "copy" if !editing() => Ok(json!({"text":self.reader.selection.text()})),
                    "mode" => {
                        let edit = p["editing"].as_bool().unwrap_or(false);
                        let initial = match (edit, p["interaction"].as_str()) {
                            (false, _) | (true, Some("read")) => Mode::Read,
                            (true, Some("select")) => Mode::Select,
                            (true, None | Some("edit")) => Mode::Edit,
                            _ => return Err("Unsupported interaction mode".into()),
                        };
                        EDITING.with(|v| v.set(edit));
                        self.set_interaction_mode(initial, ctx);
                        Ok(json!({"editing":edit,"mode":initial.name()}))
                    }
                    "interactionMode" => {
                        let mode = match p["mode"].as_str() {
                            Some("read") => Mode::Read,
                            // Single and multiple selection both select objects.
                            Some("select" | "single" | "multi") if EDITING.with(Cell::get) => Mode::Select,
                            Some("edit") if EDITING.with(Cell::get) => Mode::Edit,
                            _ => return Err("Unsupported interaction mode".into()),
                        };
                        self.set_interaction_mode(mode, ctx);
                        // 多选 keeps what a tap adds; 单选 starts a new selection each time.
                        if let Some(kind @ ("single" | "multi")) = p["mode"].as_str() {
                            self.additive = kind == "multi";
                        }
                        Ok(json!({"mode":mode.name()}))
                    }
                    "readingColors" => {
                        if p["mode"] == "off" {
                            self.reader.set_colors(deckcraft_color::Rgba::BLACK, deckcraft_color::Rgba::WHITE);
                            ctx.request_repaint();
                            return Ok(Value::Null);
                        }
                        let parse = |key: &str| p[key].as_str().and_then(deckcraft_color::Rgba::from_hex)
                            .ok_or_else(|| format!("Invalid {key} color"));
                        self.reader.set_colors(parse("text")?, parse("background")?);
                        Ok(Value::Null)
                    }
                    // Leaving the document ends its presentation, so reopening it shows the editor.
                    "exitShow" => { self.show = None; Ok(Value::Null) }
                    "slides" => {
                        let d=self.session.active().ok_or("No presentation")?;
                        Ok(json!({"items":d.doc.slides.iter().enumerate().map(|(i,s)| json!({"index":i,"title":s.title()})).collect::<Vec<_>>()}))
                    }
                    "search" => {
                        let text=p["text"].as_str().unwrap_or("");
                        if text.is_empty() { return Ok(json!({"count":0,"results":[]})); }
                        let found=self.session.execute("text.find", &json!({"text":text})).map_err(|e|e.to_string())?;
                        let d=self.session.active().ok_or("No presentation")?;
                        let items=found.as_array().into_iter().flatten().map(|m| {
                            let slide=m["slide"].as_u64().unwrap_or(0) as usize;
                            let title=d.doc.slides.get(slide).map(|s|s.title()).unwrap_or_default();
                            json!({"slide":slide,"snippet":title})
                        }).collect::<Vec<_>>();
                        Ok(json!({"count":items.len(),"results":items}))
                    }
                    "previous" | "next" => {
                        let r=self.session.execute(if action=="next"{"slide.next"}else{"slide.previous"}, &json!({})).map_err(|e|e.to_string());
                        self.textures.invalidate(); r
                    }
                    "zoomIn" | "zoomOut" => { self.ui.zoom=Some((self.ui.zoom.unwrap_or(1.0)+if action=="zoomIn"{0.25}else{-0.25}).clamp(0.25,4.0)); Ok(Value::Null) }
                    "fit" => { self.ui.zoom=None; Ok(Value::Null) }
                    "text" if MODE.with(Cell::get) == Mode::Edit && editing() => {
                        let r=self.session.execute("insert.textBox", &json!({"text":p["text"]})).map_err(|e|e.to_string()); self.textures.invalidate(); r
                    }
                    "undo" | "redo" if editing() => { let r=self.session.execute(if action=="undo"{"edit.undo"}else{"edit.redo"}, &json!({})).map_err(|e|e.to_string()); self.textures.invalidate(); r }
                    "edit" if MODE.with(Cell::get) == Mode::Edit && editing() => {
                        let id = p["command"].as_str().unwrap_or("");
                        if !matches!(id, "format.bold" | "format.italic" | "format.underline" | "format.grow" | "format.shrink" | "format.alignLeft" | "format.alignCenter" | "format.alignRight" | "slide.new" | "slide.duplicate" | "slide.delete" | "shape.insert" | "edit.delete" | "edit.selectAll") {
                            return Err("Editing command not allowed".into());
                        }
                        let r = self.session.execute(id, &p["args"]).map_err(|e| e.to_string());
                        self.textures.invalidate();
                        r
                    }
                    "save" | "exportPdf" => {
                        self.flush_notes_draft()?;
                        self.session.settle_composition();
                        // Save writes the presentation's own file, so it takes that file's format
                        // rather than assuming PPTX (a .deckcraft deck stays one).
                        let format = if action == "save" {
                            self.session
                                .active()
                                .and_then(|d| d.path.as_deref().map(deckcraft_engine::cmd::file::format_for_path))
                                .unwrap_or("pptx")
                        } else {
                            "pdf"
                        };
                        let doc=&self.session.active().ok_or("No presentation")?.doc;
                        let bytes = if action == "exportPdf" {
                            deckcraft_engine::cmd::file::pdf_bytes(doc, p)
                        } else {
                            deckcraft_engine::cmd::file::save_bytes(doc, format)
                        }.map_err(|e|e.to_string())?;
                        if action == "save" && p["savingOriginal"].as_bool() == Some(true) {
                            deckcraft_engine::cmd::file::mark_saved(&mut self.session, None).map_err(|e| e.to_string())?;
                        }
                        Ok(blob(&bytes))
                    }
                    _ => Err("Command not allowed in current mode".into()),
                }
            })();
            reply(&request, result);
        }
    }
}
