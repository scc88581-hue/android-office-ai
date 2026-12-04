//! Touch layout for the presentation editor.
use crate::locale::tr;
use crate::{SlideApp, backstage, canvas, ribbon, theme};
use egui::{Button, Rect, Sense, Ui, pos2, vec2};
use serde_json::json;
mod tools;
mod details;
#[path = "../../../../mobile_viewport.rs"]
mod viewport;
pub(crate) use tools::Category;

#[derive(Clone, Copy, Default, PartialEq, Eq)]
pub(crate) enum Page {
    #[default]
    Canvas,
    File,
    Slides,
    Tools,
    Ribbon,
    Shapes,
    Transitions,
    Gallery,
    Settings,
}

pub(crate) fn narrow(ctx: &egui::Context) -> bool {
    let width = ctx.content_rect().width();
    width <= 600.0 || (width <= 960.0 && ctx.input(|i| i.has_touch_screen()) && viewport::layout_height(ctx) <= 520.0)
}

fn button(ui: &mut Ui, width: f32, label: &str, selected: bool, enabled: bool) -> bool {
    ui.add_enabled(enabled, Button::new(label).selected(selected).min_size(vec2(width.max(1.0), 44.0))).clicked()
}

fn canvas_page(app: &mut SlideApp, ui: &Ui) {
    app.live_tools = false;
    app.close_backstage();
    app.ui.pane = None;
    app.phone_page = Page::Canvas;
    ui.memory_mut(|m| {
        if let Some(id) = m.focused() {
            m.surrender_focus(id);
        }
    });
}

fn return_key(app: &SlideApp) -> egui::Id {
    egui::Id::unique(("deck-return-to-slide", app.session.active().map(|d| d.uid)))
}

pub(crate) fn request_return(app: &SlideApp, ctx: &egui::Context) -> bool {
    use crate::state::ViewMode;
    let master = app.session.active().is_some_and(|d| d.selection.target != crate::Target::Slides);
    if !master && matches!(app.ui.view, ViewMode::Normal | ViewMode::Reading) { return false; }
    ctx.memory_mut(|m| { if let Some(focus) = m.focused() { m.surrender_focus(focus); } });
    ctx.data_mut(|m| m.insert_temp(return_key(app), true));
    ctx.request_repaint();
    true
}

fn leave_special_view(app: &mut SlideApp) {
    if app.session.active().is_some_and(|d| d.selection.target != crate::Target::Slides) {
        let _ = app.run("view.closeMaster", json!({}));
    }
    let _ = app.run("view.normal", json!({}));
    app.phone_page = Page::Canvas;
    app.live_tools = false;
}

pub(crate) fn show(app: &mut SlideApp, ui: &mut Ui) {
    if app.ui.notes && let Some(bottom) = app.phone_visible_height {
        let mut rect = ui.available_rect_before_wrap();
        if bottom > rect.top() + 44.0 && bottom < rect.bottom() {
            rect.max.y = bottom;
            let mut visible = ui.new_child(egui::UiBuilder::new().max_rect(rect));
            visible.set_clip_rect(rect.intersect(ui.clip_rect()));
            show_content(app, &mut visible);
            return;
        }
    }
    show_content(app, ui);
}

