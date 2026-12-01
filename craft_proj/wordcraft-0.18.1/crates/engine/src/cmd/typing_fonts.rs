//! Select the font slot of newly entered text. Split only at script/coverage boundaries so
//! Arabic joining, Indic shaping and combining marks stay together.
use crate::Session;
use js_sys::wasm_bindgen::JsCast;
use unicode_script::{Script, UnicodeScript};
use wordcraft_doc::{CharProps, Pos};
use wordcraft_fonts::FontDb;

fn host(method: &str, value: &str) -> Option<String> {
    let global = js_sys::global();
    let function = js_sys::Reflect::get(&global, &method.into()).ok()?.dyn_into::<js_sys::Function>().ok()?;
    function.call1(&global, &value.into()).ok()?.as_string().filter(|s| !s.is_empty())
}

pub(super) fn insert(s: &mut Session, at: &Pos, text: &str, direct: &CharProps) -> wordcraft_doc::Result<Pos> {
    if direct.missing_typed_glyph.is_some() {
        let mut clean = direct.clone();
        clean.missing_typed_glyph = None;
        return insert(s, at, text, &clean);
    }
    if text.is_ascii() || s.doc.settings.protect_formatting || direct.sym_font.is_some() {
        return s.doc.insert_text(at, text, direct);
    }
    let table = at.path.cell().and_then(|(path, row, cell)| wordcraft_layout::cell_char_style(&s.doc, s.doc.table(at.story, &path)?, row, cell));
    let style = s.doc.para_at(at).and_then(|p| p.props.style.as_deref());
    let effective = s.doc.styles.cascaded_char_in(style, table.as_ref(), direct);
    let mut end = at.clone();
    let mut start = 0;
    let mut previous = Script::Common;
    for (i, c) in text.char_indices() {
        let script = c.script();
        if matches!(script, Script::Common | Script::Inherited) {
            continue;
        }
        if previous != Script::Common && previous != script {
            end = insert_run(s, &end, &text[start..i], previous, direct, &effective)?;
            start = i;
        }
        previous = script;
    }
    insert_run(s, &end, &text[start..], previous, direct, &effective)
}

fn insert_run(s: &mut Session, at: &Pos, text: &str, script: Script, direct: &CharProps, effective: &CharProps) -> wordcraft_doc::Result<Pos> {
    let ea = matches!(script, Script::Han | Script::Hiragana | Script::Katakana | Script::Bopomofo | Script::Hangul)
        || text.chars().any(wordcraft_fonts::east_asian_slot);
    let cs = text.chars().any(wordcraft_doc::bidi::is_complex_script) || matches!(script, Script::Khmer | Script::Myanmar);
    if !ea && !cs && text.is_ascii() {
        return s.doc.insert_text(at, text, direct);
    }

    let db = FontDb::global();
    let requested = if ea {
        &effective.font_ea
    } else if cs {
        &effective.font_cs
    } else {
        &effective.font
    };
    let mut needed: Vec<char> = text
        .chars()
        .filter(|c| {
            !c.is_whitespace() && !c.is_control() && !matches!(*c, '\u{200c}' | '\u{200d}' | '\u{fe00}'..='\u{fe0f}' | '\u{e0100}'..='\u{e01ef}')
        })
        .collect();
    needed.sort_unstable();
    needed.dedup();
    if needed.is_empty() {
        return s.doc.insert_text(at, text, direct);
    }
    let catalog_faces = wordcraft_fonts::web_fonts::fonts();
    let actual = requested.as_ref().or(effective.font.as_ref()).filter(|name| db.has_family(name)).filter(|name| {
        // A face loaded by a different document must not escape into this one by name.
        let face = db.face(name, "Regular");
        needed.iter().all(|&c| face.covers(c))
            && (wordcraft_fonts::editable_regular_bytes(name).is_some() || wordcraft_docx::has_embedded_regular(&s.doc, name))
    });
    let primary = db.face(effective.font.as_deref().unwrap_or(wordcraft_doc::styles::BODY_FONT), "Regular");
    let chars: String = needed.iter().collect();
    let keep_unmapped = |s: &mut Session| {
        let mut props = direct.clone();
        props.missing_typed_glyph = needed.iter().copied().find(|c| !c.is_ascii()).or_else(|| needed.first().copied());
        s.doc.passthrough.entry(format!("{}?", wordcraft_docx::TYPED_FONT_PREFIX)).or_default();
        s.doc.insert_text(at, text, &props)
    };
    let (family, portable) = if let Some(name) = actual {
        (name.clone(), wordcraft_fonts::editable_regular_bytes(name).is_some())
    } else if !ea && !cs && needed.iter().all(|&c| primary.covers(c)) && wordcraft_fonts::editable_regular_bytes(&primary.family).is_some() {
        (primary.family.clone(), true)
    } else if let Some(family) = host("craftFontFamilyFor", &chars) {
        (family, true)
    } else if let Some(font) = catalog_faces.iter().find(|f| {
        f.style == "Regular" && db.has_family(f.family) && {
            let face = db.face(f.family, "Regular");
            needed.iter().all(|&c| face.covers(c))
        }
    }) {
        (font.family.to_owned(), true)
    } else {
        // Different subsets may cover different ideographs. Split on grapheme boundaries
        // only when the whole run has no matching face.
        use unicode_segmentation::UnicodeSegmentation;
        let mut clusters = text.graphemes(true);
        if clusters.next().is_some() && clusters.next().is_some() {
            let mut end = at.clone();
            for cluster in text.graphemes(true) {
                end = insert_run(s, &end, cluster, script, direct, effective)?;
            }
            return Ok(end);
        }
        host("craftRequestTextFonts", &chars);
        let fallback =
            if needed.iter().all(|&c| primary.covers(c)) { Some(primary) } else { db.fallback_for_run(&needed, primary.id(), false, false) };
        let Some(face) = fallback else {
            return keep_unmapped(s);
        };
        let portable = wordcraft_fonts::editable_regular_bytes(&face.family).is_some();
        if !portable && !wordcraft_docx::has_embedded_regular(&s.doc, &face.family) {
            return keep_unmapped(s);
        }
        (face.family.clone(), portable)
    };
    if portable {
        if wordcraft_fonts::editable_regular_bytes(&family).is_none() {
            host("craftRequestFontFamily", &family);
        }
        s.doc.passthrough.entry(format!("{}{}", wordcraft_docx::TYPED_FONT_PREFIX, family)).or_default();
    }
    let mut props = direct.clone();
    if ea {
        props.font_ea = Some(family);
    } else if cs {
        props.font_cs = Some(family);
    } else {
        props.font = Some(family);
    }
    s.doc.insert_text(at, text, &props)
}
