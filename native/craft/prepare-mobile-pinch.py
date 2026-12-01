"""Idempotent mobile pinch overlays for pinned Pdf/Deck/GridCraft releases."""
from pathlib import Path
import sys

root, kind = Path(sys.argv[1]), sys.argv[2]
def edit(file, old, new):
    p = root / file
    s = p.read_text(encoding='utf-8')
    if new in s:
        return
    if s.count(old) != 1:
        raise SystemExit(f'Unexpected {kind} source: {file}: {old[:80]}')
    p.write_text(s.replace(old, new), encoding='utf-8')

if kind == 'pdf':
    edit('crates/ui-egui/src/canvas.rs',
         '    let now_scale = ui.input(|i| i.time);',
         '''    let now_scale = ui.input(|i| i.time);
    if cfg!(target_arch = "wasm32") {
        let id = ui.id().with("android_pdf_pinch");
        let active = ui.input(|i| i.multi_touch().is_some());
        let previous = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
        ui.data_mut(|d| d.insert_temp(id, active));
        if active || previous {
            view.last_scale = scale;
            view.sharp_hold_until = now_scale;
            // Hold even when both fingers pause. Release/cancel requests sharp
            // pixels immediately instead of adding the wheel's 350 ms debounce.
            return active;
        }
    }''')
    edit('crates/ui-egui/src/canvas.rs',
         'if !view.slow_pages.contains(&req.page) {',
         'if !view.slow_pages.contains(&req.page) && !(cfg!(target_arch = "wasm32") && ui.input(|i| i.multi_touch().is_some())) {')
elif kind == 'deck':
    edit('crates/ui-egui/src/app.rs',
         '''            let Some(d) = self.session.active() else { return };
            let width = ui.available_width().max(1.0) * self.ui.zoom.unwrap_or(1.0);''',
         '''            let touch = ui.input(|i| i.multi_touch());
            if let Some(touch) = touch {
                let delta = touch.zoom_delta;
                if delta.is_finite() && delta > 0.0 {
                    self.ui.zoom = Some((self.ui.zoom.unwrap_or(1.0) * delta).clamp(0.25, 4.0));
                }
            }
            let Some(d) = self.session.active() else { return };
            let width = ui.available_width().max(1.0) * self.ui.zoom.unwrap_or(1.0);''')
    edit('crates/ui-egui/src/app.rs',
         '            let mut budget = 1;',
         '''            // Cache raster width per document/slide, not per changing zoom.
            let key = ui.id().with(("reader_pinch_px", d.uid, d.selection.slide));
            let px = if touch.is_some() {
                ui.data(|data| data.get_temp::<u32>(key)).unwrap_or(px)
            } else { px };
            ui.data_mut(|data| data.insert_temp(key, px));
            let mut budget = 1;''')
    edit('crates/ui-egui/src/canvas.rs',
         '    let now = ui.input(|i| i.time);\n    let gifs = slide_gifs(app, now);',
         '''    let pinch_id = ui.id().with(("edit_pinch_px", doc_uid));
    let px = if cfg!(target_arch = "wasm32") && ui.input(|i| i.multi_touch().is_some()) {
        ui.data(|d| d.get_temp::<(u32, u32)>(pinch_id)).unwrap_or(px)
    } else { px };
    ui.data_mut(|d| d.insert_temp(pinch_id, px));
    let now = ui.input(|i| i.time);
    let gifs = slide_gifs(app, now);''')
    edit('crates/ui-egui/src/app.rs',
         '''                egui::ScrollArea::both().auto_shrink([false, false]).show(ui, |ui| {
                    ui.add(egui::Image::new((texture.id(), egui::vec2(width, height))));
                });''',
         '''                let viewport = ui.available_rect_before_wrap();
                let scroll_key = key.with("scroll");
                let previous = ui.data(|data| data.get_temp::<(f32, egui::Vec2)>(scroll_key));
                let mut offset = previous.map_or(egui::Vec2::ZERO, |(_, offset)| offset);
                if let (Some(touch), Some((old_width, _))) = (touch, previous) {
                    if old_width > 0.0 {
                        let anchor = touch.center_pos - viewport.min;
                        offset = ((offset + anchor) * (width / old_width) - anchor).max(egui::Vec2::ZERO);
                    }
                }
                let mut source = egui::scroll_area::ScrollSource::default();
                if touch.is_some() { source.drag = egui::scroll_area::DragScroll::Never; }
                let output = egui::ScrollArea::both().id_salt(scroll_key)
                    .scroll_source(source).scroll_offset(offset).auto_shrink([false, false]).show(ui, |ui| {
                        ui.add(egui::Image::new((texture.id(), egui::vec2(width, height))));
                    });
                ui.data_mut(|data| data.insert_temp(scroll_key, (width, output.state.offset())));
                ''')