fn show_content(app: &mut SlideApp, ui: &mut Ui) {
    let (index, count, editing) = app.session.active().map_or((0, 0, false), |d| (d.selection.slide, d.doc.slides.len(), d.selection.text.is_some()));
    if let Some(b) = &app.backstage {
        if !matches!(b.page, backstage::Page::Home | backstage::Page::Open | backstage::Page::New) {
            backstage::show(app, ui);
            return;
        }
        app.phone_page = Page::File;
    }
    mobile_style(ui);
    let has_doc = app.session.active().is_some();
    use crate::state::ViewMode;
    let master = app.session.active().is_some_and(|d| d.selection.target != crate::Target::Slides);
    let special = match app.ui.view {
        ViewMode::Sorter => Some("Slide sorter"),
        ViewMode::Outline => Some("Outline"),
        ViewMode::NotesPage => Some("Speaker notes"),
        _ if master => Some("Master"),
        _ => None,
    };
    if let Some(en) = special {
        ui.horizontal(|ui| {
            if button(ui, 80.0, tr("Back to slide"), false, true) {
                request_return(app, ui.ctx());
            }
            ui.heading(tr(en));
        });
        if matches!(app.ui.view, ViewMode::Sorter | ViewMode::Outline) {
            details::slide_actions(app, ui);
        } else if master {
            details::master_actions(app, ui);
        }
        // Draw a last frame after losing focus: outline and notes commit their
        // drafts there. Changing the view before that frame discards the edit.
        match app.ui.view {
            ViewMode::Sorter => crate::sorter::show(app, ui),
            ViewMode::NotesPage => crate::sorter::notes_page(app, ui),
            ViewMode::Outline => crate::sorter::phone_outline(app, ui),
            _ => {}
        }
        let return_now = ui.data_mut(|m| m.remove_temp::<bool>(return_key(app))).unwrap_or(false);
        if return_now { leave_special_view(app); }
        if return_now || !master { return; }
    }
    tools::dock(app, ui, index, count, editing);
    // Select mode is about acting on what was picked, so the picked object's moves sit right under
    // the slide instead of a trip through the tool catalogue.
    if has_doc && app.phone_page == Page::Canvas && app.ui.pane.is_none()
        && app.session.tool.objects_only
        && app.session.active().is_some_and(|d| !d.selection.shapes.is_empty() && d.selection.text.is_none())
    {
        selection_actions(app, ui);
    }
    if let Some((msg, when)) = &app.status
        && crate::now_ms() - when < 3500.0
    {
        ui.label(tr(msg));
    }
    if app.live_tools && app.phone_page == Page::Canvas && app.ui.pane.is_none() {
        egui::Panel::bottom("phone-live-tools").exact_size(52.0).resizable(false).show(ui, |ui| tools::live(app, ui));
    }
    if count > 1 && app.phone_page == Page::Canvas && app.ui.pane.is_none() && !editing {
        egui::Panel::bottom("phone-filmstrip").exact_size(72.0).resizable(false).show(ui, |ui| filmstrip(app, ui));
    }
    if app.phone_page != Page::Canvas || app.ui.pane.is_some() {
        let height = ui.available_height().max(1.0);
        egui::Panel::bottom("phone-sheet")
            .resizable(true)
            .default_size((height * 0.5).min(370.0))
            .size_range((height * 0.30).min(150.0)..=(height * 0.76).min(580.0))
            .frame(sheet_frame(ui))
            .show(ui, |ui| {
                // No title row: the bottom tile that opened the sheet closes it on a second tap.
                let previous_tool = app.session.tool.kind.clone();
                let was_typing = app.session.active().is_some_and(|d| d.selection.text.is_some());
                panel_content(app, ui, has_doc);
                if app.session.tool.kind != previous_tool || (!was_typing && app.session.active().is_some_and(|d| d.selection.text.is_some())) {
                    canvas_page(app, ui);
                }
            });
    }
    if app.ui.notes && has_doc { crate::status::notes_pane(app, ui); }
    let mut rect = ui.available_rect_before_wrap();
    if app.session.active().is_some_and(|d| d.selection.text.is_some())
        && let Some(height) = app.phone_visible_height
        && height > rect.top() + 44.0
        && height < rect.bottom() - 80.0
    {
        rect.max.y = height;
    }
    let mut canvas_ui = ui.new_child(egui::UiBuilder::new().max_rect(rect));
    let live_canvas = (matches!(app.phone_page, Page::Canvas | Page::Ribbon | Page::Tools) || app.ui.pane.is_some()) && app.dialog.is_none();
    canvas_ui.visuals_mut().disabled_alpha = 1.0;
    canvas_ui.add_enabled_ui(live_canvas, |ui| canvas::show(app, ui));
    // A picked shape is usually under the finger, so its arrows sit in the slide's free corner.
    let picked = app.session.active().is_some_and(|d| !d.selection.shapes.is_empty() && d.selection.text.is_none());
    if picked && live_canvas && rect.height() >= 150.0 && ribbon::enabled(app, "arrange.nudge") {
        let ctx = ui.ctx().clone();
        move_pad(app, &ctx, rect);
    }
}

