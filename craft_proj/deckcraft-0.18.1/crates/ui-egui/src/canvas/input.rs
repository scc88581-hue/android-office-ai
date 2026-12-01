use super::{Hit, Point, PointerEvent, PointerKind, SlideApp, ToolKind, Ui, Xf, json, mods};

/// A two-finger twist on the trackpad. macOS delivers it as [`egui::Event::Rotate`];
/// other platforms leave the delta at zero.
///
/// The selected shapes turn with the fingers. The whole twist is one undo step. Pinch-zoom
/// and two-finger scrolling are left as they are.
pub(crate) fn trackpad_twist(app: &mut SlideApp, ctx: &egui::Context) {
    if ctx.will_discard() {
        // Multi-pass layout runs this function again with the input already consumed. Acting on
        // the discarded pass would start the twist and the replay would immediately end it,
        // splitting one gesture into two undo steps.
        return;
    }
    let delta = ctx.input(|i| i.rotation_delta());
    let delta = if delta.is_finite() { delta.clamp(-std::f32::consts::PI, std::f32::consts::PI) } else { 0.0 };
    let turning = delta.abs() > 1e-4;
    let blocked = app.show.is_some()
        || app.backstage_open()
        || app.dialog.as_ref().is_some_and(|d| d.modal())
        || app.palette.is_some()
        || app.session.tool.dragging();
    let over = app.canvas_rect.is_some_and(|r| ctx.input(|i| i.pointer.hover_pos()).is_some_and(|p| r.contains(p)));
    let rotatable = app.session.active().is_some_and(|d| {
        d.selection.text.is_none() && d.selection.shapes.iter().any(|id| d.shape(*id).is_some_and(|sh| !sh.locked && sh.xfrm.is_some()))
    });
    if !blocked && turning && rotatable && (app.twisting || over) {
        let _ = app.run("shape.rotate", json!({"by": f64::from(delta.to_degrees()), "gesture": "move"}));
        app.twisting = true;
    } else if app.twisting {
        let _ = app.run("shape.rotate", json!({"gesture": "end", "ids": []}));
        app.twisting = false;
    }
}

/// A trackpad flick or mouse-wheel notch that should turn the page.
///
/// The stronger axis wins, so a sideways swipe is not read as a vertical scroll. Negative
/// movement — the content moves left or up, which is a swipe left or up with natural scrolling —
/// is the next slide. A nudge under 18 points is ignored so a resting finger does not change slides.
pub(crate) fn page_flick(wheel: egui::Vec2) -> Option<bool> {
    const MIN_FLICK: f32 = 18.0;
    let along = if wheel.x.abs() > wheel.y.abs() { wheel.x } else { wheel.y };
    (along.abs() > MIN_FLICK).then_some(along < 0.0)
}

/// Discrete wheel input must not share the trackpad's gesture cooldown. Keep all the steps,
/// including several notches delivered in one frame, and clamp at each end of the deck.
///
/// High-resolution and free-spin wheels send fractions of a line (0.125 per event on Windows), so
/// the delta is accumulated in `carry` and each whole line is one slide; a change of direction
/// drops what was left over. Returns the target, `None` when no wheel event was read.
pub(super) fn wheel_slide_target(events: &[egui::Event], current: usize, slides: usize, carry: &mut f32) -> Option<usize> {
    let last = slides.checked_sub(1)?;
    let mut target = current.min(last);
    let mut handled = false;
    for event in events {
        if let egui::Event::MouseWheel { unit, delta, modifiers, .. } = event
            && matches!(unit, egui::MouseWheelUnit::Line | egui::MouseWheelUnit::Page)
            && !modifiers.ctrl
            && !modifiers.command
            && !modifiers.shift
            && delta.y.is_finite()
            && delta.y.abs() > 0.0
            && delta.y.abs() >= delta.x.abs()
        {
            if *carry * delta.y < 0.0 {
                *carry = 0.0;
            }
            *carry += delta.y;
            // The small slack keeps sums such as 10 × 0.1 from falling just short of a line.
            let whole = (carry.abs() + 1e-4).floor();
            *carry -= whole.copysign(*carry);
            let steps = whole.min(slides as f32) as usize;
            target = if delta.y < 0.0 { target.saturating_add(steps).min(last) } else { target.saturating_sub(steps) };
            handled = true;
        }
    }
    handled.then_some(target)
}

