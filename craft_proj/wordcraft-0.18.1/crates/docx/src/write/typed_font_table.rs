//! Add regular faces chosen for newly typed text to the original Word font table.
//! Preserve the producer's XML, extension elements and existing embedded font styles.
use super::{EmbedWriter, PartRels, relative};
use crate::DocxError;
use std::collections::{BTreeMap, BTreeSet};
use wordcraft_doc::{Document, StoryRef};

const W: &str = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
const R: &str = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
const STRICT_R: &str = "http://purl.oclc.org/ooxml/officeDocument/relationships";

fn typed_families<'a>(doc: &'a Document) -> Result<BTreeMap<&'a str, BTreeSet<char>>, DocxError> {
    let marked: BTreeSet<_> = doc.passthrough.keys().filter_map(|p| p.strip_prefix(crate::TYPED_FONT_PREFIX)).collect();
    let mut used = BTreeMap::<&str, BTreeSet<char>>::new();
    if marked.is_empty() {
        return Ok(used);
    }
    for story in std::iter::once(StoryRef::Body).chain(doc.parts.keys().copied().map(StoryRef::Part)) {
        for path in doc.para_paths(story) {
            let Some(p) = doc.para(story, &path) else { continue };
            let mut offset = 0;
            for run in &p.runs {
                let end = offset + run.len;
                if let Some(ch) = run.props.missing_typed_glyph
                    && p.text.get(offset..end).is_some_and(|text| text.contains(ch))
                {
                    return Err(DocxError::MissingPart(format!(
                        "no portable font covers {ch} (U+{:04X}); replace the character before saving",
                        u32::from(ch)
                    )));
                }
                let text = p.text.get(offset..end).unwrap_or("");
                offset = end;
                for ch in text.chars().filter(|c| {
                    !c.is_control()
                        && !c.is_whitespace()
                        && !matches!(*c, '\u{200c}' | '\u{200d}' | '\u{fe00}'..='\u{fe0f}' | '\u{e0100}'..='\u{e01ef}')
                }) {
                    let family = if wordcraft_fonts::east_asian_slot(ch) {
                        run.props.font_ea.as_ref().or(run.props.font.as_ref())
                    } else if wordcraft_doc::bidi::is_complex_script(ch) || wordcraft_fonts::southeast_asian_complex_slot(ch) {
                        run.props.font_cs.as_ref().or(run.props.font.as_ref())
                    } else {
                        run.props.font.as_ref()
                    };
                    if let Some(name) = family.and_then(|f| marked.get(f.as_str())).copied() {
                        used.entry(name).or_default().insert(ch);
                    }
                }
            }
        }
    }
    Ok(used)
}