/// Four small translucent arrows in the slide's left corner: they nudge the selection by six
/// points a tap, so a shape can be placed without the drag hiding it under the finger.
fn move_pad(app: &mut SlideApp, ctx: &egui::Context, bounds: Rect) {
    let arrow_size = vec2(40.0, 36.0);
    let mut nudge = None;
    egui::Area::new(egui::Id::unique("deck-move-pad"))
        .order(egui::Order::Middle)
        .movable(false)
        .fade_in(false)
        .pivot(egui::Align2::LEFT_BOTTOM)
        .fixed_pos(pos2(bounds.left() + 8.0, bounds.bottom() - 8.0))
        .show(ctx, |ui| {
            let fill = if ui.visuals().dark_mode { egui::Color32::from_rgb(28, 29, 32) } else { egui::Color32::WHITE }
                .gamma_multiply(0.85);
            egui::Frame::NONE
                .fill(fill)
                .stroke(egui::Stroke::new(1.0, ui.visuals().widgets.noninteractive.bg_stroke.color.gamma_multiply(0.6)))
                .corner_radius(10)
                .inner_margin(4)
                .show(ui, |ui| {
                    ui.spacing_mut().item_spacing = vec2(2.0, 2.0);
                    let arrow = |ui: &mut Ui, label: &str| ui.add_sized(arrow_size, Button::new(label)).clicked();
                    ui.horizontal(|ui| {
                        ui.add_space(arrow_size.x + 2.0);
                        if arrow(ui, "↑") {
                            nudge = Some((0.0, -6.0));
                        }
                    });
                    ui.horizontal(|ui| {
                        for (label, dx, dy) in [("←", -6.0, 0.0), ("↓", 0.0, 6.0), ("→", 6.0, 0.0)] {
                            if arrow(ui, label) {
                                nudge = Some((dx, dy));
                            }
                        }
                    });
                });
        });
    if let Some((dx, dy)) = nudge {
        let _ = app.run("arrange.nudge", json!({"dx": dx, "dy": dy}));
    }
}

/// The bar under a select-mode object selection: clipboard, delete, text weight and stacking order.
fn selection_actions(app: &mut SlideApp, ui: &mut Ui) {
    let state = ribbon::fmt_state(app);
    egui::Panel::bottom("deck-selection-actions").exact_size(56.0).resizable(false).show(ui, |ui| {
        egui::ScrollArea::horizontal().id_salt("deck-selection-actions").show(ui, |ui| {
            ui.horizontal(|ui| {
                if tools::editable_shape(app).is_some() && button(ui, 84., tr("Edit text"), false, true) {
                    tools::action(app,ui,"text.edit");
                }
                for (id, en) in [
                    ("edit.cut", "Cut"),
                    ("edit.copy", "Copy"),
                    ("edit.paste", "Paste"),
                    ("edit.duplicate", "Duplicate"),
                    ("edit.delete", "Delete"),
                    ("format.bold", "Bold"),
                    ("format.italic", "Italic"),
                    ("format.underline", "Underline"),
                    ("arrange.bringToFront", "To front"),
                    ("arrange.sendToBack", "To back"),
                    ("arrange.group", "Group"),
                    ("arrange.ungroup", "Ungroup"),
                ] {
                    let active = match id {
                        "format.bold" => state["bold"] == true,
                        "format.italic" => state["italic"] == true,
                        "format.underline" => state["underline"] == true,
                        _ => false,
                    };
                    let enabled = ribbon::enabled(app, id);
                    if ui.add_enabled(enabled, Button::new(tr(en)).selected(active).min_size(egui::vec2(44.0, 44.0))).clicked() {
                        tools::action(app, ui, id);
                    }
                }
            });
        });
    });
}

