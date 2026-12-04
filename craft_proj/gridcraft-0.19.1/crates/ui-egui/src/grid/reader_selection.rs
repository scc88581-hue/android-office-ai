//! Touch selection for the embedded worksheet reader. The grid still owns one-finger
//! panning until a stationary press is recognized or an existing handle is grabbed.
use super::{CellRef, Geo, Pos2, RangeRef, Sheet, SheetApp, Tokens};

use crate::phone_pointer::{HOLD_SECONDS, PAN_SLOP, handle_metrics};

#[derive(Default)]
pub(crate) struct ReaderSelection {
    place: Option<(u64, usize)>,
    pub(crate) range: Option<RangeRef>,
    gesture: Option<Gesture>,
}

#[derive(Clone, Copy)]
enum Gesture {
    Press { origin: Pos2, since: f64, anchor: CellRef },
    Extend { anchor: CellRef, offset: egui::Vec2 },
}

impl ReaderSelection {
    pub(super) fn extending(&self) -> bool {
        matches!(self.gesture, Some(Gesture::Extend { .. }))
    }
}

fn notify(can_copy: bool, started: bool, dragging: bool) {
    #[cfg(target_arch = "wasm32")]
    if let Some(window) = web_sys::window()
        && let (Ok(Some(parent)), Ok(origin)) = (window.parent(), window.location().origin())
    {
        let message = serde_json::json!({"type":"craft:readerSelection","canCopy":can_copy,"started":started,"dragging":dragging});
        if let Ok(value) = js_sys::JSON::parse(&message.to_string()) {
            let _ = parent.post_message(&value, &origin);
        }
    }
    #[cfg(not(target_arch = "wasm32"))]
    let _ = (can_copy, started, dragging);
}

fn handles(geo: &Geo, sheet: &Sheet, range: RangeRef) -> [Pos2; 2] {
    let bounds = geo.range_rect(sheet, range);
    [geo.mirror_pos(bounds.left_top()), geo.mirror_pos(bounds.right_bottom())]
}

/// Workbook edit/selection handles extend the rectangle without moving or filling its contents.
/// The fixed corner and finger offset are captured on press so crossing the opposite corner works.
pub(super) fn edit_handles(app: &mut SheetApp, ui: &egui::Ui, geo: &Geo, sheet: &Sheet, range: RangeRef, t: &Tokens, grid: &mut egui::Response) -> bool {
    if !app.interaction.host() || !ui.is_enabled() || app.editor.is_some() || app.dialog.is_some()
        || app.message.is_some() || app.selected_object.is_some() || app.text_box_editor.is_some() {
        return false;
    }
    let clip = geo.mirror_rect(geo.cells);
    let painter = ui.painter_at(clip);
    let touch = ui.input(crate::phone_pointer::touch_frame);
    let (draw, hit_size) = crate::phone_pointer::handle_metrics(touch);
    // The edit handles keep their mouse-sized hit area and grow it for a finger.
    let hit_area = egui::vec2(hit_size.max(28.0), if touch { hit_size.max(28.0) } else { 24.0 });
    let mut handled = false;
    let mut points = handles(geo, sheet, range);
    for p in &mut points {
        if range.is_full_rows() { p.x = clip.center().x; }
        if range.is_full_cols() { p.y = clip.center().y; }
    }
    for (index, point) in points.into_iter().enumerate() {
        // The fill handle owns only the end corner; the start corner can still extend the selection.
        if index == 1 && crate::mobile::option(app, ui.ctx(), "fill-range") { continue; }
        let id = ui.id().with(("sheet-range-handle", index));
        let hit = egui::Rect::from_center_size(point, hit_area).intersect(clip);
        // The corner can cover a header's filter arrow. Wait for actual movement
        // before extending the range and pass stationary taps to the underlying grid.
        let drag = ui.interact(hit, id, egui::Sense::click_and_drag());
        if drag.clicked_by(egui::PointerButton::Primary) {
            *grid = grid.union(drag.clone());
        }
        if clip.expand(1.0).contains(point) {
            painter.circle_filled(point, draw + 1.0, t.grid_bg);
            painter.circle_filled(point, draw, t.sel_border);
        }
        if drag.drag_started() && let Some(origin) = ui.input(|i| i.pointer.press_origin()) {
            let (moving, fixed) = if index == 0 { (range.start, range.end) } else { (range.end, range.start) };
            let offset = geo.screen_cell_rect(sheet, moving).shrink(1.0).clamp(point) - origin;
            ui.data_mut(|d| d.insert_temp(id, (fixed, offset)));
            app.grid.touch_pan = false;
            app.grid.drag_select = false;
            app.grid.drag = super::Drag::None;
            app.grid.last_click = None;
        }
        if drag.dragged() || drag.drag_stopped() {
            if let Some((anchor, offset)) = ui.data(|d| d.get_temp::<(CellRef, egui::Vec2)>(id))
                && let Some(pos) = ui.input(|i| i.pointer.interact_pos()) {
                let cell = geo.cell_at(sheet, geo.cells.clamp(geo.mirror_pos(pos + offset)));
                let next = if range.is_full_rows() { RangeRef::rows(anchor.row.min(cell.row), anchor.row.max(cell.row)) }
                    else if range.is_full_cols() { RangeRef::cols(anchor.col.min(cell.col), anchor.col.max(cell.col)) }
                    else { RangeRef::new(anchor, cell) };
                if next != range {
                    let _ = app.session.run("selection.set", serde_json::json!({"range":next.a1(), "active":anchor.a1()}));
                    ui.ctx().request_repaint();
                }
            }
            if drag.drag_stopped() { ui.data_mut(|d| d.remove::<(CellRef, egui::Vec2)>(id)); }
            handled = true;
        }
    }
    handled
}

