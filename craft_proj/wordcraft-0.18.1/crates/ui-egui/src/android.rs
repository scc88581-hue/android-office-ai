//! Embedded Android command channel. Only the same-origin parent can enqueue requests.
use std::cell::{Cell, RefCell};
use serde_json::{Value, json};
use wasm_bindgen::{JsCast, closure::Closure};
thread_local! {
    static QUEUE: RefCell<Vec<Value>> = const { RefCell::new(Vec::new()) };
    static INSTALLED: Cell<bool> = const { Cell::new(false) };
    static COLORS: Cell<Option<(wordcraft_doc::props::Rgb, wordcraft_doc::props::Rgb)>> = const { Cell::new(None) };
    static PRINT_READING_LAYOUT: Cell<bool> = const { Cell::new(true) };
    static WRITABLE: Cell<bool> = const { Cell::new(false) };
    static MODE: Cell<Interaction> = const { Cell::new(Interaction::Read) };
}
thread_local! {
    static READER_SELECTION: Cell<Option<(bool, bool)>> = const { Cell::new(None) };
    static HOST_DOCUMENT: Cell<Option<u64>> = const { Cell::new(None) };
}
pub(crate) fn bind_document(id: u64) {
    HOST_DOCUMENT.with(|v| v.set(Some(id)));
    PRINT_READING_LAYOUT.with(|v| v.set(true));
    READER_SELECTION.with(|v| v.set(None));
}
fn check_document(id: u64) -> Result<(), String> {
    if HOST_DOCUMENT.with(Cell::get) == Some(id) { Ok(()) } else { Err("The open document has changed".into()) }
}
#[derive(Clone, Copy, PartialEq)]
enum Interaction { Read, Select, Edit }
pub(crate) fn print_reading_layout() -> bool { PRINT_READING_LAYOUT.with(Cell::get) }
pub(crate) fn selecting() -> bool { MODE.with(Cell::get) == Interaction::Select }
pub(crate) fn can_transform(id: &str) -> bool {
    WRITABLE.with(Cell::get) && selecting() && matches!(id, "picture.size" | "arrange.bounds" | "arrange.rotation" | "shape.connect")
}
pub(crate) fn reading_colors() -> Option<(wordcraft_doc::props::Rgb, wordcraft_doc::props::Rgb)> { COLORS.with(Cell::get) }
pub fn editing() -> bool { WRITABLE.with(Cell::get) && MODE.with(Cell::get) == Interaction::Edit }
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

pub(crate) fn reader_selection(can_copy: bool, started: bool, dragging: bool) {
    let state = (can_copy, dragging);
    let previous = READER_SELECTION.with(|v| v.replace(Some(state)));
    if started || previous != Some(state) {
        post_to_host(json!({"type":"craft:readerSelection","canCopy":can_copy,"started":started,"dragging":dragging}));
    }
}

