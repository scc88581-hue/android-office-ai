//! Touch controls for document-specific choices. All changes go through the command history.
use crate::{SlideApp, Target, locale::tr, ribbon};
use egui::Ui;
use serde_json::json;

pub(super) fn slide_actions(app: &mut SlideApp, ui: &mut Ui) {
    let Some(st) = app.session.active() else { return };
    let Some(slide) = st.current_slide() else { return };
    let index = st.selection.slide;
    let section = st.doc.section_of(slide.id).map(|i| (i, st.doc.sections[i].name.clone()));
    ui.menu_button(format!("{} {}  ⋯", tr("Slide"), index + 1), |ui| {
        ui.spacing_mut().interact_size.y = 44.;
        for (label, cmd) in [("Copy", "edit.copy"), ("Cut", "edit.cut"), ("Paste", "edit.paste")] {
            if ui.add_enabled(ribbon::enabled(app, cmd), egui::Button::new(tr(label))).clicked() {
                let _ = app.run(cmd, json!({"scope":"slides"}));
                ui.close();
            }
        }
        if ui.button(tr("Hide / unhide slide")).clicked() {
            let _ = app.run("slide.hide", json!({"index":index}));
            ui.close();
        }
        if let Some((si, name)) = &section {
            if ui.button(tr("Rename Section…")).clicked() {
                let mut dialog = crate::dialogs::Dialog::new("renameSection");
                dialog.params = json!({"index":si,"name":name});
                app.dialog = Some(dialog);
                ui.close();
            }
            if ui.button(tr("Remove Section")).clicked() {
                let _ = app.run("section.remove", json!({"index":si}));
                ui.close();
            }
        }
    });
}

pub(super) fn master_actions(app: &mut SlideApp, ui: &mut Ui) {
    let Some(st) = app.session.active() else { return };
    let target = st.selection.target;
    let doc = st.doc.clone();
    ui.horizontal_wrapped(|ui| {
        if matches!(target, Target::Master { .. } | Target::Layout { .. }) {
            ui.menu_button(tr("Layout"), |ui| {
                egui::ScrollArea::vertical().max_height(220.).show(ui, |ui| {
                    for (mi, master) in doc.masters.iter().enumerate() {
                        let name = if master.name.is_empty() { tr("Master") } else { &master.name };
                        if ui.selectable_label(target == (Target::Master { master: mi }), name).clicked() {
                            let _ = app.run("view.slideMaster", json!({"master":mi}));
                            ui.close();
                        }
                        for (li, layout) in master.layouts.iter().enumerate() {
                            if ui.selectable_label(target == (Target::Layout { master: mi, layout: li }), &layout.name).clicked() {
                                let _ = app.run("view.slideMaster", json!({"master":mi,"layout":li}));
                                ui.close();
                            }
                        }
                    }
                });
            });
            ui.menu_button(tr("Layout options"), |ui| {
                for (label, id) in [("Insert layout", "master.insertLayout"), ("Delete layout", "master.deleteLayout")] {
                    if ui.add_enabled(ribbon::enabled(app, id), egui::Button::new(tr(label))).clicked() {
                        let _ = app.run(id, json!({}));
                        ui.close();
                    }
                }
            });
            ui.menu_button(tr("Placeholder"), |ui| {
                for (label, kind) in
                    [("Content", "content"), ("Text", "text"), ("Picture", "picture"), ("Chart", "chart"), ("Table", "table"), ("Media", "media")]
                {
                    if ui.button(tr(label)).clicked() {
                        let _ = app.run("master.insertPlaceholder", json!({"kind":kind}));
                        ui.close();
                    }
                }
                let picked = app.session.active().is_some_and(|st| {
                    let shapes = st.selected_shapes();
                    !shapes.is_empty() && shapes.iter().all(|s| s.ph.is_some())
                });
                if ui.add_enabled(picked, egui::Button::new(tr("Remove placeholder"))).clicked() {
                    let _ = app.run("edit.delete", json!({}));
                    ui.close();
                }
            });
        } else {
            use deckcraft_model::PhType;
            let notes = target == Target::NotesMaster;
            let shapes = if notes { doc.notes_master.as_ref() } else { doc.handout_master.as_ref() };
            let cmd = if notes { "notes.placeholders" } else { "handout.placeholders" };
            ui.menu_button(tr("Placeholder"), |ui| {
                for (label, key, kind) in [
                    ("Header", "header", PhType::Header),
                    ("Footer", "footer", PhType::Footer),
                    ("Date", "date", PhType::Date),
                    ("Page number", "pageNumber", PhType::SlideNum),
                    ("Slide image", "slideImage", PhType::SlideImage),
                    ("Body", "body", PhType::Body),
                ] {
                    if !notes && matches!(kind, PhType::SlideImage | PhType::Body) {
                        continue;
                    }
                    let mut on = shapes.is_some_and(|m| m.shapes.iter().any(|s| s.ph_type() == Some(kind)));
                    if ui.checkbox(&mut on, tr(label)).changed() {
                        let _ = app.run(cmd, json!({(key):on}));
                        ui.close();
                    }
                }
            });
        }
    });
}