fn select(app: &mut SheetApp, anchor: CellRef, cell: CellRef) -> bool {
    let requested = RangeRef::new(anchor, cell);
    if app.grid.reader_selection.range == Some(requested) {
        return true;
    }
    if app.session.run("selection.set", serde_json::json!({"range":requested.a1(),"active":anchor.a1()})).is_err() {
        return false;
    }
    app.grid.reader_selection.range = app.session.active().map(|doc| doc.selection.current());
    true
}

pub(super) fn interact(app: &mut SheetApp, ui: &egui::Ui, geo: &Geo, sheet: &Sheet, place: (u64, usize), t: &Tokens) {
    let selected = app.session.active().map(|doc| doc.selection.current());
    let stale = app.grid.reader_selection.range.is_some() && app.grid.reader_selection.range != selected;
    if app.grid.reader_selection.place != Some(place) || stale {
        if app.grid.reader_selection.range.is_some() {
            notify(false, false, false);
        }
        app.grid.reader_selection = ReaderSelection { place: Some(place), ..Default::default() };
    }
    let (pressed, down, pos, now, multiple, focused) =
        ui.input(|i| (i.pointer.primary_pressed(), i.pointer.primary_down(), i.pointer.interact_pos(), i.time, i.multi_touch().is_some(), i.focused));
    let mut gesture = app.grid.reader_selection.gesture;
    if multiple || !focused {
        if app.grid.reader_selection.extending() {
            notify(true, false, false);
        }
        gesture = None;
    } else if let Some(point) = pos.filter(|_| pressed || gesture.is_some()) {
        let logical = geo.mirror_pos(point);
        let cell = geo.cell_at(sheet, geo.cells.clamp(logical));
        if pressed && geo.in_cells(logical) {
            let fixed = app.grid.reader_selection.range.and_then(|range| {
                let [first, last] = handles(geo, sheet, range);
                let (handle, moving, opposite) =
                    if point.distance(first) <= point.distance(last) { (first, range.start, range.end) } else { (last, range.end, range.start) };
                // Place the hit point just inside the moving cell even when the finger
                // catches the outside edge of the handle.
                let inside = geo.screen_cell_rect(sheet, moving).shrink(1.0).clamp(handle);
                let (_, hit_radius) = handle_metrics(ui.input(crate::phone_pointer::touch_frame));
                (point.distance(handle) <= hit_radius).then_some((opposite, inside - point))
            });
            gesture = Some(if let Some((anchor, offset)) = fixed {
                notify(true, false, true);
                Gesture::Extend { anchor, offset }
            } else {
                Gesture::Press { origin: point, since: now, anchor: cell }
            });
        }
        match gesture {
            Some(Gesture::Press { origin, since, anchor }) if down => {
                if origin.distance(point) > PAN_SLOP {
                    gesture = None;
                } else if now - since >= HOLD_SECONDS {
                    if select(app, anchor, cell) {
                        app.grid.touch_pan = false;
                        gesture = Some(Gesture::Extend { anchor, offset: egui::Vec2::ZERO });
                        notify(true, true, true);
                        ui.ctx().request_repaint();
                    } else {
                        gesture = None;
                    }
                } else {
                    ui.ctx().request_repaint_after(std::time::Duration::from_secs_f64((HOLD_SECONDS - (now - since)).max(0.001)));
                }
            }
            Some(Gesture::Press { .. }) => {
                if app.grid.reader_selection.range.take().is_some() {
                    notify(false, false, false);
                }
                if geo.in_cells(logical) {
                    let _ = app.session.run("selection.set", serde_json::json!({"range":cell.a1()}));
                }
                gesture = None;
            }
            Some(Gesture::Extend { anchor, offset }) => {
                let target = geo.cells.clamp(geo.mirror_pos(point + offset));
                select(app, anchor, geo.cell_at(sheet, target));
                if !down {
                    notify(true, false, false);
                    gesture = None;
                }
            }
            None => {}
        }
    } else if !down {
        if app.grid.reader_selection.extending() {
            notify(true, false, false);
        }
        gesture = None;
    }
    app.grid.reader_selection.gesture = gesture;
    if let Some(range) = app.grid.reader_selection.range {
        let painter = ui.painter_at(geo.mirror_rect(geo.cells));
        let (draw, _) = handle_metrics(ui.input(crate::phone_pointer::touch_frame));
        for center in handles(geo, sheet, range) {
            painter.circle_filled(center, draw + 1.0, t.grid_bg);
            painter.circle_filled(center, draw, t.sel_border);
        }
    }
}
