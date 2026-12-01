//! Bounded document operations for a host-owned, isolated automation session.
//! No paths, network, arbitrary commands, or access to another document.
use serde_json::{Value, json};
use wordcraft_doc::{Path, Pos, StoryRef};
use crate::{Selection, Session};

fn command(s: &mut Session, name: &str, args: Value) -> Result<Value, String> {
    s.run(name, &args).map_err(|e| e.to_string())
}
fn text(v: &Value, key: &str) -> Result<String, String> {
    let value = v[key].as_str().ok_or_else(|| format!("Missing {key}"))?;
    if value.len() > 16000 || value.contains('\u{fffc}') { return Err("Text exceeds limit or contains an object marker".into()); }
    Ok(value.to_owned())
}
fn at(s: &Session, id: &Value) -> Result<Pos, String> {
    let path: Path = serde_json::from_value(id.clone()).map_err(|_| "Invalid paragraph id")?;
    if path.0.len() > 16 { return Err("Invalid paragraph depth".into()); }
    let pos = Pos::new(StoryRef::Body, path, 0);
    s.doc.para_at(&pos).ok_or("Paragraph no longer exists")?;
    Ok(pos)
}
fn select(s: &mut Session, pos: Pos) -> Result<(), String> {
    let len = s.doc.para_at(&pos).ok_or("Missing paragraph")?.len();
    let mut end = pos.clone(); end.off = len;
    s.sel = Selection { anchor: pos, focus: end, ..Default::default() };
    Ok(())
}
fn format(s: &mut Session, p: &Value) -> Result<(), String> {
    for key in ["bold", "italic"] {
        if let Some(value) = p[key].as_bool() { command(s, &format!("format.{key}"), json!({"value":value}))?; }
    }
    if let Some(level) = p["heading"].as_u64() {
        if level > 3 { return Err("Heading must be 0..3".into()); }
        let style = if level == 0 { "Normal".into() } else { format!("Heading {level}") };
        command(s, "styles.apply", json!({"style":style}))?;
    }
    Ok(())
}
fn end(s: &mut Session) -> Result<(), String> {
    let path = s.doc.para_paths(StoryRef::Body).into_iter().filter(|p| p.0.len() == 1).last().ok_or("No body paragraph")?;
    let pos = Pos::new(StoryRef::Body, path, 0);
    let len = s.doc.para_at(&pos).ok_or("Missing paragraph")?.len();
    s.sel = Selection::caret(Pos { off:len, ..pos });
    if len > 0 { command(s, "text.newParagraph", json!({}))?; }
    command(s, "styles.apply", json!({"style":"Normal"}))?;
    command(s, "format.clear", json!({}))?;
    Ok(())
}

