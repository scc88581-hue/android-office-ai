impl crate::WordApp {
    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                match action {
                    "viewState" => Ok(json!({
                        "x": self.canvas.scroll_offset.x, "y": self.canvas.scroll_offset.y,
                        "width": ctx.content_rect().width(), "height": ctx.content_rect().height(),
                        "anchor": self.canvas.read_first_visible, "page": self.canvas.viewed_page,
                        "focus": self.session.sel.focus,
                        "dirty": self.session.dirty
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
                    "mode" => {
                        let edit = p["editing"].as_bool().unwrap_or(false);
                        self.session.reader_mode = !edit;
                        set_editing(edit);
                        self.canvas.reader_select = false;
                        self.session.sel = wordcraft_engine::Selection::caret(self.session.sel.focus.clone());
                        Ok(json!({"editing":edit}))
                    }
                    "select" => { self.canvas.reader_select = p["enabled"].as_bool().unwrap_or(false);
                        if !self.canvas.reader_select { self.session.sel = wordcraft_engine::Selection::caret(self.session.sel.focus.clone()); }
                        Ok(Value::Null) }
                    "zoomIn" => self.run("view.zoomIn", json!({})),
                    "zoomOut" => self.run("view.zoomOut", json!({})),
                    "fit" => self.run("view.pageWidth", json!({})),
                    "previous" => self.run("caret.pageUp", json!({})),
                    "next" => self.run("caret.pageDown", json!({})),
                    "copy" => { self.run("edit.copy", json!({}))?; Ok(json!({"text":self.session.clipboard_text})) }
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
                        let bytes = wordcraft_engine::io::save_bytes(name, &self.session.doc)?;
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
