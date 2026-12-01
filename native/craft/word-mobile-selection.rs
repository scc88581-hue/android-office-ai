//! Touch selection keeps the opposite document position fixed for an entire drag.
use super::{DocLayout, Pos, Pos2, Rect, Ui, WordApp, page_at};

#[derive(Clone, Default)]
struct Gesture {
    press: Option<(Pos2, f64)>,
    fixed: Option<Pos>,
    offset: egui::Vec2,
    blocked: bool,
}

fn endpoints(app: &WordApp, layout: &DocLayout, rects: &[Rect], scale: f32) -> Vec<(Pos, Pos2, Pos2)> {
    if !app.canvas.reader_select || app.session.sel.is_collapsed() { return Vec::new(); }
    let (a, b) = app.session.sel.ordered();
    [a, b].into_iter().filter_map(|pos| {
        let c = layout.caret_on(&pos, app.session.page_hint)?;
        let r = rects.get(c.page)?;
        let s = layout.pages.get(c.page).map_or(scale, |page| super::page_screen_scale(*r, page, scale));
        let tip = egui::pos2(r.min.x + c.x * s, r.min.y + (c.top + c.height) * s);
        let hit = egui::pos2(tip.x, tip.y - c.height * s * 0.5);
        Some((pos, tip, hit))
    }).collect()
}

pub(super) fn paint(app: &WordApp, ui: &Ui, layout: &DocLayout, rects: &[Rect], scale: f32) {
    if !cfg!(target_arch = "wasm32") { return; }
    for (_, tip, _) in endpoints(app, layout, rects, scale) {
        let color = egui::Color32::from_rgb(35, 112, 221);
        ui.painter().line_segment([tip, tip + egui::vec2(0.0, 10.0)], egui::Stroke::new(2.0, color));
        ui.painter().circle_filled(tip + egui::vec2(0.0, 12.0), 8.0, color);
    }
}

pub(super) fn pointer(app: &mut WordApp, ui: &Ui, resp: &egui::Response, layout: &DocLayout, rects: &[Rect], scale: f32) -> bool {
    if !cfg!(target_arch = "wasm32") || (!app.session.reader_mode && !app.canvas.reader_select) { return false; }
    let id = ui.scope_id().with("mobile_selection");
    let mut g = ui.data(|d| d.get_temp::<Gesture>(id)).unwrap_or_default();
    let (pressed, down, pos, now, multi) = ui.input(|i| (i.pointer.primary_pressed(), i.pointer.primary_down(), i.pointer.latest_pos(), i.time, i.multi_touch().is_some()));
    if multi { g = Gesture { blocked: true, ..Default::default() }; app.canvas.dragging = false; }
    if !down { g = Gesture::default(); app.canvas.dragging = false; }
    if !g.blocked && down {
        if let Some(p) = pos {
            if pressed && resp.contains_pointer() {
                g = Gesture::default();
                let ends = endpoints(app, layout, rects, scale);
                let nearest = ends.iter().enumerate().filter_map(|(i, (_, tip, hit))| {
                    let distance = (*tip + egui::vec2(0.0, 12.0)).distance(p);
                    (distance <= 24.0).then_some((i, distance, *hit))
                }).min_by(|a, b| a.1.total_cmp(&b.1));
                if let Some((i, _, hit)) = nearest.filter(|_| ends.len() == 2) {
                    g.fixed = Some(ends[1 - i].0.clone());
                    g.offset = hit - p;
                    app.canvas.dragging = true;
                } else { g.press = Some((p, now)); }
            }
            if let Some((origin, since)) = g.press {
                if p.distance(origin) > 10.0 { g.press = None; }
                else if now - since >= 0.45 {
                    if let Some((page, x, y)) = page_at(rects, layout, scale, origin) {
                        let story = layout.story_at(page, x, y).unwrap_or(app.session.sel.focus.story);
                        if let Some(at) = layout.hit(page, x, y, story) {
                            app.session.sel = wordcraft_engine::Selection::caret(at);
                            app.session.page_hint = page;
                            let _ = app.session.run("select.word", &serde_json::json!({}));
                            app.canvas.reader_select = true;
                            log::info!("EPUB_CRAFT_SELECTION true");
                        }
                    }
                    g.press = None;
                } else { ui.ctx().request_repaint_after(std::time::Duration::from_millis(30)); }
            }
            if let Some(fixed) = &g.fixed {
                let at = app.canvas.viewport.map_or(p + g.offset, |v| v.clamp(p + g.offset));
                if let Some((page, x, y)) = page_at(rects, layout, scale, at) {
                    if let Some(moving) = layout.hit(page, x, y, fixed.story) {
                        // Do not re-anchor on every press/move, including when crossing the other end.
                        app.session.sel = wordcraft_engine::Selection { anchor: fixed.clone(), focus: moving };
                        app.session.page_hint = page;
                        ui.ctx().request_repaint();
                    }
                }
            }
        }
    }
    ui.data_mut(|d| d.insert_temp(id, g));
    true
}