pub(super) fn trackpad_scroll(events: &[egui::Event]) -> egui::Vec2 {
    events.iter().fold(egui::Vec2::ZERO, |sum, event| match event {
        egui::Event::MouseWheel { unit: egui::MouseWheelUnit::Point, delta, modifiers, .. } if !modifiers.ctrl && !modifiers.command => sum + *delta,
        _ => sum,
    })
}

pub(super) fn pointer(app: &mut SlideApp, ui: &Ui, resp: &egui::Response, xf: Xf) {
    let touch = ui.input(crate::phone_pointer::touch_frame);
    let location = resp.interact_pointer_pos().or_else(|| resp.hover_pos());
    let sample = location.filter(|_| touch).map(|p| p - egui::vec2(0.0, 36.0));
    if crate::eyedropper::canvas(app, ui, resp, xf, sample) {
        return;
    }
    if app.anim_preview_active() {
        // A click on the slide ends the preview, then selects as usual.
        if resp.hovered() && ui.input(|i| i.pointer.primary_pressed()) {
            app.stop_anim_preview();
        } else {
            return;
        }
    }
    let hit_radius = if app.session.tool.objects_only { 8.0 } else { 4.0 };
    let tol = (hit_radius / xf.scale) as f64;
    let mut m = mods(ui);
    let Some(pos) = resp.interact_pointer_pos().or(resp.hover_pos()) else { return };
    // The rulers have their own controls; a press there mustn't reach the slide (and end text
    // editing). A drag already under way keeps going over them.
    if app.ui.ruler && !app.session.tool.dragging() && (pos.y < resp.rect.min.y + 16.0 || pos.x < resp.rect.min.x + 16.0) {
        return;
    }
    let key = resp.id.with("touch-grip");
    let down = ui.input(|i| i.pointer.primary_pressed());
    let released = ui.input(|i| i.pointer.primary_released());
    if down {
        ui.data_mut(|d| d.remove::<(egui::Vec2, bool)>(key));
    }
    if touch && down && resp.hovered() && matches!(app.session.tool.kind, ToolKind::Select) {
        if let Some((at, rotate)) = touch_grip(app, xf, pos) {
            ui.data_mut(|d| d.insert_temp(key, (at - pos, rotate)));
        }
    }
    let grip = ui.data(|d| d.get_temp::<(egui::Vec2, bool)>(key));
    if released {
        ui.data_mut(|d| d.remove::<(egui::Vec2, bool)>(key));
    }
    let p = xf.to_slide(if touch { pos + grip.map_or(egui::Vec2::ZERO, |g| g.0) } else { pos });
    if touch && down && resp.hovered() && grip.is_none()
        && matches!(app.session.tool.kind, ToolKind::Select)
        && let Some(Hit::Shape { id, .. }) = app.session.hit_test(p, tol)
        && let Some(st) = app.session.active()
        && let Some(frame) = st.shape(id).and_then(|sh| deckcraft_engine::cmd::table::table_frame(st, sh))
        && let Some(cell) = frame.cell_at(frame.local(p))
    {
        ui.data_mut(|m| m.insert_temp(egui::Id::unique(("phone-table-cell", st.uid, st.selection.slide, id.0)), cell));
    }
    if touch
        && grip.is_some()
        && !down
        && !released
        && ui.input(|i| i.pointer.press_origin().is_some_and(|start| start.distance(pos) < crate::phone_pointer::PAN_SLOP))
    {
        return;
    }
    if touch && grip.is_some_and(|g| g.1) {
        m.shift = app.snap_rotation;
    }
    if touch && app.additive && grip.is_none() && app.session.tool.edit_points.is_none() {
        m.cmd = true;
    }

    // A tap selects an object; a following gesture may move it or edit its text.
    // Blank slide gestures are deferred so a swipe cannot insert a text box.
    let pending = resp.id.with("phone-canvas-press");
    if down {
        ui.data_mut(|d| d.remove::<(egui::Pos2, bool)>(pending));
        if touch && matches!(app.session.tool.kind, ToolKind::Shape { .. }) {
            ui.data_mut(|d| d.insert_temp(resp.id.with("shape-start"), pos));
        }
        if touch && resp.hovered() && grip.is_none() && matches!(app.session.tool.kind, ToolKind::Select) && !app.additive {
            let hit = app.session.hit_test(p, tol);
            let blank = hit.is_none();
            if blank || (matches!(hit,Some(Hit::Shape{id,..}) if app.session.active().is_some_and(|d| !d.selection.shapes.contains(&id)))) {
                ui.data_mut(|d| d.insert_temp(pending, (pos, blank)));
                if !blank {
                    let _ = app.session.pointer(PointerEvent { kind: PointerKind::ContextClick, x: p.x, y: p.y, mods: m, tol, pressure: None });
                }
            }
        }
    }
    if touch
        && resp.long_touched()
        && matches!(app.session.tool.kind, ToolKind::Select)
        && app.session.active().is_some_and(|d| d.selection.text.is_none() && !d.selection.shapes.is_empty())
    {
        app.session.finish_pointer_interaction();
        app.phone_page = crate::mobile::Page::Canvas;
        app.phone_category = crate::mobile::Category::Object;
        app.live_tools = true;
        ui.data_mut(|d| d.remove::<(egui::Pos2, bool)>(pending));
        return;
    }
    if let Some((origin, blank)) = ui.data(|d| d.get_temp::<(egui::Pos2, bool)>(pending)) {
        if !released {
            return;
        }
        ui.data_mut(|d| d.remove::<(egui::Pos2, bool)>(pending));
        if blank && app.ui.zoom.is_none() && let Some(next) = crate::mobile::swipe_direction(pos - origin) {
            let _ = app.run(if next { "slide.next" } else { "slide.previous" }, json!({}));
            return;
        }
        if !resp.clicked() {
            return;
        }
        if blank {
            let _ = app.session.pointer(PointerEvent { kind: PointerKind::ContextClick, x: p.x, y: p.y, mods: m, tol, pressure: None });
        }
    }
    // A second tap on the selected object does what a double-click does on a desktop: it opens
    // what the object carries — its text (a table's cell text included), a chart's data, or the
    // formatting pane. Without it a table or chart inserted on a phone could not be edited at all.
    #[cfg(target_arch = "wasm32")]
    if touch
        && crate::android::editing()
        && matches!(app.session.tool.kind, ToolKind::Select)
        && resp.clicked()
        && !app.additive
        && grip.is_none()
        && let Some(Hit::Shape { id, .. }) = app.session.hit_test(p, tol)
        && let Some(d) = app.session.active()
        && d.selection.shapes.contains(&id)
    {
        let key = resp.id.with(("text-tap", d.uid, d.selection.slide));
        let now = ui.input(|i| i.time);
        let previous = ui.data_mut(|v| v.remove_temp::<(u32, f64, egui::Pos2)>(key));
        if previous.is_some_and(|(last, t, point)| last == id.0 && now - t <= 1.5 && point.distance(pos) <= crate::phone_pointer::PAN_SLOP) {
            let chart = d.shape(id).is_some_and(|sh| matches!(sh.kind, deckcraft_model::ShapeKind::Chart(_)));
            if app.session.tool.objects_only {
                app.begin_text_edit(ui.ctx());
            }
            if chart {
                // A chart's values live in its data dialog, reached from the Chart Design tab on
                // a desktop; on a phone the tap opens it directly.
                let _ = app.run("app.dialog", json!({"id": "chartData"}));
            } else if let Err(err) = app.session.pointer(PointerEvent { kind: PointerKind::DoubleClick, x: p.x, y: p.y, mods: m, tol, pressure: None }) {
                app.set_status(err.to_string());
            }
            return;
        }
        ui.data_mut(|v| v.insert_temp(key, (id.0, now, pos)));
    }

    if touch
        && released
        && let ToolKind::Shape { preset } = &app.session.tool.kind
        && matches!(preset.as_str(), "rect" | "roundRect" | "ellipse" | "triangle" | "rightArrow" | "diamond")
        && app.session.tool.dragging()
        && ui.data_mut(|d| d.remove_temp::<egui::Pos2>(resp.id.with("shape-start"))).is_some_and(|start| start.distance(pos) < crate::phone_pointer::PAN_SLOP)
        && let Some(size) = app.session.active().map(|d| d.doc.slide_size)
    {
        let preset = preset.clone();
        app.session.finish_pointer_interaction();
        let (w, h) = (size.width * 0.3, size.height * 0.3);
        let x = (p.x - w / 2.0).clamp(0.0, (size.width - w).max(0.0));
        let y = (p.y - h / 2.0).clamp(0.0, (size.height - h).max(0.0));
        let _ = app.run("shape.insert", json!({"preset":preset,"rect":[x,y,w,h]}));
        return;
    }
    #[cfg(target_arch = "wasm32")]
    if crate::android::text_editing() && resp.clicked_by(egui::PointerButton::Primary)
        && matches!(app.session.tool.kind, ToolKind::Select) && app.slide_rect.is_some_and(|r| r.contains(pos))
        && app.session.hit_test(p, tol).is_none()
        && let Some(size) = app.session.active().map(|d| d.doc.slide_size)
    {
        app.session.finish_pointer_interaction();
        let w = size.width.min(216.0);
        let h = size.height.min(36.0);
        let x = p.x.clamp(0.0, (size.width - w).max(0.0));
        let y = p.y.clamp(0.0, (size.height - h).max(0.0));
        let _ = app.run("insert.textBox", json!({"rect":[x,y,w,h]}));
        return;
    }
    let pressure = reported_pressure(ui);
    let ev = |kind| PointerEvent { kind, x: p.x, y: p.y, mods: m, tol, pressure };
    let primary = ui.input(|i| i.pointer.primary_pressed());
    if resp.hovered() && !app.session.tool.dragging() {
        let _ = app.session.pointer(ev(PointerKind::Move));
    }
    let secondary = resp.hovered() && ui.input(|i| i.pointer.button_pressed(egui::PointerButton::Secondary));
    let r = if secondary && !app.session.tool.dragging() {
        // Select what's under the pointer before the context menu opens (on release).
        app.session.pointer(ev(PointerKind::ContextClick))
    } else if !touch && resp.triple_clicked() {
        app.session.pointer(ev(PointerKind::TripleClick))
    } else if !touch && resp.double_clicked() {
        app.session.pointer(ev(PointerKind::DoubleClick))
    } else if primary && resp.hovered() && !resp.secondary_clicked() && ui.input(|i| i.pointer.button_pressed(egui::PointerButton::Primary)) {
        app.session.pointer(ev(PointerKind::Down))
    } else if resp.dragged_by(egui::PointerButton::Primary) || (app.session.tool.dragging() && ui.input(|i| i.pointer.primary_down())) {
        app.session.pointer(ev(PointerKind::Drag))
    } else if app.session.tool.dragging() && ui.input(|i| i.pointer.primary_released() || !i.pointer.primary_down()) {
        app.session.pointer(ev(PointerKind::Up))
    } else {
        Ok(serde_json::Value::Null)
    };
    if let Err(e) = r {
        app.set_status(e.to_string());
    }
    // Cursor. The Format and Animation Painters override everything: their whole point is to
    // tell the user the tool is armed and waiting for a click (#830).
    let painter_armed = app.session.painter.is_some() || app.session.anim_painter.is_some();
    let cursor = if painter_armed {
        egui::CursorIcon::Copy
    } else {
        match (&app.session.tool.kind, &app.session.tool.hover) {
            (ToolKind::Shape { .. }, _) => egui::CursorIcon::Crosshair,
            (ToolKind::TextBox, _) => egui::CursorIcon::Text,
            (ToolKind::Ink { .. }, _) => egui::CursorIcon::Crosshair,
            (_, Some(Hit::Resize { id, handle })) => resize_cursor(&app.session, *id, *handle),
            (_, Some(Hit::Rotate { .. })) => egui::CursorIcon::Alias,
            (_, Some(Hit::TableColumn { .. })) => egui::CursorIcon::ResizeColumn,
            (_, Some(Hit::TableRow { .. })) => egui::CursorIcon::ResizeRow,
            (_, Some(Hit::Adjust { .. } | Hit::Warp { .. } | Hit::LineEnd { .. })) => egui::CursorIcon::PointingHand,
            (_, Some(Hit::Shape { text: true, .. })) => {
                if app.session.active().is_some_and(|d| d.selection.text.is_some()) {
                    egui::CursorIcon::Text
                } else {
                    egui::CursorIcon::Move
                }
            }
            (_, Some(Hit::Shape { .. } | Hit::Frame { .. })) => egui::CursorIcon::Move,
            _ => match app.session.tool.guide_drag.map(|g| g.0).or(app.session.tool.guide_hover) {
                Some(i) if app.session.active().and_then(|d| d.doc.guides.get(i)).is_some_and(|g| g.vertical) => egui::CursorIcon::ResizeHorizontal,
                Some(_) => egui::CursorIcon::ResizeVertical,
                None => egui::CursorIcon::Default,
            },
        }
    };
    if resp.hovered() {
        ui.ctx().set_cursor_icon(cursor);
    }
    if app.session.tool.dragging() {
        ui.ctx().request_repaint();
    }
}

