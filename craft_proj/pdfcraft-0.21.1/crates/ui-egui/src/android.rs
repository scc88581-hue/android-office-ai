//! Embedded Android command channel. Only the same-origin parent can enqueue requests.
use std::cell::{Cell, RefCell};
use serde_json::{Value, json};
use wasm_bindgen::{JsCast, closure::Closure};
use std::sync::Arc;

type AfterExport = Box<dyn FnOnce(&mut crate::PdfCraftApp) + Send>;
type AndroidExport = crate::mobile_delivery::PendingFile<std::vec::IntoIter<(String, Arc<Vec<u8>>)>, AfterExport>;
struct OriginalSave {
    token: u32,
    request: Option<String>,
    document: u64,
    redactions: usize,
    lost_redaction: bool,
    snapshot: pdfcraft_engine::PreparedSave,
}
thread_local! {
    static QUEUE: RefCell<Vec<(Value, Vec<js_sys::ArrayBuffer>)>> = const { RefCell::new(Vec::new()) };
    static INSTALLED: Cell<bool> = const { Cell::new(false) };
    static EDITING: Cell<bool> = const { Cell::new(false) };
}
thread_local! {
    static HOST_DOCUMENT: Cell<Option<u64>> = const { Cell::new(None) };
    static EXPORT: RefCell<Option<AndroidExport>> = const { RefCell::new(None) };
    static ORIGINAL_SAVE: RefCell<Option<OriginalSave>> = const { RefCell::new(None) };
}
pub(crate) fn bind_document(id: u64) {
    HOST_DOCUMENT.with(|v| v.set(Some(id)));
    EXPORT.with(|v| v.take());
    ORIGINAL_SAVE.with(|v| v.take());
}
pub(crate) fn applying_redaction(document: u64, applied_before: usize) {
    ORIGINAL_SAVE.with(|slot| {
        if let Some(save) = slot.borrow_mut().as_mut()
            && save.document == document && applied_before < save.redactions {
            // A new Apply on an Undo branch replaces a redaction from the snapshot.
            // This becomes relevant only if that snapshot is actually written.
            save.lost_redaction = true;
        }
    });
}
fn check_document(id: u64) -> Result<(), String> {
    if HOST_DOCUMENT.with(Cell::get) == Some(id) { Ok(()) } else { Err("The open document has changed".into()) }
}
pub fn editing() -> bool { EDITING.with(Cell::get) }
pub fn set_editing(value: bool) { EDITING.with(|v| v.set(value)); }
pub fn drain(ctx: &egui::Context) -> Vec<(Value, Vec<js_sys::ArrayBuffer>)> {
    INSTALLED.with(|installed| {
        if installed.replace(true) { return; }
        let Some(w) = web_sys::window() else { return };
        let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin()) else { return };
        let native_ime = w.frame_element().ok().flatten().is_some_and(|el| el.has_attribute("data-native-ime"));
        ctx.data_mut(|d| d.insert_temp(egui::Id::unique("craft-native-ime"), native_ime));
        let ctx = ctx.clone();
        let listener = Closure::<dyn FnMut(web_sys::MessageEvent)>::new(move |e: web_sys::MessageEvent| {
            if e.origin() != origin || !e.source().is_some_and(|s| js_sys::Object::is(&s, &parent)) { return; }
            let Ok(raw) = js_sys::JSON::stringify(&e.data()) else { return };
            let Some(raw) = raw.as_string() else { return };
            let Ok(value) = serde_json::from_str::<Value>(&raw) else { return };
            if value["type"] != "craft:command" { return; }
            let images = js_sys::Reflect::get(&e.data(), &"images".into()).ok()
                .and_then(|v| v.dyn_into::<js_sys::Array>().ok())
                .map(|items| items.iter().filter_map(|v| v.dyn_into::<js_sys::ArrayBuffer>().ok()).collect())
                .unwrap_or_default();
            QUEUE.with(|q| { if q.borrow().len() < 32 { q.borrow_mut().push((value, images)); } });
            ctx.request_repaint();
        });
        if w.add_event_listener_with_callback("message", listener.as_ref().unchecked_ref()).is_ok() { listener.forget(); }
    });
    QUEUE.with(|q| std::mem::take(&mut *q.borrow_mut()))
}
pub(crate) fn post_parent(value: &Value) {

    if let Some(w) = web_sys::window() {

        if let (Ok(Some(parent)), Ok(origin), Ok(message)) = (w.parent(), w.location().origin(), js_sys::JSON::parse(&value.to_string())) {

            let _ = parent.post_message(&message, &origin);

        }

    }

}

