thread_local! {
    static LAST_READER_PAGE: Cell<Option<(usize, u16)>> = const { Cell::new(None) };
}

impl crate::PdfCraftApp {
    pub(crate) fn android_commands(&mut self, ctx: &egui::Context) {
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
        for request in drain(ctx) {
            let action = request["action"].as_str().unwrap_or("");
            let p = &request["params"];
            let result = (|| -> Result<Value, String> {
                if action=="tool" { return pdf_tool(p); }
                let i=self.active.ok_or("No PDF")?;
                let id=self.views[i].id;
                match action {
                    "viewState" => Ok(json!({"dirty":self.has_unsaved_work(i)})),
                    "mode" => {
                        let edit=p["editing"].as_bool().unwrap_or(false); set_editing(edit);
                        self.enter_mode(if edit {crate::Mode::Edit}else{crate::Mode::Read});
                        self.quick_tool=if edit {crate::QuickTool::Select}else{crate::QuickTool::Hand};
                        Ok(json!({"editing":edit}))
                    }
                    "readingColors" => {
                        let mode = p["mode"].as_str().ok_or("Missing reading color mode")?;
                        let colors = pdfcraft_engine::ReadingColors::parse(
                            mode,
                            p["text"].as_str(),
                            p["background"].as_str(),
                            p["only_black"].as_bool(),
                            p["line_art"].as_bool(),
                        ).map_err(|e| e.to_string())?;
                        self.session.set_reading_colors(id, colors);
                        let page = self.views[i].current;
                        self.views[i].invalidate_content();
                        self.views[i].page_changed(page);
                        ctx.request_repaint();
                        Ok(json!({
                            "mode": colors.mode_name(),
                            "text": colors.text_hex(),
                            "background": colors.background_hex(),
                        }))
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
                    "zoomIn" | "zoomOut" => { self.views[i].zoom_step(action=="zoomIn"); Ok(Value::Null) }
                    "fit" => { self.views[i].set_fit(crate::canvas::Fit::Width); Ok(Value::Null) }
                    "copy" => {
                        if !self.may_copy(id) {return Err("This PDF does not permit copying".into());}
                        Ok(json!({"text":self.views[i].selected_text().filter(|s|!s.is_empty()).ok_or("请先选择文字")?}))
                    }
                    "text" if editing() => {
                        let text=pdfcraft_engine::AddedText {rect:[36.0,36.0,450.0,100.0], text:p["text"].as_str().unwrap_or("").into(), ..Default::default()};
                        self.session.apply(id,pdfcraft_engine::Edit::AddText{page:self.views[i].current,text}).map_err(|e|e.to_string())?;
                        let page=self.views[i].current;
                        self.views[i].invalidate_content();
                        self.views[i].page_changed(page);
                        ctx.request_repaint();
                        Ok(Value::Null)
                    }
                    "undo" | "redo" if editing() => { if action=="undo"{self.execute("edit.undo");}else{self.execute("edit.redo");} Ok(Value::Null) }
                    "save" => {
                        let bytes = self.session.save_bytes(id).map_err(|e| e.to_string())?;
                        if p["savingOriginal"].as_bool() == Some(true) {
                            self.session.mark_saved(id, bytes.clone(), None).map_err(|e| e.to_string())?;
                        }
                        Ok(blob(&bytes))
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
            let bytes=pdfcraft_engine::export::Exporter::new(doc).png(page,144.0)?;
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
                let dpi=p["width"].as_f64().filter(|n|n.is_finite()).map(|width|(width.clamp(320.0,2400.0)/f64::from(info.width).max(1.0)*72.0).clamp(36.0,288.0)).unwrap_or(144.0);
                Ok(blob(&pdfcraft_engine::export::Exporter::new(doc).png(page,dpi)?))
            }
            _=>Err("Unknown read tool".into()),
        }
    })
}