pub(crate) fn request_save() {
    post_to_host(json!({"type":"wordcraft:requestSave"}));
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
impl crate::WordApp {
    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        // A table editor needs the cell controls above the IME. For ordinary prose
        // the host continues to pan to the caret without resizing the canvas.
        thread_local! { static LAST_TABLE: Cell<bool> = const { Cell::new(false) }; }
        let table = editing() && self.session.sel.focus.path.cell().is_some();
        if LAST_TABLE.with(|previous| previous.replace(table) != table) {
            post_to_host(json!({"type":"wordcraft:tableEditor", "open":table}));
        }
        thread_local! { static LAST_MODAL: Cell<bool> = const { Cell::new(false) }; }
        let open = self.dialog.is_some() || self.modal_open();
        if LAST_MODAL.with(|previous| previous.replace(open) != open) {
            post_to_host(json!({"type":"craft:modal", "open":open}));
        }

        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                if action == "save" { check_document(self.session.document_id())?; }
                match action {
                    "readerText" => {
                        let text = self.session.doc.plain_text(wordcraft_doc::StoryRef::Body);
                        if text.len() > 4_000_000 { return Err("Document text exceeds the reader AI limit".into()); }
                        Ok(json!({"text":text}))
                    }
                    "aiDocument" if editing() || p["operation"] == "read" => wordcraft_engine::document_tools::execute(&mut self.session, p["operation"].as_str().unwrap_or(""), p),
                    "aiExport" if editing() => {
                        let copy = wordcraft_engine::cmd::insert::saved_copy(&self.session);
                        let bytes = wordcraft_engine::io::save_bytes("document.docx", copy.as_ref().unwrap_or(&self.session.doc))?;
                        Ok(blob(&bytes))
                    }
                    "viewState" => Ok(json!({
                        "x": self.canvas.scroll_offset.x, "y": self.canvas.scroll_offset.y,
                        "width": ctx.content_rect().width(), "height": ctx.content_rect().height(),
                        "anchor": self.canvas.read_first_visible, "page": self.canvas.viewed_page,
                        "focus": self.session.sel.focus,
                        "dirty": self.session.dirty,
                        "layout": self.session.view.mode, "zoom": self.session.view.zoom
                    })),
                    "restoreView" => {
                        let screen = ctx.content_rect();
                        let resized = p["width"].as_f64().is_some_and(|w| (w as f32 - screen.width()).abs() > 1.0)
                            || p["height"].as_f64().is_some_and(|h| (h as f32 - screen.height()).abs() > 1.0);
                        if resized && let Ok(pos) = serde_json::from_value(p["anchor"].clone()) {
                            self.session.sel = wordcraft_engine::Selection::caret(pos);
                            self.canvas.nav_to_caret = true;
                        } else if resized && let Some(page) = p["page"].as_u64() {
                            self.run("edit.goto", json!({"page": page + 1}))?;
                        } else {
                            if let Ok(pos) = serde_json::from_value(p["focus"].clone()) {
                                self.session.sel = wordcraft_engine::Selection::caret(pos);
                            }
                            self.canvas.nav_to_caret = false;
                            self.canvas.scroll_to_caret = false;
                            self.canvas.scroll_request = Some(egui::vec2(
                                p["x"].as_f64().unwrap_or_default() as f32,
                                p["y"].as_f64().unwrap_or_default() as f32,
                            ));
                        }
                        Ok(Value::Null)
                    },
                    "readingColors" => {
                        if p["mode"] == "off" {
                            COLORS.with(|v| v.set(None));
                            ctx.request_repaint();
                            return Ok(Value::Null);
                        }
                        let color = |key: &str| p[key].as_str().and_then(wordcraft_doc::props::Rgb::parse)
                            .ok_or_else(|| format!("Invalid reading color: {key}"));
                        let colors = (color("text")?, color("background")?);
                        COLORS.with(|v| v.set(Some(colors)));
                        Ok(Value::Null)
                    }
                    "openMobileTools" => {
                        let handled = editing() && self.has_document() && self.dialog.is_none() && self.colors.is_none()
                            && !self.modal_open() && self.canvas.ime_preedit.is_empty();
                        if handled { crate::mobile::open_tools(self, ctx); }
                        Ok(json!({"handled":handled}))
                    }
                    "dismissOverlay" => {
                        let handled = if egui::Popup::is_any_open(ctx) {
                            egui::Popup::close_all(ctx);
                            true
                        } else if self.colors.take().is_some() || self.dialog.take().is_some() {
                            true
                        } else if std::mem::take(&mut self.canvas.context_menu_open) {
                            true
                        } else {
                            crate::mobile::close_sheet(self, ctx)
                        };
                        Ok(json!({"handled":handled}))
                    }
                    "mode" => {
                        let edit = p["editing"].as_bool().unwrap_or(false);
                        WRITABLE.with(|v| v.set(edit));
                        // Legacy headless export sessions only send this command.
                        MODE.with(|v| v.set(if edit && p["interaction"] != "read" { Interaction::Edit } else { Interaction::Read }));
                        Ok(json!({"editing":edit}))
                    }
                    "interactionMode" => {
                        let name = p["mode"].as_str().unwrap_or("");
                        let mode = match name {
                            "read" => Interaction::Read,
                            // Single and multiple selection both select objects; multiple keeps what
                            // a tap adds, so several objects move or style together.
                            "select" | "single" | "multi" => Interaction::Select,
                            "edit" if WRITABLE.with(Cell::get) => Interaction::Edit,
                            _ => return Err("Unavailable interaction mode".into()),
                        };
                        if matches!(name, "single" | "multi") {
                            crate::mobile::set_gesture_option(self, ctx, "add", name == "multi");
                        }
                        if editing() && mode != Interaction::Edit && self.session.in_header_footer() {
                            self.run("insert.closeHeader", json!({}))?;
                        }
                        if MODE.with(|v| v.replace(mode)) != mode {
                            self.canvas.cancel_text_drag();
                            self.canvas.obj_drag = None;
                            self.canvas.crop_drag = None;
                            self.canvas.want_focus = false;
                            self.canvas.context_menu_open = false;
                            self.dialog = None;
                            self.colors = None;
                            crate::mobile::close_sheet(self, ctx);
                            egui::Popup::close_all(ctx);
                            ctx.memory_mut(|m| { m.interrupt_ime(); if let Some(id) = m.focused() { m.surrender_focus(id); } });
                        }
                        post_to_host(json!({"type":"wordcraft:interactionMode","mode":name}));
                        Ok(json!({"mode":name}))
                    }
                    "select" => {
                        if p["enabled"].as_bool().unwrap_or(false) { MODE.with(|v| v.set(Interaction::Select)); }
                        else {
                            MODE.with(|v| v.set(if WRITABLE.with(Cell::get) { Interaction::Edit } else { Interaction::Read }));
                            self.session.sel = wordcraft_engine::Selection::caret(self.session.sel.focus.clone());
                        }
                        Ok(Value::Null)
                    }
                    // The phone's own reading choice: the document's pages as laid out, or the
                    // reflowed column that changes them to fit the screen.
                    "readingLayout" => {
                        let layout = p["layout"].as_str().unwrap_or("print");
                        let print = match layout {
                            "print" => true,
                            "web" => false,
                            _ => return Err("Unknown reading layout".into()),
                        };
                        PRINT_READING_LAYOUT.with(|v| v.set(print));
                        ctx.request_repaint();
                        post_to_host(json!({"type":"wordcraft:readingLayout","layout":layout}));
                        Ok(json!({"layout":layout}))
                    }
                    "zoomIn" => self.run("view.zoomIn", json!({})),
                    "zoomOut" => self.run("view.zoomOut", json!({})),
                    "fit" => self.run("view.pageWidth", json!({})),
                    "previous" => self.run("caret.pageUp", json!({})),
                    "next" => self.run("caret.pageDown", json!({})),
                    "copy" if !editing() => Ok(json!({"text": if self.session.sel.is_collapsed() { String::new() } else { self.session.selected_text() }})),
                    "copy" => { self.run("edit.copy", json!({}))?; Ok(json!({"text":self.session.clipboard_text})) }
                    "outline" => Ok(json!({"items":crate::panes::outline(&self.session.doc)})),
                    "search" => {
                        let text = p["text"].as_str().unwrap_or("");
                        if text.is_empty() { return Ok(json!({"count":0,"results":[]})); }
                        let found = self.run("edit.find", json!({"text":text}))?;
                        let mut items = Vec::new();
                        for m in found["matches"].as_array().into_iter().flatten() {
                            let a: wordcraft_engine::doc::Pos = serde_json::from_value(m["start"].clone()).map_err(|e| e.to_string())?;
                            let b: wordcraft_engine::doc::Pos = serde_json::from_value(m["end"].clone()).map_err(|e| e.to_string())?;
                            let snippet = self.session.doc.para_at(&a).map(|para| {
                                let from = para.clamp(a.off.saturating_sub(30));
                                let to = para.clamp((b.off + 40).min(para.text.len()));
                                format!("{}{}{}", if from > 0 { "…" } else { "" }, para.text.get(from..to).unwrap_or(""), if to < para.text.len() { "…" } else { "" })
                            }).unwrap_or_default();
                            items.push(json!({"snippet":snippet, "pos":a}));
                        }
                        Ok(json!({"count":found["count"].as_u64().unwrap_or(0), "results":items}))
                    }
                    "goToResult" => {
                        let pos: wordcraft_engine::doc::Pos = serde_json::from_value(p["pos"].clone()).map_err(|e| e.to_string())?;
                        self.session.sel = wordcraft_engine::Selection::caret(pos);
                        self.canvas.nav_to_caret = true;
                        self.canvas.scroll_to_caret = false;
                        self.canvas.want_focus = true;
                        Ok(Value::Null)
                    }
                    "text" if editing() => self.run("text.insert", json!({"text":p["text"]})),
                    "undo" if editing() => self.run("edit.undo", json!({})),
                    "redo" if editing() => self.run("edit.redo", json!({})),
                    "edit" if editing() => {
                        let id = p["command"].as_str().unwrap_or("");
                        if !matches!(id, "format.bold" | "format.italic" | "format.underline" | "format.growFont" | "format.shrinkFont" | "format.clear" | "para.alignLeft" | "para.alignCenter" | "para.alignRight" | "insert.pageBreak" | "insert.table" | "select.all") {
                            return Err("Editing command not allowed".into());
                        }
                        self.run(id, p["args"].clone())
                    }
                    "save" | "exportPdf" => {
                        let name = if action == "exportPdf" { "document.pdf" } else { "document.docx" };
                        let copy = wordcraft_engine::cmd::insert::saved_copy(&self.session);
                        let bytes = wordcraft_engine::io::save_bytes(name, copy.as_ref().unwrap_or(&self.session.doc))?;
                        // The host holds a pending-save flag until this snapshot is committed.
                        // Any edit made while the host is writing sets dirty again.
                        if action == "save" && p["savingOriginal"].as_bool() == Some(true) {
                            self.session.dirty = false;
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
