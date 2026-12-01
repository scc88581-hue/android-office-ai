impl crate::SheetApp {
    /// Switches the pointer policy (`read`/`select`/`edit`) and tells the host so its segmented
    /// control follows. Every in-flight gesture is dropped: a menu or drag started in one mode
    /// must not continue in the next.
    pub(crate) fn apply_host_mode(&mut self, mode: &str, ctx: &egui::Context) -> Result<Value, String> {
        use crate::mobile::Interaction;
        let next = match mode {
            "read" => Interaction::Read,
            "select" if editing() => Interaction::Select,
            "edit" if editing() => Interaction::Edit,
            _ => return Err("Interaction mode unavailable".into()),
        };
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

    /// The phone's back button: close whatever the app opened, innermost first. Returns whether
    /// there was anything to close, so the host knows to leave the document instead.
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
        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                if matches!(action, "save" | "exportPdf") { check_document(self.session.active().ok_or("No workbook")?.uid)?; }
                match action {
                    // The host owns the app locale; the engine defaults to En and never reads
                    // navigator.language on wasm. Forward the app language into the built-in
                    // catalog (zh.rs ships 488 Simplified Chinese labels). `set_language` also
                    // rebuilds the egui font set so CJK labels render with the shared LXGW face.
                    "language" => {
                        let code = p["language"].as_str().or_else(|| p["code"].as_str()).unwrap_or("");
                        let value = self.run("app.language.set", json!({"language":code}))?;
                        crate::i18n::set_current(ctx, self.ui.language);
                        crate::SheetApp::setup_context_for_language(ctx, self.ui.dark, self.ui.language);
                        ctx.request_repaint();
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