/// Snap the start of a finger drag to the closest visible control. Retain its offset
/// for the entire drag so pressing near a handle does not move the object on contact.
pub(super) fn touch_grip(app: &SlideApp, xf: Xf, finger: egui::Pos2) -> Option<(egui::Pos2, bool)> {
    use deckcraft_engine::cmd::{points, table, xfrm_of};
    let d = app.session.active()?;
    let p = xf.to_slide(finger);
    let mut nearest = None;
    let mut distance = crate::phone_pointer::HANDLE_HIT;
    let mut offer = |point, rotation| {
        let at = xf.to_screen(point);
        let dist = at.distance(finger);
        if dist <= distance {
            distance = dist;
            nearest = Some((at, rotation));
        }
    };
    for id in &d.selection.shapes {
        let Some(sh) = d.shape(*id).filter(|sh| !sh.locked && !sh.hidden) else { continue };
        if app.session.tool.editing_points(d) == Some(*id) {
            for vertex in points::slide_vertices(&d.doc, &d.selection, sh).into_iter().flatten() {
                offer(vertex, false);
            }
            if let Some((path, index)) = app.session.tool.edit_vertex
                && let Some((hin, hout, _)) = points::slide_handles(&d.doc, &d.selection, sh, path, index)
            {
                for point in [hin, hout].into_iter().flatten() {
                    offer(point, false);
                }
            }
            continue;
        }
        let x = xfrm_of(&d.doc, &d.selection, sh);
        let (handles, rotation) = super::box_handles(&x);
        let center = xf.to_screen(x.center());
        // Keep the centre of small shapes usable for moving and editing text.
        // Only handles in the outer band capture the finger.
        let center_radius = (x.w.min(x.h) as f32 * xf.scale * 0.36).clamp(6.0, 22.0);
        if finger.distance(center) > center_radius {
            if sh.is_line() {
                offer(handles[0], false);
                offer(handles[4], false);
            } else {
                for h in handles {
                    offer(h, false);
                }
                if d.selection.text.is_none() {
                    offer(rotation, true);
                }
            }
        }
    }
    let tolerance = f64::from(crate::phone_pointer::HANDLE_HIT / xf.scale);
    if let Some(i) = app.session.guide_at(p, tolerance)
        && let Some(g) = d.doc.guides.get(i)
    {
        offer(if g.vertical { Point::new(g.pos, p.y) } else { Point::new(p.x, g.pos) }, false);
    }
    // Table layout can be expensive. Only examine the table under the finger.
    if let Some(Hit::TableRow { id, .. } | Hit::TableColumn { id, .. } | Hit::Shape { id, .. }) = app.session.hit_test(p, 4.0 / f64::from(xf.scale))
        && let Some(frame) = d.shape(id).filter(|s| !s.locked).and_then(|s| table::table_frame(d, s))
    {
        let local = frame.local(p);
        if let Some(border) = frame.border_at(local, tolerance) {
            let point = match border {
                table::TableBorder::Column(i) => Point::new(frame.cols.iter().take(i + 1).map(|w| w.max(0.0)).sum(), local.y.clamp(0.0, frame.height())),
                table::TableBorder::Row(i) => Point::new(local.x.clamp(0.0, frame.width()), frame.heights.iter().take(i + 1).map(|h| h.max(0.0)).sum()),
            };
            offer(frame.affine * point, false);
        }
    }
    nearest
}

