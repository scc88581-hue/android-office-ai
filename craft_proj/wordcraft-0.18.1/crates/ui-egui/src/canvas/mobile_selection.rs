//! Mobile text selection owns a held finger; ordinary swipes still scroll the document.
use super::{DocLayout, Pos, Pos2, Rect, Ui, WordApp, page_at};

#[derive(Clone, Default)]
struct Gesture {
    press: Option<(Pos2, f64)>,
    fixed: Option<Pos>,
    offset: egui::Vec2,
    drag_origin: Option<Pos2>,
    blocked: bool,
    suppress_focus: bool,
}

fn key(app: &WordApp, ui: &Ui) -> egui::Id {
    egui::Id::unique("word_mobile_selection").with((app.session.document_id(), ui.ctx().viewport_id()))
}

pub(super) fn owns_scroll(app: &WordApp, ui: &Ui) -> bool {
    ui.data(|d| d.get_temp::<Gesture>(key(app, ui))).is_some_and(|g| g.fixed.is_some() || g.blocked)
}

#[cfg(target_arch = "wasm32")]
pub(super) fn dragging(app: &WordApp, ui: &Ui) -> bool {
    ui.data(|d| d.get_temp::<Gesture>(key(app, ui))).is_some_and(|g| g.fixed.is_some())
}

pub(super) fn suppress_focus(app: &WordApp, ui: &Ui) -> bool {
    ui.data(|d| d.get_temp::<Gesture>(key(app, ui))).is_some_and(|g| g.suppress_focus)
}

fn endpoints(app: &WordApp, layout: &DocLayout, rects: &[Rect], scale: f32) -> Vec<(Pos, Pos2, Pos2)> {
    if app.session.sel.is_collapsed() || crate::objects::selected(app).is_some() || app.session.cell_range().is_some() {
        return Vec::new();
    }
    let (a, b) = app.session.sel.ordered();
    [a, b]
        .into_iter()
        .filter_map(|pos| {
            let caret = layout.caret_on(&pos, app.session.page_hint)?;
            let rect = rects.get(caret.page)?;
            let s = layout.pages.get(caret.page).map_or(scale, |page| super::page_screen_scale(*rect, page, scale));
            let tip = egui::pos2(rect.min.x + caret.x * s, rect.min.y + (caret.top + caret.height) * s);
            let hit = egui::pos2(tip.x, tip.y - caret.height * s * 0.5);
            Some((pos, tip, hit))
        })
        .collect()
}

fn supports_touch_selection(app: &WordApp, ui: &Ui) -> bool {
    #[cfg(target_arch = "wasm32")]
    if crate::android::selecting() { return true; }
    let narrow = crate::mobile::narrow(ui.ctx()) || app.services.host_save.is_some();
    #[cfg(target_arch = "wasm32")]
    let supported = narrow || !crate::android::editing();
    #[cfg(not(target_arch = "wasm32"))]
    let supported = narrow;
    supported && ui.input(|i| i.has_touch_screen())
}

fn handle_center(tip: Pos2, first: bool, rtl: bool) -> Pos2 {
    tip + egui::vec2(if first != rtl { -9.0 } else { 9.0 }, 11.0)
}

pub(super) fn paint(app: &WordApp, ui: &Ui, layout: &DocLayout, rects: &[Rect], scale: f32) {
    if !supports_touch_selection(app, ui) {
        return;
    }
    let color = ui.visuals().selection.stroke.color;
    let ends = endpoints(app, layout, rects, scale);
    let rtl = ends.len() == 2 && (ends[0].1.y - ends[1].1.y).abs() < 1.0 && ends[0].1.x > ends[1].1.x;
    for (i, (_, tip, _)) in ends.into_iter().enumerate() {
        let center = handle_center(tip, i == 0, rtl);
        ui.painter().line_segment([tip, center], egui::Stroke::new(2.0, color));
        ui.painter().circle_filled(center, 9.0, color);
    }
}