pub fn reply(request: &Value, result: Result<Value, String>) {
    let value = match result {
        Ok(data) => json!({"type":"craft:reply", "id":request["id"], "ok":true, "data":data}),
        Err(error) => { log::error!("CRAFT_COMMAND_FAILED: {error}"); json!({"type":"craft:reply", "id":request["id"], "ok":false, "error":error}) }
    };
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
thread_local! {

    static LAST_READER_PAGE: Cell<Option<(usize, u16)>> = const { Cell::new(None) };

}



impl crate::PdfCraftApp {
    pub(crate) fn start_android_export(&mut self, files: Vec<(String, Arc<Vec<u8>>)>, after: AfterExport) {
        if EXPORT.with(|slot| slot.borrow().is_some()) {
            self.notify_tr("An export is already in progress.");
            return;
        }
        self.send_next_export(crate::mobile_delivery::PendingFile::new(files.into_iter(), after));
    }

    fn send_next_export(&mut self, mut batch: AndroidExport) {
        if let Some((name, bytes)) = batch.next() {
            if crate::editing::post_file_to_parent(&name, &bytes, false, false, Some(batch.token())) {
                EXPORT.with(|slot| slot.replace(Some(batch)));
            } else {
                post_parent(&json!({"type":"craft:exportFinished","written":false}));
                self.notify_fmt("Couldn't write {name}: {e}", &[("name", &name), ("e", "Android export unavailable")]);
            }
        } else if let Some(done) = batch.finish() {
            done(self);
            post_parent(&json!({"type":"craft:exportFinished","written":true}));
        }
    }

    fn android_export_ack(&mut self, token: u32, written: bool) {
        if let Some(mut batch) = EXPORT.with(|slot| slot.take()) {
            if !batch.acknowledge(token, written) { EXPORT.with(|slot| slot.replace(Some(batch))); }
            else if written { self.send_next_export(batch); }
            else {
                self.notify_tr("Export failed. The source pages were kept.");
                post_parent(&json!({"type":"craft:exportFinished","written":false}));
            }
        }
    }

    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        // Only resize the embedded canvas for dialogs. Normal document editing
        // keeps its page geometry and uses the existing caret avoidance.
        thread_local! { static LAST_MODAL: Cell<bool> = const { Cell::new(false) }; }
        let open = self.modal_open() || self.active.and_then(|index| self.views.get(index)).is_some_and(|view| view.find.is_some());
        if LAST_MODAL.with(|previous| previous.replace(open) != open) {
            post_parent(&json!({"type":"craft:modal", "open":open}));
        }


        if let Some(view) = self.active.and_then(|i| self.views.get(i))

            && view.goto.is_none()

            && let Some(doc) = self.session.get(view.id)

            && let Some((page, [x, y])) = view.bookmark_position(&doc.info)

            && let Some(info) = doc.info.pages.get(page)

        {

            let fraction = info.dest_fraction(x, y, view.rotation)[1].unwrap_or(0.0);

            let position = (page, (fraction * 256.0).round() as u16);

            LAST_READER_PAGE.with(|last| {

                if last.replace(Some(position)) != Some(position) {

                    log::info!("EPUB_PDF_PAGE {} {}", position.0, position.1);

                }

            });

        }

        if let Some(view) = self.active.and_then(|i| self.views.get_mut(i)) && view.mobile_modes {
            if self.quick_tool != crate::QuickTool::EditText { view.object_mode = false; }
            let mode = match self.quick_tool {
                crate::QuickTool::Hand | crate::QuickTool::Select => "read",
                crate::QuickTool::AddText => "edit",
                crate::QuickTool::EditText if view.object_mode => "select",
                _ => "tools",
            };
            let doc = self.session.get(view.id);
            let editing_text = view.content.draft.is_some() || view.line_editor.is_some();
            let selected = if editing_text {
                view.content.draft.as_ref().and_then(|d| d.selection.as_ref())
                    .or_else(|| view.line_editor.as_ref().and_then(|d| d.selection.as_ref())).is_some_and(|r| !r.is_empty())
            } else {
                matches!(mode, "edit" | "select") && (view.objects.count() > 0 || view.image_selection.is_some() || view.content.selected.is_some())
            };
            let can_copy = (selected || mode == "read" && view.has_finished_touch_selection()) && doc.is_some_and(|doc| doc.allows_copying());
            let can_paste = matches!(mode, "edit" | "select") && self.object_clipboard.is_some()
                && doc.is_some_and(|doc| doc.allows_modification());
            if mode != "read" || self.compact.sheet.is_some() || self.all_tools_full {
                view.reading_note = None;
            }
            thread_local! { static LAST_NOTE: RefCell<Option<(bool, String, bool)>> = const { RefCell::new(None) }; }
            LAST_NOTE.with(|last| {
                let mut last = last.borrow_mut();
                let note = view.reading_note.as_ref().map(|(top, text)| (*top, text.as_str(), doc.is_some_and(|d| d.allows_copying())));
                if last.as_ref().map(|(top,text,copy)| (*top,text.as_str(),*copy)) != note {
                    *last = note.map(|(top,text,copy)| (top,text.to_owned(),copy));
                    post_parent(&json!({"type":"pdfcraft:readingNote","note":note,"title":tl!("Comments"),"copy":tl!("Copy"),"close":tl!("Close")}));
                }
            });
            thread_local! { static LAST: Cell<Option<(u64, &'static str, bool, bool)>> = const { Cell::new(None) }; }
            if LAST.with(|last| last.replace(Some((view.id.0, mode, can_copy, can_paste))) != Some((view.id.0, mode, can_copy, can_paste))) {
                post_parent(&json!({"type":"pdfcraft:interactionMode","mode":mode,"canCopy":can_copy,"canPaste":can_paste}));
            }
        }

        for (request, images) in drain(ctx) {

            let action = request["action"].as_str().unwrap_or("");

            let p = &request["params"];

            let result = (|| -> Result<Value, String> {

                if action=="tool" { return pdf_tool(p); }

                if action=="aiResult" {

                    crate::ai_host::finish(p["request"].as_str().unwrap_or(""), p["ok"].as_bool().unwrap_or(false), p["text"].as_str().unwrap_or(""));

                    ctx.request_repaint();

                    return Ok(Value::Null);

                }

                // The soft keyboard's height in CSS pixels: the page view keeps its size while it
                // is up (the WebView is not resized), so the view scrolls the box being typed into
                // above the keyboard instead of the whole page reflowing under it.
                if action=="ime" {

                    let height=p["height"].as_f64().unwrap_or(0.0).max(0.0) as f32;

                    ctx.data_mut(|d| d.insert_temp(egui::Id::new("craft-ime-height"), height));

                    ctx.request_repaint();

                    return Ok(Value::Null);

                }

                // Self-check for the document font chain. A build without craft-fonts still
                // succeeds, then refuses every Chinese character when text is written. Asking the
                // *running* wasm is the only check a stale bundle cannot fool; the host and the
                // release script use it to prove the shipped engine can write Chinese.
                if action=="fontProbe" {

                    let sample=p["text"].as_str().unwrap_or("哈可这们说时汉书");

                    let t=pdfcraft_engine::AddedText { text:sample.to_string(), ..Default::default() };

                    let hans: Vec<&str> = pdfcraft_fonts::document_hans_fonts().iter().map(|f| f.family).collect();

                    let jpan: Vec<&str> = pdfcraft_fonts::document_japanese_fonts_for_style(false,false).iter().map(|f| f.family).collect();

                    return Ok(json!({

                        "hansFaces": hans,

                        "japaneseFaces": jpan,

                        "undrawable": pdfcraft_engine::first_undrawable(&t).map(|c| format!("U+{:04X}", u32::from(c))),

                    }));

                }

                let i=self.active.ok_or("No PDF")?;

                let id=self.views[i].id;

                if matches!(action, "save" | "printSnapshot") {
                    check_document(id.0)?;
                    if !self.commit_typing_in(id) { return Err("Could not apply the current edit".into()); }
                }
                match action {

                    "exportAck" => {
                        self.android_export_ack(p["receipt"].as_u64().and_then(|v| u32::try_from(v).ok()).unwrap_or(0), p["written"].as_bool() == Some(true));
                        Ok(json!({}))
                    }
                    "viewState" => Ok(json!({"dirty":self.has_unsaved_work(i)})),

                    "mode" => {

                        let edit=p["editing"].as_bool().unwrap_or(false); set_editing(edit);

                        self.enter_mode(if edit {crate::Mode::Edit}else{crate::Mode::Read});

                        self.quick_tool=if edit {crate::QuickTool::Select}else{crate::QuickTool::Hand};

                        Ok(json!({"editing":edit}))

                    }

                    "documentProperties" => { if self.execute("file.properties") { Ok(json!({})) } else { Err("Document properties are unavailable".into()) } }
                    "dismissPhoneOverlay" => {
                        let handled = self.compact.reply.take().is_some() || self.compact.delete_request.take().is_some()
                            || self.views[i].find.take().is_some();
                        Ok(json!({"handled":handled}))
                    }
                    "find" => {
                        self.compact.sheet=None; self.all_tools_full=false; self.views[i].close_organize();
                        self.views[i].open_find();
                        if let Some(find)=self.views[i].find.as_mut() { find.in_panel=false; }
                        Ok(json!({}))
                    }
                    "settings" => { self.execute("app.preferences"); Ok(json!({})) }
                    "interactionMode" => {
                        let mode = p["mode"].as_str().ok_or("Missing PDF mode")?;
                        let tool = match mode {
                            "read" => crate::QuickTool::Select,
                            "edit" => crate::QuickTool::AddText,
                            // Selecting objects: one at a time, or several for a group action.
                            "select" | "single" | "multi" => crate::QuickTool::EditText,
                            _ => return Err("Unknown PDF mode".into()),
                        };
                        if mode != "read" && !self.session.get(id).is_some_and(|doc| doc.allows_modification()) {
                            return Err("This PDF does not allow editing".into());
                        }
                        if !self.close_text_editors(i, id) { return Err("Finish or discard the current text first".into()); }
                        egui::Popup::close_all(ctx);
                        self.compact.sheet = None;
                        self.all_tools_full = false;
                        self.left_open = false;
                        if self.left == crate::LeftPanel::Tool("form") {
                            self.left = crate::LeftPanel::AllTools;
                            self.form_preview = false;
                        }
                        self.quick_tool = tool;
                        let view = &mut self.views[i];
                        ctx.options_mut(|o| o.input_options.max_click_duration = 0.45);
                        view.mobile_modes = true;
                        view.pin_page_thumb = mode != "read";
                        let edit_selection = view.object_mode && mode == "edit";
                        view.object_mode = matches!(mode, "select" | "single" | "multi");
                        view.mobile_return_to_objects = view.object_mode;
                        view.clear_selection();
                        if edit_selection {
                            let mut objects = std::mem::take(&mut view.objects);
                            objects.cancel_pointer_gesture();
                            view.clear_mode_gestures();
                            let doc = self.session.get(id).ok_or("No PDF")?;
                            let mut added = view.content.selected;
                            if let Some((page, targets)) = objects.selection()
                                && let [target] = targets.as_slice()
                            {
                                match target.kind {
                                    pdfcraft_engine::ObjectKind::Text => {
                                        view.pending_text_open = doc.text_blocks(page).get(target.index)
                                            .map(|block| (page, pdfcraft_engine::BlockKey::of(block)));
                                    }
                                    pdfcraft_engine::ObjectKind::Added => added = Some((page, target.index)),
                                    _ => {}
                                }
                            }
                            if let Some((page, index)) = added
                                && let Some(item) = doc.added().iter().filter(|a| a.page == page).nth(index)
                                && let pdfcraft_engine::AddedContent::Text(text) = &item.content
                            {
                                view.content.edit_existing_text(page, index, text);
                            }
                            if view.pending_text_open.is_none() && view.content.draft.is_none() {
                                view.objects = objects;
                            }
                        } else {
                            view.image_selection = None;
                            view.content.selected = None;
                            view.clear_mode_gestures();
                        }
                        // After the clears: they reset the touch modes (clear_mode_gestures does),
                        // so setting this before them left 多选 tapping like 单选 and dragging the
                        // page instead of a selection rectangle.
                        if matches!(mode, "single" | "multi") {
                            view.phone_additive = mode == "multi";
                        }
                        ctx.request_repaint();
                        Ok(json!({"mode":mode}))
                    }

                    "readingColors" => {

                        let mode = p["mode"].as_str().ok_or("Missing reading color mode")?;

                        let mut colors = pdfcraft_render::ReadingColors::parse(

                            mode,

                            p["text"].as_str(),

                            p["background"].as_str(),

                            p["only_black"].as_bool(),

                            p["line_art"].as_bool(),

                        ).map_err(|e| e.to_string())?;

                        // The reader's own theme picks these, and it outlives this document: remember
                        // them app-wide so a reopened or reloaded file keeps them too.
                        colors.scan_negative = colors.params.is_some() && p["scan_negative"].as_bool() == Some(true);
                        self.set_reading_colors(colors);

                        ctx.request_repaint();

                        Ok(json!({

                            "mode": colors.mode_name(),

                            "text": colors.text_hex(),

                            "background": colors.background_hex(),

                        }))

                    }

                    // The reader draws the file with the theme chosen in the reader's settings,
                    // not the device's: Light for the white and paper pages, Dark for the night
                    // ones. Pinning the preference also stops the engine from following the
                    // system theme underneath it.
                    "theme" => {

                        let kind = match p["kind"].as_str().unwrap_or("") {

                            "dark" => crate::theme::ThemePreference::Dark,

                            "light" => crate::theme::ThemePreference::Light,

                            other => return Err(format!("theme kind must be light or dark, not {other:?}")),

                        };

                        self.set_theme_preference(kind);

                        ctx.request_repaint();

                        Ok(json!({"theme": match self.theme {

                            crate::theme::ThemeKind::Dark => "dark",

                            crate::theme::ThemeKind::Light => "light",

                        }}))

                    }

                    "select" => { self.quick_tool=if p["enabled"].as_bool().unwrap_or(false){crate::QuickTool::Select}else{crate::QuickTool::Hand}; Ok(Value::Null) }

                    "goToPage" => {

                        let page = p["page"].as_u64().ok_or("Missing page")? as usize;

                        let view = &mut self.views[i];

                        view.go_to_page(page);

                        let y = p["fraction"].as_f64().unwrap_or(0.0).clamp(0.0, 1.0) as f32;

                        view.goto = Some((view.current, y));

                        ctx.request_repaint();

                        Ok(json!({"page":view.current}))

                    }

                    "previous" | "next" => { self.views[i].step_page(action=="next"); Ok(Value::Null) }

                    "readingMargins" => {
                        if p["trim"].as_bool() == Some(true) {
                            self.fit_visible(i)?;
                            self.views[i].trimmed_scroll_x = Some(self.views[i].last_scroll.x);
                        } else {
                            self.views[i].trimmed_scroll_x = None;
                            self.views[i].fit = crate::canvas::Fit::Width;
                        }
                        Ok(Value::Null)
                    }
                    "zoomIn" | "zoomOut" => { self.views[i].zoom_step(action=="zoomIn"); Ok(Value::Null) }

                    "fit" => { self.views[i].set_fit(crate::canvas::Fit::Width); Ok(Value::Null) }

                    "copyObject" | "cutObject" => {
                        let cutting = action == "cutObject";
                        let view = &self.views[i];
                        if !self.session.get(id).is_some_and(|d| d.allows_copying() && (!cutting || d.allows_modification())) {
                            return Err("Restricted PDF".into());
                        }
                        if view.content.draft.is_some() || view.line_editor.is_some() {
                            let text = view.content.draft.as_ref().and_then(|d| d.text.get(d.selection.clone()?))
                                .or_else(|| view.line_editor.as_ref().and_then(|d| d.text.get(d.selection.clone()?)))
                                .filter(|s| !s.is_empty()).ok_or("Select text first")?;
                            if crate::android_clipboard::request("writeText", text).as_deref() != Some("ok") {return Err("Clipboard unavailable".into());}
                            if cutting {
                                ctx.input_mut(|input| input.events.push(egui::Event::Key { key:egui::Key::Backspace,physical_key:None,pressed:true,repeat:false,modifiers:egui::Modifiers::NONE }));
                            }
                            self.object_clipboard = None;
                        } else if !(self.views[i].object_mode || self.quick_tool == crate::QuickTool::AddText) || !self.copy_objects(i, ctx, cutting) {
                            return Err("Could not copy the selected object".into());
                        }
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "pasteSystem" => {
                        let view = &self.views[i];
                        let object_selection = self.quick_tool == crate::QuickTool::EditText && view.object_mode;
                        if !(self.quick_tool == crate::QuickTool::AddText || object_selection) || !self.session.get(id).is_some_and(|d| d.allows_modification()) {
                            return Err("PDF editing required".into());
                        }
                        let page = view.paste_target.map_or(view.current, |t| t.0);
                        let info = &self.session.get(id).unwrap().info.pages[page];
                        let at = view.paste_target.map(|t| t.1).unwrap_or_else(|| info.view_to_user(info.width/2.0, info.height/2.0).map(f64::from));
                        if p["kind"] == "items" {
                            let items = p["items"].as_array().ok_or("Missing clipboard items")?;
                            let edits = clipboard_edits(info, page, at, items, &images)?;
                            if !self.close_text_editors(i, id) { return Err("Finish the current text first".into()); }
                            let before = self.session.get(id).unwrap().editable_objects(page).map_err(|e| e.to_string())?;
                            if !self.apply_edit(pdfcraft_engine::Edit::Batch { label: tl!("Paste").into(), edits }) {
                                return Err("Could not paste clipboard items".into());
                            }
                            let after = self.session.get(id).unwrap().editable_objects(page).map_err(|e| e.to_string())?;
                            let view = &mut self.views[i];
                            view.clear_mode_gestures();
                            view.content.selected = None;
                            view.image_selection = None;
                            view.objects.select_pasted(page, &before, after);
                            view.object_mode = true;
                            self.quick_tool = crate::QuickTool::EditText;
                            ctx.request_repaint();
                            return Ok(Value::Null);
                        }
                        if p["kind"] == "image" {
                            let bytes = match images.first() {
                                Some(buffer) if (1..=16*1024*1024).contains(&buffer.byte_length()) => js_sys::Uint8Array::new(buffer).to_vec(),
                                None => crate::android_clipboard::image().ok_or("No clipboard image")?,
                                _ => return Err("Unsupported image size".into()),
                            };
                            if pdfcraft_engine::image_dimensions(&bytes).is_none() { return Err("Invalid clipboard image".into()); }
                            if !self.close_text_editors(i, id) || !self.paste_encoded_image_at(page, at, bytes) { return Err("Cannot paste image".into()); }
                            self.quick_tool = crate::QuickTool::EditText;
                            self.views[i].object_mode = true;
                        } else {
                            let text = p["text"].as_str().map(str::to_owned).or_else(|| crate::android_clipboard::request("readText", "")).filter(|s| !s.is_empty()).ok_or("Clipboard is empty")?;
                            if pdfcraft_engine::is_xfdf_comments(&text) {
                                if !self.close_text_editors(i, id) || !self.paste_comments(i, Some(text), Some((page, at))) {
                                    return Err("Cannot paste annotations".into());
                                }
                                ctx.request_repaint();
                                return Ok(Value::Null);
                            }
                            if view.content.draft.is_none() && view.line_editor.is_none() {
                                let pt = info.user_to_view(at[0] as f32, at[1] as f32);
                                self.views[i].content.start_text(page, [pt[0] as f64,(info.height-pt[1]) as f64], info.width as f64, &self.text_style);
                                if let Some(draft) = &mut self.views[i].content.draft {draft.text = text;}
                            } else {
                                ctx.input_mut(|input| input.events.push(egui::Event::Paste(text)));
                            }
                        }
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "closeReadingNote" => {
                        self.views[i].reading_note = None;
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "copyReadingNote" => {
                        if !self.may_copy(id) {return Err("Copying is restricted".into());}
                        let (_, text) = self.views[i].reading_note.as_ref().ok_or("No annotation selected")?;
                        if crate::android_clipboard::request("writeText", text).as_deref() != Some("ok") {return Err("Clipboard unavailable".into());}
                        Ok(Value::Null)
                    }
                    "pasteObject" => {
                        let view = &self.views[i];
                        if !(self.quick_tool == crate::QuickTool::AddText || self.quick_tool == crate::QuickTool::EditText && view.object_mode)
                            || !self.session.get(id).is_some_and(|d| d.allows_modification()) {
                            return Err("PDF editing required".into());
                        }
                        let target = view.paste_target;
                        let clipboard = self.object_clipboard.as_ref().ok_or("Clipboard is empty")?;
                        if (view.content.draft.is_some() || view.line_editor.is_some())
                            && clipboard.clip().objects().len() == 1 && clipboard.clip().objects()[0].content_type == "text" {
                            let text = clipboard.clip().text();
                            if !text.is_empty() {
                                ctx.input_mut(|input| input.events.push(egui::Event::Paste(text)));
                                ctx.request_repaint();
                                return Ok(Value::Null);
                            }
                        }
                        if !self.close_text_editors(i, id) || !self.paste_objects_at(i, target) {
                            return Err("Could not paste the object onto this page".into());
                        }
                        self.quick_tool = crate::QuickTool::EditText;
                        let view = &mut self.views[i];
                        view.object_mode = true;
                        view.paste_target = None;
                        view.content.selected = None;
                        view.image_selection = None;
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "copy" => {

                        if !self.may_copy(id) {return Err("This PDF does not permit copying".into());}

                        Ok(json!({"text":self.views[i].selected_text().filter(|s|!s.is_empty()).ok_or("请先选择文字")?}))

                    }

                    // What the AI sees of the document: for the asked pages (or a window from
                    // `start`), the page size, every paragraph with its geometry and formatting,
                    // the images, the editable objects and the outline. Numbering matches
                    // `editBlock`/`moveObjects`/`deleteObjects`.
                    "inspect" => {

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let total=doc.info.pages.len();

                        let requested: Vec<usize> = match p["pages"].as_array() {

                            Some(list) => list.iter().filter_map(|v|v.as_u64().map(|n|n as usize)).collect(),

                            None => match p["page"].as_u64() {

                                Some(page) => vec![page as usize],

                                None => {

                                    let start=(p["start"].as_u64().unwrap_or(0) as usize).min(total.saturating_sub(1));

                                    let count=p["maxPages"].as_u64().unwrap_or(8).max(1) as usize;

                                    (start..total.min(start.saturating_add(count))).collect()

                                }

                            },

                        };

                        let max_chars=p["maxChars"].as_u64().unwrap_or(6000).max(200) as usize;

                        let with_objects=p["objects"].as_bool().unwrap_or(true);

                        let mut used=0usize;

                        let mut truncated=requested.len()>16;

                        let mut pages=Vec::new();

                        for page in requested.into_iter().take(16) {

                            let Some(info)=doc.info.pages.get(page) else { continue };

                            let mut blocks=Vec::new();

                            for (index,block) in doc.text_blocks(page).iter().enumerate() {

                                let text=block.text.trim();

                                if text.is_empty() { continue; }

                                let cost=text.chars().count()+48;

                                if used+cost>max_chars { truncated=true; break; }

                                used+=cost;

                                blocks.push(json!({
                                    "index":index,
                                    "text":text,
                                    "rect":view_rect(info,block.rect),
                                    "font":block.base_font,
                                    "size":block.size,
                                    "bold":block.bold,
                                    "italic":block.italic,
                                    "color":block.color,
                                    "rotation":block.rotation,
                                    "invisible":block.invisible,
                                }));

                            }

                            let images: Vec<Value>=doc.page_images(page).iter().enumerate().map(|(index,img)|json!({
                                "index":index,
                                "rect":view_rect(info,img.rect),
                                "visibleRect":img.visible_rect.map(|r|view_rect(info,r)),
                                "width":img.width,
                                "height":img.height,
                                "isForm":img.is_form,
                            })).collect();

                            let objects: Vec<Value>=if with_objects {

                                doc.editable_objects(page).map(|list|list.iter().map(|o|json!({
                                    "kind":o.target.kind.as_str(),
                                    "index":o.target.index,
                                    "rect":view_rect(info,o.rect),
                                    "type":o.content_type,
                                    "text":o.text,
                                })).collect()).unwrap_or_default()

                            } else { Vec::new() };

                            pages.push(json!({
                                "page":page,
                                "width":info.width,
                                "height":info.height,
                                "crop":info.crop,
                                "rotation":info.rotation,
                                "blocks":blocks,
                                "images":images,
                                "objects":objects,
                            }));

                            if truncated { break; }

                        }

                        let mut outline=Vec::new();

                        let mut stack: Vec<(&pdfcraft_render::OutlineItem, usize)>=doc.info.outline.iter().rev().map(|item|(item,0usize)).collect();

                        while let Some((item,level))=stack.pop() {

                            if outline.len()>=80 { break; }

                            outline.push(json!({"title":item.title,"page":item.page,"level":level}));

                            for child in item.children.iter().rev() { stack.push((child,level+1)); }

                        }

                        Ok(json!({"total":total,"pages":pages,"outline":outline,"truncated":truncated}))

                    }

                    // Find the paragraphs a phrase occurs in, so the model can locate its target
                    // without loading the whole document.
                    "searchText" => {

                        let query=p["query"].as_str().unwrap_or("").trim().to_lowercase();

                        if query.is_empty() { return Err("搜索词是空的".into()); }

                        let limit=p["max"].as_u64().unwrap_or(20).clamp(1,50) as usize;

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        search_visible_blocks(doc, &query, limit)

                    }

                    // The AI edit flow: the paragraphs of the pages the model is shown, numbered
                    // exactly as `editBlock` takes them, so an answer can name the one it rewrites.
                    "blocks" => {

                        let max_chars=p["maxChars"].as_u64().unwrap_or(24_000) as usize;

                        let max_pages=p["maxPages"].as_u64().unwrap_or(60) as usize;

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let total=doc.info.pages.len();

                        let mut pages=Vec::new();

                        let mut used=0usize;

                        let mut truncated=total>max_pages;

                        for page in 0..total.min(max_pages) {

                            let Some(info)=doc.info.pages.get(page) else { continue };

                            let mut items=Vec::new();

                            for (index,block) in doc.text_blocks(page).iter().enumerate() {

                                let text=block.text.trim();

                                if text.is_empty() { continue; }

                                let cost=text.chars().count()+16;

                                if used+cost>max_chars { truncated=true; break; }

                                used+=cost;

                                items.push(json!({"index":index,"text":text,
                                    "rect":view_rect(info,block.rect),
                                    "size":block.size,"bold":block.bold,"italic":block.italic,
                                    "font":block.base_font}));

                            }

                            let images: Vec<Value>=doc.page_images(page).iter().enumerate().map(|(index,img)|json!({
                                "index":index,
                                "rect":view_rect(info,img.rect),
                                "visibleRect":img.visible_rect.map(|r|view_rect(info,r)),
                            })).collect();

                            if !items.is_empty() || !images.is_empty() {
                                pages.push(json!({"page":page,"width":info.width,"height":info.height,
                                    "blocks":items,"images":images}));
                            }

                            if truncated { break; }

                        }

                        Ok(json!({"pages":pages,"total":total,"truncated":truncated}))

                    }

                    // An AI rewrite: replace paragraph `block` of `page` in place, keeping its
                    // font, size and colour. `expect` is the paragraph's old opening, so a number
                    // that moved (an earlier rewrite merged paragraphs) fails instead of
                    // rewriting the wrong paragraph.
                    "editBlock" if editing() => {

                        let page=p["page"].as_u64().ok_or("Missing page")? as usize;

                        let block=p["block"].as_u64().ok_or("Missing block")? as usize;

                        let text=p["text"].as_str().unwrap_or("").trim().to_string();

                        if text.is_empty() { return Err("改写后的段落是空的".into()); }

                        let current=self.session.get(id).and_then(|doc| doc.text_blocks(page).get(block).map(|b|b.text.clone())).ok_or_else(||format!("第 {} 页没有第 {} 段",page+1,block+1))?;

                        let current_flat=flatten_text(&current);

                        if current_flat.is_empty() { return Err(format!("第 {} 页第 {} 段没有可改写的文字",page+1,block+1)); }

                        let expect_flat=flatten_text(p["expect"].as_str().unwrap_or(""));

                        if !expect_flat.is_empty()&&!current_flat.contains(&expect_flat)&&!expect_flat.contains(&current_flat) {

                            return Err(format!("第 {} 页第 {} 段的原文已变化，未改写",page+1,block+1));

                        }

                        let style=block_style(&p["style"]);

                        self.session.apply(id,pdfcraft_engine::Edit::EditTextBlock{page,block,text,style}).map_err(|e|e.to_string())?;

                        self.views[i].page_changed(page);

                        self.views[i].go_to_page(page);

                        ctx.request_repaint();

                        Ok(json!({"page":page,"block":block}))

                    }

                    "text" if editing() => {

                        // The answer goes on a page of its own at the end of the document: written
                        // over the open page it would cover that page's own text.
                        let shown=self.views[i].current;

                        let size=self.views[i].displayed_page_size(shown).unwrap_or((595.0,842.0));

                        let text=fit_added_text(p["text"].as_str().unwrap_or(""),[f64::from(size.0),f64::from(size.1)])?;

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let at=doc.info.pages.len();

                        let (w,h)=doc.info.pages.get(shown).map(|p|(f64::from(p.width).max(1.0),f64::from(p.height).max(1.0))).unwrap_or((595.0,842.0));

                        self.session.apply(id,pdfcraft_engine::Edit::InsertBlankPage{at,width:w,height:h}).map_err(|e|e.to_string())?;

                        if let Err(e)=self.session.apply(id,pdfcraft_engine::Edit::AddText{page:at,text}) {

                            let _=self.session.undo(id);

                            return Err(e.to_string());

                        }

                        if let Some(doc)=self.session.get(id) { self.views[i].document_changed(&doc.info); }

                        self.views[i].go_to_page(at);

                        ctx.request_repaint();

                        Ok(json!({"page":at}))

                    }

                    // Object-level edits: the objects `inspect` lists can be moved or deleted, and
                    // new text, a header/footer, page-structure changes and a bookmark are added.
                    "moveObjects" if editing() => {

                        let page=p["page"].as_u64().ok_or("Missing page")? as usize;

                        let targets=object_targets(&p["objects"])?;

                        let delta=[p["dx"].as_f64().unwrap_or(0.0),p["dy"].as_f64().unwrap_or(0.0)];

                        let offset=self.session.get(id).ok_or("No PDF")?.object_move_offset(page,delta).map_err(|e|e.to_string())?;

                        self.session.apply(id,pdfcraft_engine::Edit::MoveObjects{page,objects:targets.clone(),offset}).map_err(|e|e.to_string())?;

                        self.views[i].page_changed(page);

                        self.views[i].go_to_page(page);

                        ctx.request_repaint();

                        Ok(json!({"page":page,"moved":targets.len()}))

                    }

                    "deleteObjects" if editing() => {

                        let page=p["page"].as_u64().ok_or("Missing page")? as usize;

                        let targets=object_targets(&p["objects"])?;

                        self.session.apply(id,pdfcraft_engine::Edit::DeleteObjects{page,objects:targets.clone()}).map_err(|e|e.to_string())?;

                        self.views[i].page_changed(page);

                        self.views[i].go_to_page(page);

                        ctx.request_repaint();

                        Ok(json!({"page":page,"deleted":targets.len()}))

                    }

                    // New text on a page, in display space: `rect` is [left, top, right, bottom]
                    // with the top-left origin, as `inspect` reports paragraph rectangles.
                    "addText" if editing() => {

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let total=doc.info.pages.len();

                        let page=p["page"].as_u64().map(|n|n as usize).unwrap_or(total.saturating_sub(1));

                        let info=doc.info.pages.get(page).cloned();

                        let (w,h)=info.as_ref().map(|p|(f64::from(p.width),f64::from(p.height))).unwrap_or((595.0,842.0));

                        let mut text=fit_added_text(p["text"].as_str().unwrap_or(""),[w,h])?;

                        if let (Some(info),Some(rect))=(info.as_ref(),p["rect"].as_array().filter(|a|a.len()==4)) {

                            let nums: Option<Vec<f64>>=rect.iter().map(|v|v.as_f64()).collect();

                            if let Some(boxes)=nums.as_deref().and_then(|n|<[f64;4]>::try_from(n).ok()) {

                                if let Some(user)=user_rect(info,boxes) { text.rect=user; }

                            }

                        }

                        if let Some(size)=p["size"].as_f64().filter(|v|(4.0..=400.0).contains(v)) { text.size=size; }

                        if let Some([r,g,b])=p["color"].as_array().filter(|a|a.len()==3).and_then(|a|Some([a[0].as_f64()?,a[1].as_f64()?,a[2].as_f64()?].map(|v|v.clamp(0.0,1.0)))) { text.color=[r,g,b]; }

                        text.bold=p["bold"].as_bool().unwrap_or(false);

                        self.session.apply(id,pdfcraft_engine::Edit::AddText{page,text}).map_err(|e|e.to_string())?;

                        self.views[i].page_changed(page);

                        self.views[i].go_to_page(page);

                        ctx.request_repaint();

                        Ok(json!({"page":page}))

                    }

                    // A header and/or footer: `header`/`footer` are the centred slots; `<<1>>`,
                    // `<<n>>` and the other tokens expand per page.
                    "headerFooter" if editing() => {

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let total=doc.info.pages.len();

                        let pages: Vec<usize>=match p["pages"].as_array() {

                            Some(list) => list.iter().filter_map(|v|v.as_u64().map(|n|n as usize)).filter(|n|*n<total).collect(),

                            None => (0..total).collect(),

                        };

                        if pages.is_empty() { return Err("没有可写页眉页脚的页面".into()); }

                        let mut settings=pdfcraft_engine::HeaderFooter::default();

                        settings.text[1]=p["header"].as_str().unwrap_or("").trim().to_string();

                        settings.text[4]=p["footer"].as_str().unwrap_or("").trim().to_string();

                        if settings.text[1].is_empty()&&settings.text[4].is_empty() { return Err("页眉和页脚都是空的".into()); }

                        if let Some(size)=p["size"].as_f64().filter(|v|(4.0..=72.0).contains(v)) { settings.font_size=size; }

                        if let Some(n)=p["startNumber"].as_u64() { settings.start_number=n.clamp(1,u64::from(u32::MAX)) as u32; }

                        let replace=p["replace"].as_bool().unwrap_or(true);

                        self.session.apply(id,pdfcraft_engine::Edit::AddHeaderFooter{pages:pages.clone(),settings,replace}).map_err(|e|e.to_string())?;

                        for page in pages.iter().copied() { self.views[i].page_changed(page); }

                        ctx.request_repaint();

                        Ok(json!({"pages":pages.len()}))

                    }

                    // Page structure: `{op:"rotate",pages,degrees}`, `{op:"delete",pages}`,
                    // `{op:"move",pages,to}`, `{op:"insert",at,width,height}`,
                    // `{op:"duplicate",pages,at}`.
                    "pageOp" if editing() => {

                        let op=p["op"].as_str().unwrap_or("");

                        let pages: Vec<usize>=p["pages"].as_array().map(|list|list.iter().filter_map(|v|v.as_u64().map(|n|n as usize)).collect()).unwrap_or_default();

                        let edit=match op {

                            "rotate" => pdfcraft_engine::Edit::RotatePages{pages,degrees:p["degrees"].as_i64().unwrap_or(90)},

                            "delete" => {

                                if pages.is_empty() { return Err("没有要删除的页面".into()); }

                                pdfcraft_engine::Edit::DeletePages{pages}

                            }

                            "move" => pdfcraft_engine::Edit::MovePages{pages,to:p["to"].as_u64().ok_or("Missing destination")? as usize},

                            "insert" => {

                                let doc=self.session.get(id).ok_or("No PDF")?;

                                let at=(p["at"].as_u64().map(|n|n as usize).unwrap_or(doc.info.pages.len())).min(doc.info.pages.len());

                                let (w,h)=doc.info.pages.get(at.saturating_sub(1).min(doc.info.pages.len().saturating_sub(1))).map(|pg|(f64::from(pg.width),f64::from(pg.height))).unwrap_or((595.0,842.0));

                                pdfcraft_engine::Edit::InsertBlankPage{at,width:p["width"].as_f64().unwrap_or(w),height:p["height"].as_f64().unwrap_or(h)}

                            }

                            "duplicate" => pdfcraft_engine::Edit::DuplicatePages{pages,at:p["at"].as_u64().map(|n|n as usize)},

                            _ => return Err("未知的页面操作".into()),

                        };

                        self.session.apply(id,edit).map_err(|e|e.to_string())?;

                        if let Some(doc)=self.session.get(id) { self.views[i].document_changed(&doc.info); }

                        let shown=self.views[i].current.min(self.session.get(id).map(|d|d.info.pages.len()).unwrap_or(1).saturating_sub(1));

                        self.views[i].go_to_page(shown);

                        ctx.request_repaint();

                        Ok(json!({"page":shown,"pages":self.session.get(id).map(|d|d.info.pages.len()).unwrap_or(0)}))

                    }

                    "addBookmark" if editing() => {

                        let doc=self.session.get(id).ok_or("No PDF")?;

                        let title=p["title"].as_str().unwrap_or("").trim().to_string();

                        if title.is_empty() { return Err("书签标题是空的".into()); }

                        let page=p["page"].as_u64().map(|n|n as usize).unwrap_or(self.views[i].current);

                        if page>=doc.info.pages.len() { return Err(format!("第 {} 页不存在",page+1)); }

                        let index=doc.info.outline.len();

                        self.session.apply(id,pdfcraft_engine::Edit::AddBookmark{parent:Vec::new(),index,title,page,left:None,top:None}).map_err(|e|e.to_string())?;

                        ctx.request_repaint();

                        Ok(json!({"page":page,"index":index}))

                    }

                    "undo" | "redo" if editing() => { if action=="undo"{self.execute("edit.undo");}else{self.execute("edit.redo");} Ok(Value::Null) }

                    "printSnapshot" => {
                        use pdfcraft_engine::print::{Layout, Settings, SizeMode};
                        let doc = self.session.get(id).ok_or("No PDF")?;
                        let settings = Settings {
                            pages: (0..doc.info.pages.len()).collect(),
                            layout: Layout::Size(SizeMode::SourcePage),
                            ..Settings::default()
                        };
                        let bytes = self.session.print_pdf(id, &settings).map_err(|e| e.to_string())?;
                        Ok(blob(&bytes))
                    }
                    "save" => {
                        let original = p["savingOriginal"].as_bool() == Some(true);
                        if original && ORIGINAL_SAVE.with(|slot| slot.borrow().is_some()) {
                            return Err("A save is already in progress".into());
                        }
                        if original && crate::editing::restores_saved_redactions(&self.views[i]) {
                            return Ok(json!({"requiresCopy":true}));
                        }
                        if !self.flatten_fill_sign_for_save(id) {
                            return Err("Unable to flatten Fill & Sign marks for saving".into());
                        }
                        if original {
                            let token = crate::mobile_delivery::new_token();
                            let snapshot = self.session.prepare_disk_save(id).map_err(|e| e.to_string())?;
                            let mut result = blob(&snapshot.bytes);
                            ORIGINAL_SAVE.with(|slot| slot.replace(Some(OriginalSave {
                                token, request: p["saveRequest"].as_str().map(str::to_owned), document: id.0,
                                redactions: self.views[i].redactions_applied, lost_redaction: false, snapshot,
                            })));
                            result["saveReceipt"] = json!(token);
                            Ok(result)
                        } else {
                            Ok(blob(&self.session.save_bytes(id).map_err(|e| e.to_string())?))
                        }
                    },
                    "originalSaveResult" => {
                        check_document(id.0)?;
                        let token = p["receipt"].as_u64();
                        let key = p["saveRequest"].as_str();
                        let save = ORIGINAL_SAVE.with(|slot| {
                            if slot.borrow().as_ref().is_some_and(|s| s.document == id.0 &&
                                (Some(u64::from(s.token)) == token || (key.is_some() && key == s.request.as_deref()))) { slot.take() } else { None }
                        }).ok_or("Stale save receipt")?;
                        if p["written"].as_bool() == Some(true) {
                            self.views[i].redactions_downloaded = save.redactions;
                            self.views[i].saved_redactions_cut_off |= save.lost_redaction;
                            self.session.finish_disk_save(save.snapshot).map_err(|e| e.to_string())?;
                        }
                        Ok(json!({"dirty":self.has_unsaved_work(i)}))
                    },

                    _ => Err("Command not allowed in current mode".into()),

                }

            })();

            reply(&request, result);

        }

    }

}



fn pdf_tool(p: &Value) -> Result<Value, String> {

    use pdfcraft_engine::{Session, Edit, Protection, Watermark};

    use base64::Engine as _;

    use std::sync::Arc;

    let decode = |v: &Value| -> Result<Vec<u8>, String> {

        let raw=v["base64"].as_str().ok_or("Missing input bytes")?;

        if raw.len()>90*1024*1024 { return Err("Input exceeds 64 MB".into()); }

        base64::engine::general_purpose::STANDARD.decode(raw).map_err(|e|e.to_string())

    };

    let files=p["files"].as_array().ok_or("Missing files")?;

    if files.is_empty() || files.len()>100 {return Err("Choose 1 to 100 files".into());}

    let mut session=Session::new();

    let op=p["operation"].as_str().unwrap_or("");

    if matches!(op,"info"|"text"|"render") {return pdf_read_tool(p);}

    if op=="merge" || op=="images" {

        let mut sources=Vec::new(); let mut total=0usize;

        for f in files {

            let bytes=decode(f)?;total=total.saturating_add(bytes.len());

            if total>128*1024*1024{return Err("Combined input exceeds 128 MB".into());}

            sources.push((f["name"].as_str().unwrap_or("file").to_string(),bytes));

        }

        let bytes=if op=="images" {session.create_from_images(&sources)} else {session.combine(&sources.into_iter().map(|(n,b)|(n,Arc::new(b))).collect::<Vec<_>>())}.map_err(|e|e.to_string())?;

        return Ok(blob(&bytes));

    }

    let f=files.first().ok_or("Missing file")?;

    let pw=p["password"].as_str().filter(|v|!v.is_empty());

    let id=session.open(f["name"].as_str().unwrap_or("file.pdf"), None,Arc::new(decode(f)?),pw).map_err(|e|e.to_string())?;

    let doc=session.get(id).ok_or("Missing PDF")?;

    let count=doc.info.pages.len();

    let pages=(0..count).collect::<Vec<_>>();

    match op {

        "docx" => {

            let export=doc.export_office_checked(pdfcraft_engine::compare::OfficeFormat::Docx);

            if !export.truncated_pages.is_empty(){return Err("PDF complexity exceeds the Word export limit; some pages would lose content".into());}

            return Ok(blob(&export.bytes));

        }

        "info" => return Ok(json!({"pages":count,"sizes":doc.info.pages.iter().map(|p|json!([p.width,p.height])).collect::<Vec<_>>()})),

        "text" => {let text=pdfcraft_engine::export::Exporter::new(doc).text_of(&pages)?;return Ok(json!({"text":text}));}

        "render" => {

            let page=p["page"].as_u64().ok_or("Missing page")? as usize;

            if page>=count{return Err("Page outside document".into());}

            let info = &doc.info.pages[page];
            let dpi = page_render_dpi(p, f64::from(info.width), f64::from(info.height))?;
            let bytes=pdfcraft_engine::export::Exporter::new(doc).png(page,dpi)?;

            return Ok(blob(&bytes));

        }

        "encrypt" => {

            let password=pw.ok_or("Password required")?.to_string();

            session.apply(id,Edit::Protect(Protection{open_password:Some(password),..Default::default()})).map_err(|e|e.to_string())?;

        }

        "decrypt" => {

            if session.apply(id,Edit::RemoveProtection).is_err() {

                session.unlock(id,pw.ok_or("Password required")?).map_err(|e|e.to_string())?;

                session.apply(id,Edit::RemoveProtection).map_err(|e|e.to_string())?;

            }

        }

        "rotate" => {session.apply(id,Edit::RotatePages{pages,degrees:90}).map_err(|e|e.to_string())?;}

        "extract" => {

            let selected=p["pages"].as_array().ok_or("Missing pages")?.iter().map(|v|v.as_u64().map(|n|n as usize).filter(|n|*n<count).ok_or("Invalid page".to_string())).collect::<Result<Vec<_>,_>>()?;

            return Ok(blob(&session.extract(id,&selected).map_err(|e|e.to_string())?));

        }

        "watermark" => {

            let text=p["text"].as_str().filter(|v|!v.trim().is_empty()).ok_or("Watermark text required")?;

            let settings=Watermark{text:text.into(),..Default::default()};

            let image=if p["image"].is_object(){Some(pdfcraft_engine::MarkFile{name:"watermark.png".into(),bytes:Arc::new(decode(&p["image"])?),page:0})}else{None};

            if image.is_none() && settings.first_undrawable().is_some(){return Err("Watermark font cannot draw this text".into());}

            session.apply(id,Edit::AddWatermark{pages,settings,replace:false,file:image}).map_err(|e|e.to_string())?;

        }

        "sign" => {

            let marks=p["marks"].as_array().ok_or("Missing signature")?;

            if marks.is_empty() || marks.len()>100{return Err("Choose 1 to 100 signatures".into());}

            for mark in marks {

                let page=mark["page"].as_u64().ok_or("Missing page")? as usize;

                let info=session.get(id).and_then(|d|d.info.pages.get(page)).ok_or("Invalid signature page")?;

                let (w,h)=(info.width as f64,info.height as f64);

                let fraction=|k:&str|mark[k].as_f64().filter(|n|n.is_finite()&&*n>=0.0&&*n<=1.0).ok_or("Invalid signature bounds".to_string());

                let left=fraction("left")?;let bottom=fraction("bottom")?;let width=fraction("width")?;let height=fraction("height")?;

                if left+width>1.001 || bottom+height>1.001 || width<=0.0 || height<=0.0 {return Err("Invalid signature bounds".into());}

                // PdfCraft display coordinates retain a bottom-left origin, as PdfStamp.Mark does.

                let rect=[left*w,bottom*h,(left+width)*w,(bottom+height)*h];

                session.apply(id,Edit::AddImage{page,rect:Some(rect),name:"signature.png".into(),bytes:Arc::new(decode(mark)?)}).map_err(|e|e.to_string())?;

            }

        }

        _=>return Err("Unknown PDF tool".into()),

    }

    Ok(blob(&session.save_bytes(id).map_err(|e|e.to_string())?))

}



thread_local! {

    static READ_TOOL: RefCell<Option<(String,pdfcraft_engine::Session,pdfcraft_engine::DocId)>> = const { RefCell::new(None) };

}

fn page_render_dpi(params: &Value, width: f64, height: f64) -> Result<f64, String> {
    if !(width > 0.0 && height > 0.0 && width.is_finite() && height.is_finite()) {
        return Err("Invalid PDF page size".into());
    }
    let dpi = if let Some(value) = params.get("dpi") {
        value.as_f64().filter(|v| v.is_finite() && (18.0..=1200.0).contains(v)).ok_or("Invalid export DPI")?
    } else if let Some(value) = params.get("width") {
        let pixels = value.as_u64().filter(|v| *v > 0).ok_or("Invalid render width")?;
        (72.0 * pixels as f64 / width).clamp(18.0, 1200.0)
    } else { 144.0 };
    if (width * dpi / 72.0).ceil() * (height * dpi / 72.0).ceil() > 24_000_000.0 {
        return Err("This page is too large at the selected resolution. Choose a lower DPI.".into());
    }
    Ok(dpi)
}

fn pdf_read_tool(p: &Value) -> Result<Value,String> {

    use base64::Engine as _;

    READ_TOOL.with(|cache| {

        let mut cached=cache.borrow_mut();

        let f=p["files"].as_array().and_then(|a|a.first()).ok_or("Missing file")?;

        let key=f["key"].as_str().ok_or("Missing input identity")?;

        // A fresh route is minted per tool session; only render/info/text reuse this immutable input.

        if cached.as_ref().is_none_or(|(k,_,_)|k!=key) || f["base64"].is_string() {

            let raw=f["base64"].as_str().ok_or("Input must be supplied on the first request")?;

            if raw.len()>90*1024*1024{return Err("Input exceeds 64 MB".into());}

            let bytes=base64::engine::general_purpose::STANDARD.decode(raw).map_err(|e|e.to_string())?;

            let mut session=pdfcraft_engine::Session::new();

            let id=session.open(f["name"].as_str().unwrap_or("file.pdf"),None,std::sync::Arc::new(bytes),p["password"].as_str()).map_err(|e|e.to_string())?;

            *cached=Some((key.into(),session,id));

        }

        let (_,session,id)=cached.as_ref().ok_or("No input")?;

        let doc=session.get(*id).ok_or("No PDF")?;

        let count=doc.info.pages.len();

        match p["operation"].as_str().unwrap_or("") {

            "info"=>Ok(json!({"pages":count,"sizes":doc.info.pages.iter().map(|p|json!([p.width,p.height])).collect::<Vec<_>>()})),

            "text"=>Ok(json!({"text":pdfcraft_engine::export::Exporter::new(doc).text_of(&(0..count).collect::<Vec<_>>())?})),

            "render"=> {

                let page=p["page"].as_u64().ok_or("Missing page")? as usize;

                let info=doc.info.pages.get(page).ok_or("Page outside document")?;

                let dpi = page_render_dpi(p, f64::from(info.width), f64::from(info.height))?;

                Ok(blob(&pdfcraft_engine::export::Exporter::new(doc).png(page,dpi)?))

            }

            _=>Err("Unknown read tool".into()),

        }

    })

}

/// Text with its runs of whitespace collapsed, so an answer's `expect` matches the paragraph as
/// listed however the model retyped its spacing.
/// Keep editable block indices while matching only what the reading text layer exposes.
fn search_visible_blocks(doc: &pdfcraft_engine::Document, query: &str, limit: usize) -> Result<Value, String> {
    use pdfcraft_render::{PageRenderer, RenderRequest, RequestKind};

    let mut renderer = None;
    let mut hits = Vec::new();
    for (page, info) in doc.info.pages.iter().enumerate() {
        let mut layer = None;
        for (index, block) in doc.text_blocks(page).iter().enumerate() {
            if !flatten_text(&block.text).to_lowercase().contains(query) {
                continue;
            }
            // Interpret only a page with candidate blocks, and only once per page.
            if layer.is_none() {
                let renderer = renderer.get_or_insert_with(|| {
                    let source = doc.export_source();
                    PageRenderer::new(source.bytes, source.config)
                });
                let request = RenderRequest { page, kind: RequestKind::Text, ..Default::default() };
                let rendered = renderer.render(request);
                layer = Some(rendered.text.ok_or_else(|| rendered.error.unwrap_or_else(|| format!("Cannot read text on page {}", page + 1)))?);
            }
            let Some(text) = &layer else { continue };
            let rect = view_rect(info, block.rect).map(|n| n as f32);
            let flat = flatten_text(&text.column_text(&text.glyphs_in(rect)));
            let Some(at) = flat.to_lowercase().find(query) else { continue };
            if hits.len() == limit {
                return Ok(json!({"hits":hits,"truncated":true}));
            }
            let start = flat.floor_char_boundary(at.saturating_sub(60).min(flat.len()));
            let end = flat.ceil_char_boundary((at + query.len() + 100).min(flat.len()));
            hits.push(json!({"page":page,"block":index,"snippet":flat[start..end].trim()}));
        }
    }
    Ok(json!({"hits":hits,"truncated":false}))
}

fn flatten_text(text: &str) -> String {
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Objects as `inspect` lists them: `[{kind:"text"|"image"|"added", index}]`.
fn object_targets(value: &Value) -> Result<Vec<pdfcraft_engine::ObjectTarget>, String> {
    let list = value.as_array().ok_or("Missing objects")?;
    if list.is_empty() || list.len() > pdfcraft_engine::MAX_MOVE_OBJECTS {
        return Err("请选择 1 到 1000 个对象".into());
    }
    list.iter()
        .map(|item| {
            let kind = match item["kind"].as_str() {
                Some("added") => pdfcraft_engine::ObjectKind::Added,
                Some("text") => pdfcraft_engine::ObjectKind::Text,
                Some("image") => pdfcraft_engine::ObjectKind::Image,
                _ => return Err("对象类型无效".into()),
            };
            let index = item["index"].as_u64().ok_or("对象的编号缺失")? as usize;
            Ok(pdfcraft_engine::ObjectTarget { kind, index })
        })
        .collect()
}

/// A paragraph's formatting to change, from the `style` object an AI edit sends. Every field is
/// optional: absent formatting keeps what the paragraph had.
fn block_style(value: &Value) -> pdfcraft_engine::BlockStyle {
    let triple = |value: &Value| -> Option<[f64; 3]> {
        let list = value.as_array().filter(|a| a.len() == 3)?;
        Some([list[0].as_f64()?, list[1].as_f64()?, list[2].as_f64()?].map(|v| v.clamp(0.0, 1.0)))
    };
    let pair = |value: &Value| -> Option<[f64; 2]> {
        let list = value.as_array().filter(|a| a.len() == 2)?;
        Some([list[0].as_f64()?, list[1].as_f64()?])
    };
    pdfcraft_engine::BlockStyle {
        size: value["size"].as_f64().filter(|v| (4.0..=400.0).contains(v)),
        color: triple(&value["color"]),
        align: match value["align"].as_str() {
            Some("left") => Some(pdfcraft_engine::TextAlign::Left),
            Some("center") => Some(pdfcraft_engine::TextAlign::Center),
            Some("right") => Some(pdfcraft_engine::TextAlign::Right),
            Some("justify") => Some(pdfcraft_engine::TextAlign::Justify),
            _ => None,
        },
        underline: value["underline"].as_bool(),
        bold: value["bold"].as_bool(),
        line_spacing: value["lineSpacing"].as_f64().filter(|v| (0.5..=4.0).contains(v)),
        offset: pair(&value["offset"]),
        width: value["width"].as_f64().filter(|v| *v >= 8.0),
        ..Default::default()
    }
}

/// The AI answer as a text box for a page of `page` points (display space): characters no font can
/// draw are dropped, and the font shrinks — down to 6 pt, then the text is cut — until the whole
/// answer fits between the margins. The box starts at the top-left margin and wraps to the right
/// one, so the answer lands at the top of the page instead of running off its bottom. Black ink is
/// the page's own text colour: the reader's colour mapping turns it into the theme's text colour.
/// A box in PDF user space (y up) as the AI sees it: display space, top-left origin, y down,
/// after `/Rotate`. Paragraph, image and object rectangles all go through this so the model's
/// coordinates line up with what it reads on screen.
fn view_rect(info:&pdfcraft_render::PageInfo,rect:[f64;4])->[f64;4] {
    let (mut x0,mut y0,mut x1,mut y1)=(f64::INFINITY,f64::INFINITY,f64::NEG_INFINITY,f64::NEG_INFINITY);
    for (x,y) in [(rect[0],rect[1]),(rect[2],rect[1]),(rect[0],rect[3]),(rect[2],rect[3])] {
        let [vx,vy]=info.user_to_view(x as f32,y as f32);
        x0=x0.min(f64::from(vx)); y0=y0.min(f64::from(vy));
        x1=x1.max(f64::from(vx)); y1=y1.max(f64::from(vy));
    }
    [x0,y0,x1,y1]
}

/// A display-space box the model placed (`addText`) → PDF user space, the inverse of [`view_rect`].
fn user_rect(info:&pdfcraft_render::PageInfo,rect:[f64;4])->Option<[f64;4]> {
    let (mut x0,mut y0,mut x1,mut y1)=(f64::INFINITY,f64::INFINITY,f64::NEG_INFINITY,f64::NEG_INFINITY);
    for (x,y) in [(rect[0],rect[1]),(rect[2],rect[1]),(rect[0],rect[3]),(rect[2],rect[3])] {
        if !x.is_finite()||!y.is_finite() { return None; }
        let [ux,uy]=info.view_to_user(x as f32,y as f32);
        x0=x0.min(f64::from(ux)); y0=y0.min(f64::from(uy));
        x1=x1.max(f64::from(ux)); y1=y1.max(f64::from(uy));
    }
    (x1-x0>=2.0&&y1-y0>=2.0).then_some([x0,y0,x1,y1])
}

fn fit_added_text(raw: &str, page: [f64; 2]) -> Result<pdfcraft_engine::AddedText, String> {
    let drawable: String = raw
        .replace('\r', "")
        .replace('\t', "  ")
        .chars()
        .filter(|c| {
            let probe = pdfcraft_engine::AddedText { text: c.to_string(), ..Default::default() };
            pdfcraft_engine::first_undrawable(&probe).is_none()
        })
        .collect();
    let mut text = drawable.split('\n').map(str::trim_end).collect::<Vec<_>>().join("\n").trim().to_string();
    if text.is_empty() {
        return Err("AI 回答里没有可以写入 PDF 的字符（可能全是表情或特殊符号）".into());
    }
    let margin = (page[0].min(page[1]) * 0.06).clamp(12.0, 36.0);
    let width = (page[0] - 2.0 * margin).max(24.0);
    let top = (page[1] - margin).max(24.0);
    let box_of = |s: &str, size: f64| pdfcraft_engine::AddedText {
        rect: [margin, 0.0, margin + width, top],
        text: s.to_string(),
        size,
        ..Default::default()
    };
    let fits = |s: &str, size: f64| pdfcraft_engine::added_text_rect(&box_of(s, size))[1] >= margin;
    let mut size = 12.0;
    while size > 6.0 && !fits(&text, size) {
        size -= 0.5;
    }
    if !fits(&text, size) {
        let chars: Vec<char> = text.chars().collect();
        let (mut lo, mut hi) = (0usize, chars.len());
        while lo < hi {
            let mid = (lo + hi + 1) / 2;
            if fits(&chars[..mid].iter().collect::<String>(), size) { lo = mid } else { hi = mid - 1 }
        }
        loop {
            let cut = chars[..lo].iter().collect::<String>().trim_end().to_string() + "…";
            if fits(&cut, size) || lo == 0 {
                text = cut;
                break;
            }
            lo -= 1;
        }
    }
    Ok(box_of(&text, size))
}




/// A system clipboard has source order but no PDF layout. Fit the ordered items
/// around the tap, preserving each image's aspect ratio, before modifying the PDF.
fn clipboard_edits(info: &pdfcraft_render::PageInfo, page: usize, at: [f64; 2], items: &[Value], images: &[js_sys::ArrayBuffer])
    -> Result<Vec<pdfcraft_engine::Edit>, String> {
    use pdfcraft_engine::Edit;
    if items.is_empty() || items.len() > 1000 { return Err("Unsupported clipboard item count".into()); }
    let (pw, ph) = (f64::from(info.width), f64::from(info.height));
    let cols = (items.len() as f64).sqrt().ceil() as usize;
    let rows = items.len().div_ceil(cols);
    let cell_w = pw * 0.8 / cols as f64;
    let cell_h = ph * 0.8 / rows as f64;
    let tap = info.user_to_view(at[0] as f32, at[1] as f32);
    let left = (f64::from(tap[0]) - pw * 0.4).clamp(0.0, pw * 0.2);
    let top = (f64::from(tap[1]) - ph * 0.4).clamp(0.0, ph * 0.2);
    let mut edits = Vec::with_capacity(items.len());
    for (i, item) in items.iter().enumerate() {
        let x = left + (i % cols) as f64 * cell_w + cell_w / 2.0;
        let y = top + (i / cols) as f64 * cell_h + cell_h / 2.0;
        let rect = |w: f64, h: f64| [x-w/2.0, ph-y-h/2.0, x+w/2.0, ph-y+h/2.0];
        if let Some(index) = item["image"].as_u64() {
            let buffer = images.get(index as usize).ok_or("Missing clipboard image")?;
            if !(1..=16*1024*1024).contains(&buffer.byte_length()) {return Err("Invalid image size".into());}
            let bytes = js_sys::Uint8Array::new(buffer).to_vec();
            let (w,h) = pdfcraft_engine::image_dimensions(&bytes).ok_or("Invalid clipboard image")?;
            let scale = (0.94*cell_w/f64::from(w)).min(0.94*cell_h/f64::from(h)).min(1.0);
            edits.push(Edit::AddImage {page, rect:Some(rect(f64::from(w)*scale,f64::from(h)*scale)),
                name: if bytes.starts_with(&[255,216]) {"clipboard.jpg"} else {"clipboard.png"}.into(), bytes:std::sync::Arc::new(bytes)});
        } else {
            let text = item["text"].as_str().ok_or("Missing clipboard text")?;
            if pdfcraft_engine::is_xfdf_comments(text) {
                let bounds = pdfcraft_engine::comments_bounds(text).ok_or("Invalid annotation data")?;
                let xy = info.view_to_user(x as f32,y as f32).map(f64::from);
                edits.push(Edit::PasteComments { page, xfdf:text.into(), offset:Some([xy[0]-(bounds[0]+bounds[2])/2.0,xy[1]-(bounds[1]+bounds[3])/2.0]) });
            } else {
                edits.push(Edit::AddText {page, text:pdfcraft_engine::AddedText {rect:rect(cell_w*0.94,cell_h*0.94),text:text.into(),..Default::default()}});
            }
        }
    }
    Ok(edits)
}