pub fn execute(s: &mut Session, action: &str, p: &Value) -> Result<Value, String> {
    if action == "read" {
        let paths = s.doc.para_paths(StoryRef::Body);
        let start = p["start"].as_u64().unwrap_or(0).min(paths.len() as u64) as usize;
        let query = p["query"].as_str().unwrap_or("").to_lowercase();
        let mut rows = Vec::new(); let mut size = 0; let mut next = start;
        for (i, path) in paths.iter().enumerate().skip(start) {
            next = i + 1;
            let Some(para) = s.doc.para(StoryRef::Body, path) else { continue };
            if !query.is_empty() && !para.text.to_lowercase().contains(&query) { continue; }
            let excerpt: String = para.text.chars().take(8000).collect();
            size += excerpt.len();
            rows.push(json!({"id":path,"text":excerpt,"truncated":excerpt.len()!=para.text.len(),"style":para.props.style,"tableCell":path.0.len()>1}));
            if rows.len() >= 24 || size >= 18000 { break; }
        }
        return Ok(json!({"paragraphs":rows,"next":next,"total":paths.len()}));
    }
    // A failed operation must never leave a partially applied mutation for a retry.
    let doc = s.doc.clone(); let selection = s.sel.clone(); let dirty = s.dirty;
    let result = (|| {
        match action {
            "replace" => {
                let pos = at(s, &p["id"])?;
                let expected = text(p, "expected")?;
                if s.doc.para_at(&pos).map(|p| p.text.as_str()) != Some(expected.as_str()) { return Err("Paragraph changed. Read it again before replacing.".into()); }
                if expected.contains('\u{fffc}') { return Err("Cannot replace a paragraph containing embedded objects".into()); }
                let value = text(p, "text")?;
                if value.contains(['\n', '\r']) { return Err("Replace one paragraph at a time; append new paragraphs separately".into()); }
                select(s, pos.clone())?;
                command(s, "text.insert", json!({"text":value}))?;
                select(s, pos)?; format(s, p)?;
            }
            "append" => {
                let blocks = p["paragraphs"].as_array().ok_or("Missing paragraphs")?;
                if blocks.is_empty() || blocks.len()>24 { return Err("Append 1..24 paragraphs per call".into()); }
                for block in blocks {
                    let value = text(block, "text")?;
                    if value.contains(['\n','\r']) { return Err("Use a separate entry for each paragraph".into()); }
                    end(s)?; let pos = s.sel.focus.clone();
                    command(s, "text.insert", json!({"text":value}))?;
                    select(s, pos)?; format(s, block)?;
                }
            }
            "table" => {
                let rows = p["rows"].as_array().ok_or("Missing rows")?;
                let cols = rows.first().and_then(Value::as_array).map(Vec::len).unwrap_or(0);
                if rows.is_empty() || rows.len()>30 || cols==0 || cols>8 { return Err("Table limit: 30 rows, 8 columns".into()); }
                for row in rows {
                    let cells = row.as_array().ok_or("Invalid row")?;
                    if cells.len()!=cols || cells.iter().any(|v| v.as_str().is_none_or(|t| t.len()>2000 || t.contains(['\n','\r','\u{fffc}']))) { return Err("Invalid table cells".into()); }
                }
                end(s)?;
                let result = command(s,"insert.table",json!({"rows":rows.len(),"cols":cols}))?;
                let root: Path = serde_json::from_value(result["table"].clone()).map_err(|_| "Missing table id")?;
                for (r,row) in rows.iter().enumerate() {
                    if let Some(cells)=row.as_array() { for (c,value) in cells.iter().enumerate() {
                        let mut path=root.clone(); path.0.extend([r as u32,c as u32,0]);
                        s.sel=Selection::caret(Pos::new(StoryRef::Body,path,0));
                        command(s,"text.insert",json!({"text":value}))?;
                    }}
                }
            }
            _ => return Err("Unknown Word operation".into()),
        }
        Ok(json!({"applied":true,"paragraphs":s.doc.para_paths(StoryRef::Body).len()}))
    })();
    if result.is_err() { s.doc=doc; s.sel=selection; s.dirty=dirty; }
    result
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn create_edit_table_and_reject_stale_text() {
        let mut s=Session::new(wordcraft_doc::Document::default());
        execute(&mut s,"append",&json!({"paragraphs":[{"text":"计划","heading":1},{"text":"原始内容"}]})).unwrap();
        execute(&mut s,"table",&json!({"rows":[["项目","金额"],["测试","100"]]})).unwrap();
        let before=execute(&mut s,"read",&json!({})).unwrap();
        let row=before["paragraphs"].as_array().unwrap().iter().find(|p|p["text"]=="原始内容").unwrap();
        execute(&mut s,"replace",&json!({"id":row["id"],"expected":"原始内容","text":"修改内容","bold":true})).unwrap();
        assert!(execute(&mut s,"replace",&json!({"id":row["id"],"expected":"原始内容","text":"错误"})).is_err());
        let after=execute(&mut s,"read",&json!({})).unwrap();
        assert!(after.to_string().contains("修改内容"));
        assert!(after.to_string().contains("100"));
        let original=after.clone();
        assert!(execute(&mut s,"append",&json!({"paragraphs":[{"text":"临时"},{"text":"bad\nline"}]})).is_err());
        assert_eq!(execute(&mut s,"read",&json!({})).unwrap(),original);
        assert!(!crate::io::save_bytes("test.docx",&s.doc).unwrap().is_empty());
    }
}