pub(super) fn pointer(app: &mut WordApp, ui: &Ui, resp: &egui::Response, layout: &DocLayout, rects: &[Rect], scale: f32) -> bool {
    let key = key(app, ui);
    if !supports_touch_selection(app, ui) || !ui.input(crate::phone_pointer::touch_frame) {
        if owns_scroll(app, ui) {
            app.canvas.dragging = false;
        }
        ui.data_mut(|d| d.remove::<Gesture>(key));
        return false;
    }
    let mut gesture = ui.data(|d| d.get_temp::<Gesture>(key)).unwrap_or_default();
    let (pressed, down, pos, now, multi) =
        ui.input(|i| (i.pointer.primary_pressed(), i.pointer.primary_down(), i.pointer.latest_pos(), i.time, i.multi_touch().is_some()));
    let mut consumed = gesture.fixed.is_some() || gesture.blocked;
    gesture.suppress_focus = consumed;
    if !ui.is_enabled() || app.modal_open() {
        gesture = Gesture::default();
        app.canvas.dragging = false;
        ui.data_mut(|d| d.insert_temp(key, gesture));
        return true;
    }
    if multi {
        gesture = Gesture { blocked: true, suppress_focus: true, ..Default::default() };
        app.canvas.dragging = false;
        consumed = true;
    }
    if !down {
        gesture = Gesture { suppress_focus: consumed, ..Default::default() };
        app.canvas.dragging = false;
    } else if !gesture.blocked
        && let Some(p) = pos
    {
        if pressed && resp.contains_pointer() && app.canvas.viewport.is_some_and(|v| v.contains(p)) {
            gesture = Gesture::default();
            let ends = endpoints(app, layout, rects, scale);
            let rtl = ends.len() == 2 && (ends[0].1.y - ends[1].1.y).abs() < 1.0 && ends[0].1.x > ends[1].1.x;
            let nearest = ends
                .iter()
                .enumerate()
                .filter_map(|(i, (_, tip, hit))| {
                    let center = handle_center(*tip, i == 0, rtl);
                    let distance = center.distance(p);
                    let target = Rect::from_center_size(center, egui::Vec2::splat(48.0));
                    (target.contains(p)).then_some((i, distance, *hit))
                })
                .min_by(|a, b| a.1.total_cmp(&b.1));
            if let Some((i, _, hit)) = nearest.filter(|_| ends.len() == 2) {
                gesture.fixed = ends.get(1 - i).map(|end| end.0.clone());
                gesture.offset = hit - p;
                app.canvas.dragging = true;
            } else {
                gesture.press = Some((p, now));
            }
        }
        if let Some((origin, since)) = gesture.press {
            #[cfg(target_arch = "wasm32")]
            let immediate = crate::android::selecting();
            #[cfg(not(target_arch = "wasm32"))]
            let immediate = false;
            if !immediate && p.distance(origin) > crate::phone_pointer::PAN_SLOP {
                gesture.press = None;
            } else if immediate || now - since >= crate::phone_pointer::HOLD_SECONDS {
                if let Some((page, x, y)) = page_at(rects, layout, scale, origin) {
                    let story = layout.story_at(page, x, y).unwrap_or(app.session.sel.focus.story);
                    if let Some(at) = layout.hit(page, x, y, story) {
                        let _ = app.run("caret.set", serde_json::json!({"pos": at}));
                        app.session.page_hint = page;
                        let _ = app.run("select.word", serde_json::json!({}));
                        #[cfg(target_arch = "wasm32")]
                        if !crate::android::editing() && !app.session.sel.is_collapsed() {
                            crate::android::reader_selection(true, true, true);
                        }
                        gesture.fixed = Some(app.session.sel.ordered().0);
                        gesture.drag_origin = Some(p);
                        app.canvas.dragging = true;
                        app.canvas.scroll_to_caret = false;
                        ui.ctx().request_repaint();
                    }
                }
                gesture.press = None;
            } else {
                ui.ctx().request_repaint_after(std::time::Duration::from_millis(30));
            }
        }
        if gesture.drag_origin.is_some_and(|origin| origin.distance(p) > 4.0) {
            gesture.drag_origin = None;
        }
        if let Some(fixed) = &gesture.fixed {
            consumed = true;
            gesture.suppress_focus = true;
            if gesture.drag_origin.is_none() {
                let at = app.canvas.viewport.map_or(p + gesture.offset, |v| v.clamp(p + gesture.offset));
                if let Some((page, x, y)) = page_at(rects, layout, scale, at)
                    && let Some(moving) = layout.hit(page, x, y, fixed.story)
                {
                    app.session.sel = wordcraft_engine::Selection { anchor: fixed.clone(), focus: moving };
                    app.session.page_hint = page;
                    ui.ctx().request_repaint();
                }
            }
        }
    }
    ui.data_mut(|d| d.insert_temp(key, gesture));
    consumed
}