fn panel_content(app: &mut SlideApp, ui: &mut Ui, has_doc: bool) {
    if let Some(pane) = app.ui.pane.clone() {
        if button(ui, 76.0, tr("Done"), false, true) { app.ui.pane = None; return; }
        if pane == "comments" {
            ui.horizontal_wrapped(|ui| {
                for (id, label) in [("comment.prev", "Previous comment"), ("comment.next", "Next comment")] {
                    if button(ui, 100.0, tr(label), false, ribbon::enabled(app, id)) {
                        ribbon::navigate_comment(app, id);
                    }
                }
            });
        }
        if pane == "animation" {
            tools::animation_list(app, ui);
            return;
        }
        egui::ScrollArea::both().id_salt(("phone-property-pane", &pane)).show(ui, |ui| crate::panels::body(app, ui, &pane));
        return;
    }
    match app.phone_page {
        Page::Shapes | Page::Transitions => tools::gallery(app, ui),
        Page::Gallery => tools::option_gallery(app, ui),
        Page::Tools => tools::panel(app, ui),
        Page::Ribbon => {
            egui::ScrollArea::vertical().id_salt("phone-full-ribbon").show(ui, |ui| ribbon::phone_tools(app, ui));
        }
        Page::Slides => slides(app, ui),
        page => {
            egui::ScrollArea::vertical().id_salt(("phone-sheet", page as u8)).show(ui, |ui| match page {
                Page::File => {
                    // Save writes the file that was opened, as File ▸ Save does on the desktop;
                    // the copy below is the Save As people use to export a PPTX elsewhere.
                    for (action, name) in [
                        tr("Open presentation"),
                        tr("New presentation"),
                        tr("Save"),
                        tr("Save a copy (PPTX)"),
                    ]
                    .into_iter()
                    .enumerate()
                    {
                        if button(ui, ui.available_width(), name, false, action < 2 || has_doc) {
                            canvas_page(app, ui);
                            match action {
                                0 => app.pick_and_open(),
                                1 => {
                                    let _ = app.run("file.new", json!({}));
                                }
                                2 => app.save(),
                                _ => app.save_as_dialog("pptx"),
                            }
                        }
                    }
                    if app.session.documents().len() > 1 {
                        ui.separator();
                        let mut chosen = None;
                        for (index, d) in app.session.documents().iter().enumerate() {
                            if button(ui, ui.available_width(), &d.title(), app.session.active_index() == Some(index), true) {
                                chosen = Some(index);
                            }
                        }
                        if let Some(index) = chosen {
                            app.session.set_active(index);
                            canvas_page(app, ui);
                        }
                    }
                }
                Page::Settings => {
                    let mut dark = app.ui.brightness == theme::Brightness::Dark;
                    ui.spacing_mut().interact_size.y = 44.0;
                    if ui.checkbox(&mut dark, tr("Dark theme")).changed() {
                        let _ = app.run("view.dark", json!({"on":dark}));
                    }
                    ui.checkbox(&mut app.ui.gridlines, tr("Gridlines"));
                    let mut guides = app.ui.guides;
                    if ui.checkbox(&mut guides, tr("Guides")).changed() {
                        let _ = app.run("view.guides", json!({"on":guides}));
                    }
                    ui.checkbox(&mut app.ui.ruler, tr("Ruler"));
                    ui.separator();
                    ui.label(tr("Measurement units"));
                    ui.horizontal(|ui| {
                        ui.radio_value(&mut app.session.prefs.units, deckcraft_geom::Unit::Inches, tr("Inches"));
                        ui.radio_value(&mut app.session.prefs.units, deckcraft_geom::Unit::Centimeters, tr("Centimeters"));
                    });
                    ui.checkbox(&mut app.session.prefs.smart_guides, tr("Smart guides"));
                    ui.checkbox(&mut app.session.prefs.snap_to_grid, tr("Snap objects to grid"));
                    ui.checkbox(&mut app.session.prefs.smart_quotes, tr("Smart quotes"));
                    ui.checkbox(&mut app.session.prefs.autocorrect, tr("AutoCorrect"));
                    let author = ui.label(tr("Name for comments"));
                    ui.add(egui::TextEdit::singleline(&mut app.session.prefs.author).desired_width(ui.available_width())).labelled_by(author.id);

                    if button(ui, ui.available_width(), tr("Fit slide to screen"), app.ui.zoom.is_none(), true) {
                        let _ = app.run("view.fit", json!({}));
                        canvas_page(app, ui);
                    }
                }
                _ => {}
            });
        }
    }
}

