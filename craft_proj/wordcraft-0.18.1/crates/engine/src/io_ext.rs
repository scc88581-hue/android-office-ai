//! Format crates registered with the I/O dispatcher.

use wordcraft_doc::Document;

#[cfg(test)]
mod output_directory_tests {
    use super::*;
    use wordcraft_doc::{InlineObject, Path, StoryRef};

    #[test]
    fn a_locked_imported_directory_protects_nested_cached_fields() {
        let mut doc = Document::from_text("\n\nOld cached heading\n\nReal heading");
        for (index, locked) in [(0, true), (2, false)] {
            doc.para_mut(StoryRef::Body, &Path::top(index))
                .unwrap()
                .insert_object(0, InlineObject::FieldStart { instr: r#"TOC \o "1-3""#.into(), locked, dirty: false }, &Default::default())
                .unwrap();
            doc.para_mut(StoryRef::Body, &Path::top(index + 1)).unwrap().insert_object(0, InlineObject::FieldEnd, &Default::default()).unwrap();
        }
        let p = doc.para_mut(StoryRef::Body, &Path::top(0)).unwrap();
        p.insert_object(
            p.len(),
            InlineObject::Field {
                instr: "REF MissingBookmark".into(),
                result: "Frozen heading".into(),
                locked: false,
                dirty: false,
                code: false,
                form: String::new(),
            },
            &Default::default(),
        )
        .unwrap();
        doc.para_mut(StoryRef::Body, &Path::top(4)).unwrap().props.style = Some("Heading1".into());
        let out = pdf_output_document(&doc).unwrap().unwrap();
        let rendered = out.plain_text(StoryRef::Body);
        assert!(rendered.contains("Frozen heading") && !rendered.contains("Old cached heading"), "{rendered}");
        assert_eq!(rendered.matches("Real heading").count(), 2);
    }

    #[test]
    fn refresh_each_unlocked_directory_and_preserve_locked_caches() {
        let mut doc = Document::from_text("\n\n\n\n\nHeading\nFigure 1: Illustration");
        let fields = [
            (r#"TOC \o "1-3""#, true, "Frozen contents"),
            (r#"TOC \c "Figure""#, true, "Frozen illustration list"),
            (r#"TOC \o "1-3""#, false, "Old first contents"),
            (r#"TOC \c "Figure""#, false, "Old illustration list"),
            (r#"TOC \o "1-3""#, false, "Old second contents"),
        ];
        for (i, (instr, locked, result)) in fields.iter().enumerate() {
            doc.para_mut(StoryRef::Body, &Path::top(i))
                .unwrap()
                .insert_object(
                    0,
                    InlineObject::Field {
                        instr: (*instr).into(),
                        result: (*result).into(),
                        locked: *locked,
                        dirty: false,
                        code: false,
                        form: String::new(),
                    },
                    &Default::default(),
                )
                .unwrap();
        }
        doc.para_mut(StoryRef::Body, &Path::top(5)).unwrap().props.style = Some("Heading1".into());
        doc.para_mut(StoryRef::Body, &Path::top(6)).unwrap().props.style = Some("Caption".into());
        let original = doc.plain_text(StoryRef::Body);
        let out = pdf_output_document(&doc).unwrap().unwrap();
        let rendered = out.plain_text(StoryRef::Body);
        assert!(rendered.contains("Frozen contents") && rendered.contains("Frozen illustration list"));
        assert!(!rendered.contains("Old "), "{rendered}");
        assert_eq!(rendered.matches("Heading").count(), 3);
        assert_eq!(rendered.matches("Figure 1: Illustration").count(), 2);
        let exported = save("pdf", &doc, &Default::default()).unwrap().unwrap();
        assert!(exported.starts_with(b"%PDF-"));
        let session = crate::Session::new(doc.clone());
        let (printed, _) = session.print_job_pdf(&serde_json::json!({})).unwrap();
        assert!(printed.starts_with(b"%PDF-"));
        assert_eq!(session.doc.plain_text(StoryRef::Body), original);
        assert_eq!(doc.plain_text(StoryRef::Body), original);
    }
}

/// Open a format other than plain text / JSON; files that give no page size (Markdown, HTML)
/// start on `page`.
pub fn open(ext: &str, bytes: &[u8], page: &wordcraft_doc::SectionProps) -> Option<Result<Document, String>> {
    match ext {
        "docx" | "docm" | "dotx" | "dotm" => Some(crate::io::read_docx(bytes, None).map_err(|e| e.to_string())),
        "doc" | "dot" => Some(wordcraft_docbin::read(bytes).map_err(|e| e.to_string())),
        // Word XML Document (Flat OPC) or Word 2003 XML, told apart by the root element.
        "xml" => Some(wordcraft_docx::read_xml(bytes).map_err(|e| e.to_string())),
        // HTML, Markdown, RTF…: pictures fit the text width (see `io::fit_pictures`). An
        // OpenDocument file says how big they are, and one wider than the text is meant to be;
        // changing it would take its paragraph off being written as read. Its reader fits those
        // that state no size.
        other => wordcraft_formats::import_on(other, bytes, page).map(|r| {
            r.map(|mut doc| {
                if !matches!(other, "odt" | "ott" | "fodt") {
                    crate::io::fit_pictures(&mut doc);
                }
                draw_charts(&mut doc);
                doc
            })
        }),
    }
}

/// Draw the charts a reader left undrawn (ODT charts come as their chart model alone): in the
/// document's theme colours, at their size.
fn draw_charts(doc: &mut Document) {
    use wordcraft_doc::para::InlineObject;
    /// Groups nest at most this deep here (the readers flatten deeper ones).
    const DEPTH: usize = 16;
    fn undrawn(o: &InlineObject, depth: usize) -> bool {
        match o {
            InlineObject::Graphic { graphic, .. } => graphic.chart.is_some() && graphic.items.is_empty(),
            InlineObject::Group { children, .. } if depth < DEPTH => children.iter().any(|c| undrawn(&c.obj, depth + 1)),
            _ => false,
        }
    }
    fn draw(o: &mut InlineObject, theme: &[wordcraft_doc::Rgb], depth: usize) {
        match o {
            InlineObject::Group { children, .. } if depth < DEPTH => children.iter_mut().for_each(|c| draw(&mut c.obj, theme, depth + 1)),
            o if undrawn(o, depth) => crate::cmd::chart::redraw(o, theme),
            _ => {}
        }
    }
    let theme = doc.settings.theme_colors.clone();
    // (Drawing them doesn't change the document: markup kept as read for them still is.)
    doc.fill_objects(&|o| undrawn(o, 0), &mut |o| draw(o, &theme, 0));
}

/// Save to a format other than plain text / JSON.
pub fn save(ext: &str, doc: &Document, opts: &crate::io::ExportOptions) -> Option<Result<Vec<u8>, String>> {
    // .docx/.docm/.dotx/.dotm: the extension picks the package flavour Word expects.
    if let Some(flavor) = wordcraft_docx::Flavor::from_ext(ext) {
        return Some(wordcraft_docx::write_as(doc, flavor).map_err(|e| e.to_string()));
    }
    match ext {
        "xml" if opts.word2003 => Some(wordcraft_docx::write_wordml2003(doc).map_err(|e| e.to_string())),
        "xml" => Some(wordcraft_docx::write_flat(doc).map_err(|e| e.to_string())),
        "png" => Some(render_png(doc, 0, 2.0, opts)),
        "pdf" => {
            Some(pdf_output_document(doc).map_err(|err| err.to_string()).and_then(|out| crate::strict::export_pdf(out.as_ref().unwrap_or(doc), opts)))
        }
        other => wordcraft_formats::export_with(other, doc, &wordcraft_formats::ExportOptions { comments: opts.markup && opts.comments }),
    }
}

/// Prepare the same disposable document for PDF export and printing. A locked
/// directory keeps its stored entries, independently of other directories.
pub(crate) fn pdf_output_document(doc: &Document) -> Result<Option<Document>, crate::CmdError> {
    use wordcraft_doc::InlineObject;
    let out = crate::cmd::references::output_fields(doc);
    let mut headings = 0;
    let mut figures = 0;
    for object in doc.body.iter().filter_map(|b| b.as_para()).flat_map(|p| &p.objects) {
        if let InlineObject::Field { instr, locked: false, .. } | InlineObject::FieldStart { instr, locked: false, .. } = object {
            let field = crate::cmd::references::FieldCode::parse(instr);
            if field.name == "TOC" {
                if field.is_table_of_figures() { figures += 1 } else { headings += 1 }
            }
        }
    }
    if headings + figures == 0 {
        return Ok(out);
    }
    let mut copy = crate::Session::new(out.unwrap_or_else(|| doc.clone()));
    // Once all lists occupy their new lengths, update page references using that pagination.
    let passes = if headings + figures > 1 || figures > 0 { 2 } else { 1 };
    for _ in 0..passes {
        if figures > 0 {
            crate::cmd::citations::update_figures(&mut copy)?;
        }
        if headings > 0 {
            crate::cmd::references::update_output_tocs(&mut copy)?;
        }
    }
    Ok(Some(copy.doc))
}

/// Render page `page` as PNG at `scale` px/pt. With Print Markup's comments the page has its
/// markup area with the comments in balloons (page images always show tracked changes).
pub fn render_png(doc: &Document, page: usize, scale: f32, opts: &crate::io::ExportOptions) -> Result<Vec<u8>, String> {
    let out = crate::cmd::references::output_fields(doc);
    let doc = out.as_ref().unwrap_or(doc);
    let lo = wordcraft_layout::LayoutOptions { comment_balloons: opts.markup && opts.comments, numeral: opts.numeral, ..Default::default() };
    let l = wordcraft_layout::layout(doc, &mut wordcraft_layout::LayoutCache::new(), &lo);
    let p = l.pages.get(page).ok_or_else(|| format!("no page {}", page + 1))?;
    if opts.strict {
        let report = crate::strict::strict_report(doc, &l, &crate::strict::png_display(), Some(page..=page), wordcraft_layout::StrictOutput::Png);
        if !report.passed() {
            return Err(report.refusal());
        }
    }
    let img = wordcraft_render::render_page(doc, p, scale, &Default::default());
    Ok(img.to_png())
}