/// Pressure from a touch or pen this frame (`0..=1`). A mouse reports none.
fn reported_pressure(ui: &Ui) -> Option<f32> {
    ui.input(|i| {
        i.events.iter().rev().find_map(|e| match e {
            egui::Event::Touch { force: Some(f), phase, .. }
                if matches!(phase, egui::TouchPhase::Start | egui::TouchPhase::Move) && f.is_finite() =>
            {
                Some(f.clamp(0.0, 1.0))
            }
            _ => None,
        })
    })
}

/// The resize cursor for `handle` of shape `id`: the handle's resize axis is computed in the
/// shape's own space and mapped through its transform, so a rotated or flipped shape shows the
/// diagonal that matches where the drag actually goes (#745). Without a transform the mapping
/// reduces to the classic NW/NE/E/SE/S/SW/W assignment.
pub(super) fn resize_cursor(session: &deckcraft_engine::Session, id: deckcraft_model::ShapeId, handle: u8) -> egui::CursorIcon {
    // The resize handles are drawn from the shape's effective box (a placeholder inherits it
    // from its layout), so the cursor follows the same one.
    let Some(d) = session.active() else { return egui::CursorIcon::Default };
    let Some(sh) = d.shape(id) else { return egui::CursorIcon::Default };
    let x = deckcraft_engine::cmd::xfrm_of(&d.doc, &d.selection, sh);
    // The resize axis in the shape's own coordinates, as (dx, dy) from the box centre toward
    // the handle. Corners resize along the diagonal, edge handles along their edge. The
    // direction is normalised - the diagonal at 45 degrees whatever the shape's proportions -
    // so a wide rectangle still shows a diagonal cursor on its corners.
    let (dx, dy): (f64, f64) = match handle {
        0 => (-1.0, -1.0),
        1 => (0.0, -1.0),
        2 => (1.0, -1.0),
        3 => (1.0, 0.0),
        4 => (1.0, 1.0),
        5 => (0.0, 1.0),
        6 => (-1.0, 1.0),
        _ => (-1.0, 0.0),
    };
    // Map through the linear part of the transform (rotation, flips): two points along the
    // axis, the difference is the slide-space direction.
    let centre = Point::new(x.x + x.w / 2.0, x.y + x.h / 2.0);
    let a = x.affine();
    let p0 = a * centre;
    let p1 = a * Point::new(centre.x + dx, centre.y + dy);
    let v = p1 - p0;
    if !v.x.is_finite() || !v.y.is_finite() || (v.x.abs() < 1e-12 && v.y.abs() < 1e-12) {
        return egui::CursorIcon::Default;
    }
    // Angle in [0, 180): 0° = right (horizontal), 45° = down-right (NW-SE), 90° = down
    // (vertical), 135° = down-left (NE-SW). Pick the closest of the four.
    let mut deg = v.y.atan2(v.x).to_degrees();
    if deg < 0.0 {
        deg += 180.0;
    }
    if (22.5..67.5).contains(&deg) {
        egui::CursorIcon::ResizeNwSe
    } else if (67.5..112.5).contains(&deg) {
        egui::CursorIcon::ResizeVertical
    } else if (112.5..157.5).contains(&deg) {
        egui::CursorIcon::ResizeNeSw
    } else {
        egui::CursorIcon::ResizeHorizontal
    }
}