fn filmstrip(app: &mut SlideApp, ui: &mut Ui) {
    let Some(d) = app.session.active() else { return };
    let doc = d.doc.clone();
    let selected = d.selection.slide;
    let key = ui.scope_id().with(("slide-reorder", d.uid));
    let mut budget = 3;
    let width = (45.0 * (doc.slide_size.width / doc.slide_size.height.max(1.0)) as f32).clamp(44.0, 110.0);
    let stride = width + ui.spacing().item_spacing.x;
    ui.horizontal(|ui| {
        let mode_id = key.with("reordering");
        let mut reorder = ui.data(|d| d.get_temp::<bool>(mode_id)).unwrap_or(false);
        let label = tr(if reorder { "Done" } else { "Order" });
        if button(ui, 44.0, label, reorder, true) {
            reorder = !reorder;
            ui.data_mut(|d| d.insert_temp(mode_id, reorder));
        }
        egui::ScrollArea::horizontal().show_viewport(ui, |ui, viewport| {
            // Skip off-screen thumbnails even in presentations with thousands of slides.
            ui.set_min_width((doc.slides.len() as f32 * stride - ui.spacing().item_spacing.x).max(0.0));
            let first = (viewport.left() / stride).floor().max(0.0) as usize;
            let end = ((viewport.right() / stride).ceil() as usize + 1).min(doc.slides.len());
            let origin = ui.min_rect().min;
            for index in first..end {
                let rect = Rect::from_min_size(origin + vec2(index as f32 * stride, 0.0), vec2(width, 62.0));
                let preview = Rect::from_min_size(rect.min, vec2(width, 45.0));
                let response = ui.interact(rect, key.with(index), if reorder { Sense::click_and_drag() } else { Sense::click() });
                if let Some(tex) =
                    app.textures.thumb(ui.ctx(), &doc, index, (width * ui.ctx().pixels_per_point()).round() as u32, app.ui.grayscale, &mut budget)
                {
                    ui.painter().image(tex.id(), preview, Rect::from_min_max(pos2(0., 0.), pos2(1., 1.)), egui::Color32::WHITE);
                }
                if index == selected {
                    ui.painter().rect_stroke(preview, 2., ui.visuals().selection.stroke, egui::StrokeKind::Inside);
                }
                ui.painter().text(rect.center_bottom(), egui::Align2::CENTER_BOTTOM, index + 1, egui::FontId::proportional(12.0), ui.visuals().text_color());
                if response.clicked() {
                    let _ = app.run("slide.go", json!({"index": index}));
                }
                if reorder && response.drag_started() {
                    ui.data_mut(|data| data.insert_temp(key, index));
                }
            }
            if ui.input(|i| i.pointer.any_released())
                && let Some(from) = ui.data_mut(|data| data.remove_temp::<usize>(key))
                && let Some(pos) = ui.input(|i| i.pointer.interact_pos())
                && ui.clip_rect().contains(pos)
            {
                let to = ((pos.x - origin.x) / stride).floor() as usize;
                if to < doc.slides.len() && to != from {
                    let _ = app.run("slide.move", json!({"from":from,"to":to}));
                }
            }
        });
    });
}