impl EmbedWriter<'_> {
    pub(super) fn embed_typed_fonts(&mut self, doc: &Document, table: Option<String>) -> Result<Option<String>, DocxError> {
        let families = typed_families(doc)?;
        if families.is_empty() {
            return Ok(table);
        }
        let name = match table {
            Some(existing) => existing,
            None => {
                let name = self.alloc("word/fontTable.xml");
                let empty = format!(r#"<w:fonts xmlns:w="{W}"></w:fonts>"#).into_bytes();
                self.parts.push((
                    name.clone(),
                    empty,
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.fontTable+xml".into(),
                    PartRels::default(),
                ));
                name
            }
        };
        let idx = self.parts.iter().position(|(n, ..)| n == &name).ok_or_else(|| DocxError::MissingPart(name.clone()))?;
        let mut xml = String::from_utf8(std::mem::take(&mut self.parts[idx].1)).map_err(|e| DocxError::Xml(e.to_string()))?;
        for (family, chars) in families {
            let bytes = wordcraft_fonts::editable_regular_bytes(family)
                .ok_or_else(|| DocxError::MissingPart(format!("editable font {family} is unavailable; retry saving once the download completes")))?;
            if let Some(ch) = wordcraft_fonts::first_missing_glyph(bytes, &chars) {
                return Err(DocxError::MissingPart(format!(
                    "font {family} does not cover {ch} (U+{:04X}); the original file has not been changed",
                    u32::from(ch)
                )));
            }
            let tree = roxmltree::Document::parse(&xml).map_err(|e| DocxError::Xml(e.to_string()))?;
            let root = tree.root_element();
            let w = root.tag_name().namespace().unwrap_or(W);
            let r = if w == "http://purl.oclc.org/ooxml/wordprocessingml/main" { STRICT_R } else { R };
            let font = root.children().find(|n| {
                n.has_tag_name((w, "font"))
                    && n.attribute((w, "name")).or_else(|| n.attribute("name")).is_some_and(|s| s.eq_ignore_ascii_case(family))
            });
            let regular = font.and_then(|f| f.children().find(|n| n.has_tag_name((w, "embedRegular"))));
            let mut key = [0_u8; 16];
            // Follow Word's GUID ordering for the 32 obfuscated bytes.
            use sha2::{Digest, Sha256};
            key.copy_from_slice(&Sha256::digest(bytes)[..16]);
            key[6] = (key[6] & 15) | 64;
            key[8] = (key[8] & 63) | 128;
            let hex = key.iter().map(|b| format!("{b:02X}")).collect::<String>();
            let guid = format!("{{{}-{}-{}-{}-{}}}", &hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..]);
            // A reopened save reuses the existing identical part, including its original key.
            if let Some(e) = regular
                && let Some(id) = e.attribute((r, "id"))
                && let Some((_, _, target, false)) = self.parts[idx].3.list.iter().find(|(i, ..)| i == id)
                && let Some((_, prior, ..)) = self.parts.iter().find(|(p, ..)| relative(&name, p) == *target)
                && let Some(old_key) = e.attribute((w, "fontKey")).map(crate::fonts::font_key).unwrap_or(Some([0; 16]))
                && prior.len() == bytes.len()
                && prior.get(32..) == bytes.get(32..)
                && prior.iter().zip(bytes).take(32).enumerate().all(|(i, (a, b))| (a ^ old_key[i % 16]) == *b)
            {
                continue;
            }
            let mut data = bytes.to_vec();
            for (i, b) in data.iter_mut().take(32).enumerate() {
                *b ^= key[15 - i % 16];
            }
            let part = self.alloc("word/fonts/craft-font.odttf");
            let rels = &mut self.parts[idx].3;
            let mut n = rels.list.len() + 1;
            let id = loop {
                let candidate = format!("rIdCraftFont{n}");
                if !rels.list.iter().any(|(i, ..)| i == &candidate) {
                    break candidate;
                }
                n += 1;
            };
            rels.add_with_id(&id, &format!("{r}/font"), &relative(&name, &part), false);
            self.parts.push((part, data, "application/vnd.openxmlformats-officedocument.obfuscatedFont".into(), PartRels::default()));
            let tag = format!(r#"<w:embedRegular xmlns:w="{w}" xmlns:r="{r}" r:id="{id}" w:fontKey="{guid}"/>"#);
            if let Some(existing) = regular {
                xml.replace_range(existing.range(), &tag);
                continue;
            }
            // embedRegular precedes the bold and italic faces in CT_Font.
            if let Some(f) = font
                && let Some(next) =
                    f.children().find(|n| n.is_element() && n.tag_name().namespace() == Some(w) && n.tag_name().name().starts_with("embed"))
            {
                xml.insert_str(next.range().start, &tag);
                continue;
            }
            let parent = font.unwrap_or(root);
            let item = if font.is_some() { tag } else { format!(r#"<w:font xmlns:w="{w}" w:name="{}">{tag}</w:font>"#, crate::xml::esc(family)) };
            let range = parent.range();
            let raw = &xml[range.clone()];
            if raw.ends_with("/>") {
                let qname = raw[1..].split(|c: char| c.is_whitespace() || c == '/' || c == '>').next().unwrap_or("");
                let tail = format!(">{item}</{qname}>");
                xml.replace_range(range.end - 2..range.end, &tail);
            } else {
                let close = raw.rfind("</").ok_or_else(|| DocxError::Xml("font-table closing tag missing".into()))?;
                xml.insert_str(range.start + close, &item);
            }
        }
        self.parts[idx].1 = xml.into_bytes();
        Ok(Some(name))
    }
}