pub(super) fn advance_timing(app: &mut SlideApp, ui: &mut Ui) {
    let transition = app.session.active().and_then(|d| d.current_slide()).and_then(|s| s.transition.clone());
    let mut click = transition.as_ref().is_none_or(|t| t.advance_on_click);
    let after = transition.as_ref().and_then(|t| t.advance_after_ms);
    super::group(ui, tr("Advance slide"), |ui| {
        if ui.checkbox(&mut click, tr("On click")).changed() {
            let _ = app.run("transition.timing", json!({"onClick":click}));
        }
        let mut timed = after.is_some();
        if ui.checkbox(&mut timed, tr("After")).changed() {
            let _ = app.run("transition.timing", json!({"after":timed.then_some(after.unwrap_or(1000))}));
        }
        if let Some(ms) = after {
            let mut seconds = f64::from(ms) / 1000.;
            if ui.add(egui::DragValue::new(&mut seconds).range(0.0..=3600.0).suffix(" s").speed(0.1)).changed() {
                let _ = app.run("transition.timing", json!({"after":(seconds*1000.).round() as u32}));
            }
        }
    });
}

pub(super) fn merge_cells(app: &mut SlideApp, ui: &mut Ui) {
    let Some(st) = app.session.active() else { return };
    let selected = st.selection.cells;
    let selected_id = selected
        .map(|r| r.0)
        .or_else(|| st.selection.text.as_ref().filter(|t| t.cell.is_some()).map(|t| t.shape))
        .or_else(|| st.selection.shapes.first().copied());
    let Some((id, t)) = selected_id.and_then(|id| {
        st.shape(id).and_then(|s| match &s.kind {
            deckcraft_model::ShapeKind::Table(t) => Some((id, t)),
            _ => None,
        })
    }) else {
        ui.label(tr("Select a table"));
        return;
    };
    let (rows, cols) = (t.rows.len(), t.cols.len());
    if rows == 0 || cols == 0 {
        return;
    }
    let key = ui.scope_id().with(("merge-range", st.uid, st.selection.slide, id.0));
    let (r, c) = st.selection.text.as_ref().and_then(|t| t.cell).unwrap_or((0, 0));
    let (_, a, b) = selected.unwrap_or((id, (r, c), (r, c)));
    let mut bounds = ui.data(|m| m.get_temp::<[usize; 4]>(key)).unwrap_or([a.0 + 1, a.1 + 1, b.0 + 1, b.1 + 1]);
    for (pair, label) in [(0, "From"), (2, "To")] {
        super::group(ui, tr(label), |ui| {
            ui.horizontal_wrapped(|ui| {
                for (slot, label, max) in [(pair, "Row", rows), (pair + 1, "Column", cols)] {
                    bounds[slot] = bounds[slot].clamp(1, max);
                    ui.label(tr(label));
                    ui.add(egui::DragValue::new(&mut bounds[slot]).range(1..=max));
                }
            });
        });
    }
    ui.data_mut(|m| m.insert_temp(key, bounds));
    let [r1, c1, r2, c2] = bounds;
    if super::button(ui, ui.available_width(), tr("Merge cells"), false, r1 != r2 || c1 != c2)
        && app.run("table.merge", json!({"id":id.0,"from":[r1.min(r2)-1,c1.min(c2)-1],"to":[r1.max(r2)-1,c1.max(c2)-1]})).is_ok()
    {
        ui.data_mut(|m| m.remove::<[usize; 4]>(key));
        super::canvas_page(app, ui);
    }
}