fn slides(app: &mut SlideApp, ui: &mut Ui) {
    let Some(d) = app.session.active() else { return };
    let doc = d.doc.clone();
    let current = d.selection.slide;
    ui.horizontal_wrapped(|ui| {
        if button(ui, 44.0, tr("Present from start"), false, !doc.slides.is_empty()) {
            tools::action(app, ui, "show.fromStart");
        }
        if button(ui, 44.0, tr("New slide"), false, true) {
            let _ = app.run("slide.new", json!({"at":current.saturating_add(1).min(doc.slides.len())}));
        }
    });
    let width = ((ui.available_width() - 12.0) / 2.0).max(1.0);
    let height = (width * (doc.slide_size.height / doc.slide_size.width.max(1.0)) as f32).clamp(44.0, 200.0);
    let mut budget = 4;
    egui::ScrollArea::vertical().show_rows(ui, height + 44.0, doc.slides.len().div_ceil(2), |ui, rows| {
        for row in rows {
            ui.horizontal(|ui| {
                for index in (row * 2..row * 2 + 2).take_while(|&i| i < doc.slides.len()) {
                    let (rect, _) = ui.allocate_exact_size(vec2(width, height + 44.0), Sense::hover());
                    let preview = Rect::from_min_size(rect.min, vec2(width, height));
                    if let Some(tex) =
                        app.textures.thumb(ui.ctx(), &doc, index, (width * ui.ctx().pixels_per_point()).round() as u32, app.ui.grayscale, &mut budget)
                    {
                        ui.painter().image(tex.id(), preview, Rect::from_min_max(pos2(0., 0.), pos2(1., 1.)), egui::Color32::WHITE);
                    }
                    if index == current {
                        ui.painter().rect_stroke(rect, 2., ui.visuals().selection.stroke, egui::StrokeKind::Inside);
                    }
                    let page = doc.slides[index].id.0;
                    let more = Rect::from_min_size(pos2(rect.right() - 44.0, preview.bottom()), vec2(44.0,44.0));
                    let footer = Rect::from_min_max(pos2(rect.left(), preview.bottom()),pos2(more.left(),rect.bottom()));
                    ui.painter().text(footer.center(), egui::Align2::CENTER_CENTER, index + 1, egui::FontId::proportional(15.), ui.visuals().text_color());
                    let thumbnail = ui.interact(preview, ui.scope_id().with(("thumb",page)), Sense::click());
                    let number = ui.interact(footer, ui.scope_id().with(("number",page)), Sense::click());
                    if thumbnail.clicked() || number.clicked() {
                        if app.run("slide.go", json!({"id":page})).is_ok() { canvas_page(app, ui); }
                    }
                    let menu = ui.push_id(("slide-actions",page), |ui| ui.put(more, Button::new("⋯"))).inner;
                    egui::Popup::menu(&menu).show(|ui| {
                        for (command,en) in [("show.fromCurrent","Present from here"),("slide.new","Insert slide after"),
                            ("slide.duplicate","Duplicate"),("slide.layout","Layout")] {
                            if button(ui, ui.available_width(), tr(en), false, true) {
                                if app.run("slide.go",json!({"id":page})).is_ok() {
                                    match command {
                                        "slide.new" => { let _ = app.run(command,json!({"at":index+1})); }
                                        "slide.duplicate" => { let _ = app.run(command,json!({"index":index})); }
                                        _ => tools::action(app,ui,command),
                                    }
                                }
                                ui.close();
                            }
                        }
                        ui.menu_button(tr("Delete slide…"), |ui| {
                            if button(ui, ui.available_width(), &format!("{} {}", tr("Delete slide"),index+1), false, true) {
                                let _ = app.run("slide.delete",json!({"ids":[page]}));
                                ui.close();
                            }
                        });
                    });
                }
            });
        }
    });
}