elif kind == 'grid':
    edit('crates/ui-egui/src/grid/show.rs',
         '        if zoom_delta != 1.0 {',
         '''        if cfg!(target_arch = "wasm32") && ui.input(|i| i.multi_touch().is_some()) {
            // Touch is a continuous distance ratio, not a wheel notch. Keep the
            // fractional percentage so rounding cannot eat small finger moves.
            let id = ui.id().with(("android_grid_pinch", place));
            let previous = ui.data(|d| d.get_temp::<f32>(id)).unwrap_or(sh.zoom as f32);
            let desired = if zoom_delta.is_finite() && zoom_delta > 0.0 {
                (previous * zoom_delta).clamp(10.0, 400.0)
            } else { previous };
            ui.data_mut(|d| d.insert_temp(id, desired));
            let z = desired.round() as u16;
            let mut zooming = WheelZoom::at(app, place, sh.zoom, now);
            zooming.notches = 0.0;
            zooming.glide = (z != sh.zoom).then_some((z, sh.zoom));
            app.grid.wheel_zoom = Some(zooming);
        } else if zoom_delta != 1.0 {''')
    edit('crates/ui-egui/src/grid/show.rs',
         '    // A one-finger touch drag pans the sheet, the content following the finger; it doesn\'t select.',
         '''    if ui.input(|i| i.multi_touch().is_none()) {
        let id = ui.id().with(("android_grid_pinch", place));
        ui.data_mut(|d| d.remove_temp::<f32>(id));
    }
    // A one-finger touch drag pans the sheet, the content following the finger; it doesn't select.''')
    edit('crates/ui-egui/src/grid/show.rs',
         'let glides = app.ui.animations && ui.ctx().global_style().animation_time > 0.0 && !app.shots.in_flight();',
         'let glides = app.ui.animations && ui.ctx().global_style().animation_time > 0.0 && !app.shots.in_flight() && ui.input(|i| i.multi_touch().is_none());')
else:
    raise SystemExit('Expected pdf, deck or grid')
print(f'{kind} mobile pinch overlay applied')

if kind == 'deck':
    edit('crates/ui-egui/src/canvas/input.rs',
         '    if crate::eyedropper::canvas(app, ui, resp, xf) {',
         '''    if cfg!(target_arch = "wasm32") {
        let id = ui.scope_id().with("android_pinch_pointer");
        let previous = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
        let pinching = ui.input(|i| i.multi_touch().is_some());
        let blocked = pinching || (previous && ui.input(|i| i.any_touches()));
        ui.data_mut(|d| d.insert_temp(id, blocked));
        if pinching && !previous {
            // The first finger may have armed a drag before the second arrived.
            // A pinch must never dispatch object Drag/Up or its synthetic click.
            app.session.set_tool(app.session.tool.kind.clone());
        }
        if blocked || previous { return; }
    }
    if crate::eyedropper::canvas(app, ui, resp, xf) {''')
    edit('crates/ui-egui/src/canvas/input.rs',
         '    let delta = ctx.input(|i| i.rotation_delta());',
         '''    if cfg!(target_arch = "wasm32") && ctx.input(|i| i.any_touches()) { return; }
    let delta = ctx.input(|i| i.rotation_delta());''')