#[cfg(test)]
mod touch_grip_tests {
    use super::*;

    #[test]
    fn fingers_snap_in_screen_space_at_different_zoom_levels() {
        let mut app = SlideApp::new(deckcraft_engine::Session::with_new(), crate::Services::default());
        app.run("shape.insert", json!({"preset":"rect","rect":[100,100,200,120]})).unwrap();
        for scale in [1.0, 2.0] {
            let xf = Xf { origin: egui::pos2(8.0, 12.0), scale };
            let corner = xf.to_screen(Point::new(300.0, 220.0));
            let finger = corner + egui::vec2(14.0, 12.0);
            assert_eq!(touch_grip(&app, xf, finger), Some((corner, false)));
            assert!(touch_grip(&app, xf, corner + egui::vec2(30.0,30.0)).is_none());
        }
    }

    #[test]
    fn a_finger_near_a_table_border_starts_on_the_visible_line() {
        let mut app = SlideApp::new(deckcraft_engine::Session::with_new(), crate::Services::default());
        app.run("insert.table", json!({"rows":2,"cols":2,"rect":[100,50,650,340]})).unwrap();
        let xf = Xf { origin: egui::Pos2::ZERO, scale: 1.0 };
        let line = xf.to_screen(Point::new(180.0,390.0));
        assert_eq!(touch_grip(&app, xf, line - egui::vec2(0.0,20.0)), Some((line,false)));
    }
}