/// Only the canvas margin starts a page turn while editing. Fingers starting on the slide
/// remain available to select shapes, move them and place the text caret.
pub(crate) fn swipe(ctx: &egui::Context, key: egui::Id, area: Rect, excluded: Rect) -> (bool, Option<bool>) {
    let mut finger = ctx.data_mut(|d| d.get_temp::<(egui::TouchId, egui::Pos2)>(key));
    let mut handled = finger.is_some();
    let mut turn = None;
    ctx.input(|i| {
        for e in &i.events {
            if let egui::Event::Touch { id, phase, pos, .. } = e {
                match phase {
                    egui::TouchPhase::Start if finger.is_some() => {
                        finger = None;
                    }
                    egui::TouchPhase::Start if area.contains(*pos) && !excluded.contains(*pos) => {
                        finger = Some((*id, *pos));
                        handled = true;
                    }
                    egui::TouchPhase::End if finger.is_some_and(|(tracked, _)| tracked == *id) => {
                        if let Some((_, start)) = finger.take() {
                            turn = swipe_direction(*pos - start);
                        }
                    }
                    egui::TouchPhase::Cancel => {
                        finger = None;
                    }
                    _ => {}
                }
            }
        }
    });
    ctx.data_mut(|d| {
        if let Some(finger) = finger {
            d.insert_temp(key, finger);
        } else {
            d.remove::<(egui::TouchId, egui::Pos2)>(key);
        }
    });
    (handled, turn)
}

pub(super) fn swipe_direction(delta: egui::Vec2) -> Option<bool> {
    let distance = if delta.x.abs() > delta.y.abs() { delta.x } else { delta.y };
    (distance.abs() >= 44.0).then_some(distance < 0.0)
}

// Phone controls follow the PdfCraft compact panel's spacing and visual hierarchy.
fn mobile_style(ui: &mut Ui) {
    ui.spacing_mut().item_spacing = egui::vec2(8.0, 8.0);
    ui.spacing_mut().button_padding = egui::vec2(8.0, 8.0);
    ui.spacing_mut().interact_size.y = 44.0;
    let v = ui.visuals_mut();
    let dark = v.dark_mode;
    v.faint_bg_color = if dark { egui::Color32::from_rgb(42, 43, 46) } else { egui::Color32::from_rgb(246, 247, 249) };
    v.panel_fill = if dark { egui::Color32::from_rgb(32, 33, 36) } else { egui::Color32::WHITE };
    v.selection.bg_fill = if dark { egui::Color32::from_rgb(40, 59, 88) } else { egui::Color32::from_rgb(229, 238, 253) };
    v.selection.stroke = egui::Stroke::new(1.0, if dark { egui::Color32::from_rgb(154, 190, 247) } else { egui::Color32::from_rgb(27, 99, 224) });
    for widget in [&mut v.widgets.inactive, &mut v.widgets.hovered, &mut v.widgets.active] {
        widget.corner_radius = egui::CornerRadius::same(8);
        widget.bg_stroke = egui::Stroke::NONE;
    }
    v.widgets.inactive.weak_bg_fill = egui::Color32::TRANSPARENT;
}

/// A titled settings group on a phone. Desktop dialogs retain their compact sections.
pub(crate) fn group(ui: &mut Ui, title: &str, body: impl FnOnce(&mut Ui)) {
    if narrow(ui.ctx()) {
        egui::Frame::group(ui.style()).corner_radius(10).inner_margin(8).show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.strong(title);
            body(ui);
        });
    } else {
        ui.strong(title);
        body(ui);
    }
}

