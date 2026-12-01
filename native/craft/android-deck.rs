impl crate::SlideApp {
    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                match action {
                    "viewState" => {let d=self.session.active().ok_or("No presentation")?; Ok(json!({"slide":d.selection.slide,"dirty":d.is_dirty()}))},
                    "restoreView" => {
                        self.session.execute("slide.go",&json!({"index":p["slide"]})).map_err(|e|e.to_string())?; self.textures.invalidate(); Ok(Value::Null)
                    },
                    "mode" => { let edit=p["editing"].as_bool().unwrap_or(false); set_editing(edit); Ok(json!({"editing":edit})) }
                    "previous" | "next" => {
                        let r=self.session.execute(if action=="next"{"slide.next"}else{"slide.previous"}, &json!({})).map_err(|e|e.to_string());
                        self.textures.invalidate(); r
                    }
                    "zoomIn" | "zoomOut" => { self.ui.zoom=Some((self.ui.zoom.unwrap_or(1.0)+if action=="zoomIn"{0.25}else{-0.25}).clamp(0.25,4.0)); Ok(Value::Null) }
                    "fit" => { self.ui.zoom=None; Ok(Value::Null) }
                    "text" if editing() => {
                        let r=self.session.execute("insert.textBox", &json!({"text":p["text"]})).map_err(|e|e.to_string()); self.textures.invalidate(); r
                    }
                    "undo" | "redo" if editing() => { let r=self.session.execute(if action=="undo"{"edit.undo"}else{"edit.redo"}, &json!({})).map_err(|e|e.to_string()); self.textures.invalidate(); r }
                    "edit" if editing() => {
                        let id = p["command"].as_str().unwrap_or("");
                        if !matches!(id, "format.bold" | "format.italic" | "format.underline" | "format.grow" | "format.shrink" | "format.alignLeft" | "format.alignCenter" | "format.alignRight" | "slide.new" | "slide.duplicate" | "slide.delete" | "shape.insert" | "edit.delete" | "edit.selectAll") {
                            return Err("Editing command not allowed".into());
                        }
                        let r = self.session.execute(id, &p["args"]).map_err(|e| e.to_string());
                        self.textures.invalidate();
                        r
                    }
                    "save" | "exportPdf" => {
                        let doc=&self.session.active().ok_or("No presentation")?.doc;
                        let bytes=deckcraft_engine::cmd::file::save_bytes(doc, if action=="save"{"pptx"}else{"pdf"}).map_err(|e|e.to_string())?;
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
