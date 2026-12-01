//! Embedded Android command channel. Only the same-origin parent can enqueue requests.
use std::cell::{Cell, RefCell};
use serde_json::{Value, json};
use wasm_bindgen::{JsCast, closure::Closure};
thread_local! {
    static QUEUE: RefCell<Vec<Value>> = const { RefCell::new(Vec::new()) };
    static INSTALLED: Cell<bool> = const { Cell::new(false) };
    static EDITING: Cell<bool> = const { Cell::new(false) };
}
thread_local! {
    static HOST_DOCUMENT: Cell<Option<u64>> = const { Cell::new(None) };
}
pub(crate) fn bind_document(id: u64) { HOST_DOCUMENT.with(|v| v.set(Some(id))); }
fn check_document(id: u64) -> Result<(), String> {
    if HOST_DOCUMENT.with(Cell::get) == Some(id) { Ok(()) } else { Err("The open document has changed".into()) }
}
pub fn editing() -> bool { EDITING.with(Cell::get) }
pub fn set_editing(value: bool) { EDITING.with(|v| v.set(value)); }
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
impl crate::SheetApp {
    pub(crate) fn apply_host_mode(&mut self, mode: &str, ctx: &egui::Context) -> Result<Value, String> {
        use crate::mobile::Interaction;
        let next = match mode {
            "read" => Interaction::Read,
            // Single and multiple selection both select objects.
            "select" | "single" | "multi" if editing() => Interaction::Select,
            "edit" if editing() => Interaction::Edit,
            _ => return Err("Interaction mode unavailable".into()),
        };
        if next != Interaction::Read && self.session.active().is_some_and(|d| d.wb.has_unsupported_drawing_groups()) {
            return Err(self.ui.language.tr("This workbook is read-only because it contains grouped drawings.").to_owned());
        }
        if next != self.interaction {
            self.settle_drafts()?;
            self.interaction = next;
            self.session.reader_mode = next == Interaction::Read;
            self.grid.reader_selection = Default::default();
            self.grid.touch_pan = false;
            self.grid.drag = crate::grid::Drag::None;
            self.grid.drag_select = false;
            if next == Interaction::Read { self.selected_object = None; }
            self.grid.last_click = None;
            self.grid.filter_menu = None;
            self.grid.list_picker = None;
            self.grid.object_menu = None;
            self.grid.context_menu = None;
            self.grid.header_menu = None;
            self.grid.fill_menu = None;
            self.session.draw_tool.clear();
            self.dialog = None;
            ctx.memory_mut(|memory| { if let Some(id) = memory.focused() { memory.surrender_focus(id); } });
            ctx.request_repaint();
        }
        let data = json!({"type":"gridcraft:interactionMode", "mode":mode});
        if let Some(w) = web_sys::window()
            && let (Ok(Some(parent)), Ok(origin), Ok(message)) = (w.parent(), w.location().origin(), js_sys::JSON::parse(&data.to_string())) {
            let _ = parent.post_message(&message, &origin);
        }
        Ok(json!({"mode":mode}))
    }