fn sheet_frame(ui: &Ui) -> egui::Frame {
    egui::Frame::NONE
        .fill(ui.visuals().panel_fill)
        .corner_radius(egui::CornerRadius { nw: 12, ne: 12, sw: 0, se: 0 })
        .inner_margin(egui::Margin::same(12))
        .stroke(egui::Stroke::new(1.0, ui.visuals().widgets.noninteractive.bg_stroke.color))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn phone_tool_groups_only_reference_real_commands() {
        for &(_, actions) in super::tools::GROUPS {
            for &(id, _, _) in actions {
                assert!(
                    crate::ribbon::known(id) || super::tools::phone_action(id),
                    "unknown phone tool command: {id}"
                );
            }
        }
    }

    #[test]
    fn phone_navigation_stays_below_the_slide_and_tools_open_in_a_sheet() {
        use egui_kittest::kittest::Queryable;
        let mut h = egui_kittest::Harness::builder().with_size(egui::vec2(390.0, 760.0)).build_ui_state(
            |ui, app: &mut SlideApp| {
                app.logic(ui.ctx());
                app.ui(ui);
            },
            SlideApp::new(deckcraft_engine::Session::with_new(), crate::Services::default()),
        );
        h.run_steps(4);
        assert!(h.get_by_label("Insert").rect().min.y > 600.0);
        assert!(h.get_by_label("Insert").rect().max.y <= 760.0, "bottom actions remain inside the viewport");
        assert!(h.get_by_label("Undo").rect().min.y > 650.0);
        h.get_by_label("Insert").click();
        h.run_steps(3);
        assert!(h.get_by_label("Text box").rect().min.y > 250.0);
        // The sheet has no title or close row: the tile that opened it closes it again. Its rail
        // also lists an "Insert" group, so take the tile in the dock at the bottom of the phone.
        let tile = h.query_all_by_label("Insert").find(|n| n.rect().min.y > 600.0).expect("the dock's Insert tile");
        tile.click();
        h.run_steps(3);
        assert!(h.state().phone_page == Page::Canvas);
    }

    #[test]
    fn text_format_controls_keep_the_slide_interactive() {
        use egui_kittest::kittest::Queryable;
        let mut h = egui_kittest::Harness::builder().with_size(vec2(390., 760.)).build_ui_state(
            |ui, app: &mut SlideApp| { app.logic(ui.ctx()); app.ui(ui); },
            SlideApp::new(deckcraft_engine::Session::with_new(), crate::Services::default()),
        );
        h.run_steps(4);
        let original_height = h.state().canvas_rect.unwrap().height();
        h.get_by_label("Text").click();
        h.run_steps(4);
        assert!(h.state().live_tools && h.state().phone_page == Page::Canvas);
        assert!(original_height - h.state().canvas_rect.unwrap().height() <= 64.0);
        assert!(h.get_by_label("Bold").rect().height() >= 44.);
        h.get_by_label("Text").click();
        h.run_steps(3);
        assert!(!h.state().live_tools);
    }

    #[test]
    fn page_turn_uses_the_main_axis_and_ignores_taps() {
        assert_eq!(swipe_direction(vec2(2., -68.)), Some(true));
        assert_eq!(swipe_direction(vec2(64., 4.)), Some(false));
        assert_eq!(swipe_direction(vec2(-8., 3.)), None);
    }
}

    #[test]
    fn tap_in_a_table_cell_starts_cell_editing_on_a_phone() {
        let mut session = deckcraft_engine::Session::with_new();
        session.execute("slide.new", &json!({"layout": "blank"})).unwrap();
        session.execute("insert.table", &json!({"rows": 2, "cols": 3, "rect": [100.0, 100.0, 300.0, 80.0]})).unwrap();
        let mut h = egui_kittest::Harness::builder().with_size(egui::vec2(390.0, 760.0)).build_ui_state(
            |ui, app: &mut SlideApp| { app.logic(ui.ctx()); app.ui(ui); },
            SlideApp::new(session, crate::Services::default()),
        );
        h.run_steps(4);
        let (pos, scale, page) = {
            let app = h.state();
            let r = app.slide_rect.expect("the slide is drawn");
            (r.min + egui::vec2(150.0, 130.0) * app.canvas_scale, app.canvas_scale, app.phone_page)
        };
        h.input_mut().events.push(egui::Event::PointerMoved(pos));
        h.run_steps(2);
        for pressed in [true, false] {
            h.input_mut().events.push(egui::Event::PointerButton { pos, button: egui::PointerButton::Primary, pressed, modifiers: egui::Modifiers::NONE });
            h.run_steps(2);
        }
        h.run_steps(2);
        let st = h.state().session.doc().unwrap();
        let sel = format!("{:?}", st.selection);
        assert!(st.selection.text.is_some(), "the tap did not enter a cell: canvas={} scale={scale} {sel}", page == Page::Canvas);
    }
