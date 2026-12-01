//! Choose a name for an unassigned DrawingML script slot on new text only.
use super::{RunProps, Session, body_of, ed, layout::ctx_for, resolve};
use deckcraft_fonts::{FontDb, FontSlot, script};

pub(super) fn for_insert(session: &Session, text: &str, direct: Option<&RunProps>) -> Option<(Option<String>, Option<String>)> {
    if text.is_ascii() { return None; }
    let state = session.doc().ok()?;
    let cursor = state.selection.text.as_ref()?;
    // Notes and tables have their own master/style cascade. Never flatten that into a run.
    if cursor.notes || cursor.cell.is_some() || cursor.anchor != cursor.caret { return None; }
    let body = body_of(state, cursor)?;
    let shape = state.shape(cursor.shape)?;
    let ctx = ctx_for(&state.doc, &state.selection)?;
    let blank = deckcraft_model::text::Paragraph::default();
    let para = body.paragraphs.get(cursor.caret.0).unwrap_or(&blank);
    let direct = direct.cloned().unwrap_or_else(|| ed::props_at(body, cursor.caret));
    let effective = resolve::run(&ctx, shape, para, &direct);
    let theme = &ctx.master.theme;
    let latin = effective.font.as_deref().unwrap_or("+mn-lt");
    let set = if latin.starts_with("+mj") { &theme.fonts.major } else { &theme.fonts.minor };
    let db = FontDb::global();
    let primary = db.face(&theme.font(latin), "Regular");
    let choose = |slot, explicit: &Option<String>, themed: &str| {
        if explicit.is_some() || !themed.trim().is_empty() { return None; }
        let mut chars = Vec::new();
        for c in text.chars().filter(|&c| script::slot_of(c) == Some(slot)) {
            if script::script_of(c).as_ref().and_then(|s| std::str::from_utf8(s).ok()).is_some_and(|s| set.script(s).is_some()) {
                return None;
            }
            chars.push(c);
        }
        chars.sort_unstable();
        chars.dedup();
        let &first = chars.first()?;
        if chars.iter().all(|&c| primary.covers(c)) { return Some(primary.family.clone()); }
        db.fallback_for(first, primary.id()).filter(|f| chars.iter().all(|&c| f.covers(c))).map(|f| f.family.clone())
            .or_else(|| catalog_family(&chars))
    };
    let ea = choose(FontSlot::EastAsian, &effective.font_ea, &set.ea);
    let cs = choose(FontSlot::ComplexScript, &effective.font_cs, &set.cs);
    (ea.is_some() || cs.is_some()).then_some((ea, cs))
}

fn catalog_family(chars: &[char]) -> Option<String> {
    use js_sys::wasm_bindgen::JsCast;
    let global = js_sys::global();
    let resolver = js_sys::Reflect::get(&global, &"craftFontFamilyFor".into()).ok()?.dyn_into::<js_sys::Function>().ok()?;
    resolver.call1(&global, &chars.iter().collect::<String>().into()).ok()?.as_string().filter(|name| !name.trim().is_empty())
}