    fn dismiss_host_overlay(&mut self, ctx: &egui::Context) -> bool {
        if self.message.take().is_some() {
            if let Some(ed) = &mut self.editor { ed.request_focus = true; }
            return true;
        }
        if egui::Popup::is_any_open(ctx) {
            egui::Popup::close_all(ctx);
            return true;
        }
        if self.macros.question.take().is_some() { return true; }
        if self.dialog.is_some() {
            // Use the dialog's own Cancel path, including nested dialogs and reference picking.
            ctx.data_mut(|data| data.insert_temp(crate::dialogs::host_cancel_id(), true));
            return true;
        }
        if self.grid.context_menu.take().is_some() || self.grid.object_menu.take().is_some()
            || self.grid.header_menu.take().is_some() || self.grid.filter_menu.take().is_some()
            || self.grid.list_picker.take().is_some() || self.grid.fill_menu.take().is_some() {
            return true;
        }
        crate::mobile::dismiss_sheet(self, ctx)
    }

    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        // Only resize the embedded canvas for dialogs. Normal document editing
        // keeps its page geometry and uses the existing caret avoidance.
        thread_local! { static LAST_MODAL: Cell<bool> = const { Cell::new(false) }; }
        let open = self.dialog.is_some();
        if LAST_MODAL.with(|previous| previous.replace(open) != open) {
            post_to_host(json!({"type":"craft:modal", "open":open}));
        }

        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                if matches!(action, "save" | "exportPdf") { check_document(self.session.active().ok_or("No workbook")?.uid)?; }
                match action {
                    // Embedded Grid follows the Android language even if standalone preferences differ.
                    "language" => {
                        let tag = p["language"].as_str().or_else(|| p["code"].as_str()).unwrap_or("en");
                        let lang = crate::i18n::Language::parse(tag).unwrap_or_default();
                        let changed = lang != self.ui.language;
                        let value = self.run("app.language.set", json!({"language":lang.code()}))?;
                        crate::i18n::set_current(ctx, self.ui.language);
                        if changed {
                            crate::SheetApp::setup_context_for_language(ctx, self.ui.dark, self.ui.language);
                            ctx.request_repaint();
                        }
                        Ok(value)
                    }
                    "viewState" => {
                        let d=self.session.active().ok_or("No workbook")?;
                        let scroll=self.view().scroll;
                        Ok(json!({"sheet":d.sheet_index(),"cell":d.selection.active.a1(),"x":scroll.x,"y":scroll.y,"dirty":d.is_dirty() || self.editor.as_ref().is_some_and(|ed| ed.original.as_deref() != Some(&ed.text)) || self.text_box_editor.as_ref().is_some_and(|ed| ed.changed())}))
                    },
                    "restoreView" => {
                        self.run("sheet.activate",json!({"sheet":p["sheet"]}))?;
                        self.run("selection.set",json!({"range":p["cell"]}))?;
                        if let Some(v)=self.view_mut(){v.scroll=egui::vec2(p["x"].as_f64().unwrap_or(0.0) as f32,p["y"].as_f64().unwrap_or(0.0) as f32);}
                        Ok(Value::Null)
                    },
                    "readingColors" => {
                        if p["mode"] == "off" {
                            ctx.data_mut(|d| d.remove::<(egui::Color32, egui::Color32)>(crate::theme::reader_palette_id()));
                            ctx.set_theme(egui::Theme::Light);
                            ctx.request_repaint();
                            return Ok(Value::Null);
                        }
                        let parse = |key: &str| -> Result<egui::Color32, String> {
                            let color = p[key].as_str().and_then(|v| v.strip_prefix('#'))
                                .filter(|v| v.len() == 6).and_then(|v| u32::from_str_radix(v, 16).ok())
                                .ok_or_else(|| format!("Invalid reading color: {key}"))?;
                            Ok(egui::Color32::from_rgb((color >> 16) as u8, (color >> 8) as u8, color as u8))
                        };
                        let palette = (parse("background")?, parse("text")?);
                        ctx.data_mut(|d| d.insert_temp(crate::theme::reader_palette_id(), palette));
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "mode" => {
                        let edit = p["editing"].as_bool().unwrap_or(false);
                        let previous = editing();
                        set_editing(edit);
                        // Legacy hosts select the edit surface with this command alone.
                        let mode = if edit { p["interaction"].as_str().unwrap_or("edit") } else { "read" };
                        if let Err(error) = self.apply_host_mode(mode, ctx) {
                            set_editing(previous);
                            return Err(error);
                        }
                        Ok(json!({"editing":edit}))
                    }
                    "openMobileTools" => {
                        if self.dialog.is_some() || self.message.is_some() || self.macros.question.is_some() || egui::Popup::is_any_open(ctx) {
                            return Ok(json!({"handled":false}));
                        }
                        crate::mobile::open_tools(self, ctx)?;
                        Ok(json!({"handled":true}))
                    }
                    "dismissOverlay" => {
                        let handled = self.dismiss_host_overlay(ctx);
                        if handled { ctx.request_repaint(); }
                        Ok(json!({"handled":handled}))
                    }
                    "interactionMode" => self.apply_host_mode(p["mode"].as_str().unwrap_or_default(), ctx),
                    "zoomIn" | "zoomOut" => {
                        let z = self.session.active().and_then(|d| d.wb.active()).map(|s| s.zoom).unwrap_or(100);
                        self.run("view.zoom", json!({"percent":(i32::from(z)+if action=="zoomIn"{25}else{-25}).clamp(25,400)}))
                    }
                    "fit" => self.run("view.zoom100", json!({})),
                    "previous" => self.run("sheet.previous", json!({})),
                    "next" => self.run("sheet.next", json!({})),
                    "sheets" => {
                        let d=self.session.active().ok_or("No workbook")?;
                        Ok(json!({"items":d.wb.sheets.iter().enumerate().map(|(i,s)| json!({"index":i,"name":s.name})).collect::<Vec<_>>()}))
                    }
                    "search" => {
                        let text=p["text"].as_str().unwrap_or("");
                        if text.is_empty() { return Ok(json!({"count":0,"results":[]})); }
                        // Find reports "not found" as an error; a search box shows that as no results.
                        Ok(self.run("edit.find", json!({"what":text,"all":true,"within":"workbook"}))
                            .unwrap_or_else(|_| json!({"count":0,"results":[]})))
                    }
                    "copy" if self.session.reader_mode => {
                        let range = self.grid.reader_selection.range.ok_or("No cells selected")?;
                        let doc = self.session.active().ok_or("No workbook")?;
                        let mut text = gridcraft_engine::display::range_text(&doc.wb, doc.sheet_index(), range);
                        // The engine terminates each TSV record, including the last one.
                        if text.ends_with('\n') { text.pop(); }
                        Ok(json!({"text":text,"range":range.a1()}))
                    }
                    "copy" => self.run("edit.copy", json!({})),
                    "text" if self.interaction == crate::mobile::Interaction::Edit => {
                        let cell = self.session.active().ok_or("No workbook")?.selection.active.a1();
                        self.run("cell.set", json!({"cell":cell,"input":p["text"]}))
                    }
                    "undo" if !self.session.reader_mode => self.run("edit.undo", json!({})),
                    "redo" if !self.session.reader_mode => self.run("edit.redo", json!({})),
                    "save" | "exportPdf" => {
                        // Export is not a document mutation; keep the reader gate closed afterward.
                        let read = self.session.reader_mode; self.session.reader_mode = false;
                        let r = self.run(if action=="save" {"file.saveBytes"}else{"file.exportPdf"}, json!({"format":"xlsx"}));
                        self.session.reader_mode = read;
                        if r.is_ok() && action == "save" && p["savingOriginal"].as_bool() == Some(true) {
                            let doc = self.session.active_mut().ok_or("No workbook")?;
                            doc.saved = doc.wb.clone();
                        }
                        r
                    }
                    _ => Err("Command not allowed in current mode".into()),
                }
            })();
            reply(&request, result);
        }
    }
}
