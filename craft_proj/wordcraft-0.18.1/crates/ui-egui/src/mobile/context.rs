use super::{Group, Tab, tab_key};
use crate::WordApp;
use egui::{Button, Ui};
use serde_json::json;
use wordcraft_doc::{InlineObject, PartKind, Pos, StoryRef};
use wordcraft_engine::Selection;

fn tap(ui: &mut Ui, label: &str) -> bool {
    ui.add(Button::new(tl!(label)).min_size(egui::vec2(44.0, 44.0))).clicked()
}

fn run(app: &mut WordApp, id: &str, params: serde_json::Value) -> bool {
    match app.run(id, params) {
        Ok(_) => true,
        Err(message) => {
            app.status(message);
            false
        }
    }
}

fn part(app: &WordApp) -> Option<(u32, PartKind)> {
    let StoryRef::Part(id) = app.session.sel.focus.story else { return None };
    Some((id, app.session.doc.parts.get(&id)?.kind))
}

/// Find on demand, so long documents are not walked while a finger scrolls the page.
fn navigate_note(app: &mut WordApp, current: u32, direction: i32) {
    let mut refs = Vec::new();
    let stories = std::iter::once(StoryRef::Body).chain(
        app.session
            .doc
            .parts
            .iter()
            .filter(|(_, p)| matches!(p.kind, PartKind::TextBox | PartKind::Header | PartKind::Footer))
            .map(|(&id, _)| StoryRef::Part(id)),
    );
    for story in stories {
        for path in app.session.doc.para_paths(story) {
            let Some(p) = app.session.doc.para(story, &path) else { continue };
            for off in p.object_offsets() {
                if let Some(InlineObject::NoteRef { id, .. }) = p.object_at(off) {
                    refs.push((*id, Pos { story, path: path.clone(), off }));
                }
            }
        }
    }
    let Some(index) = refs.iter().position(|(id, _)| *id == current) else {
        let pos = app.session.doc.start_of(StoryRef::Body);
        run(app, "caret.set", json!({"pos":pos}));
        return;
    };
    let target = match direction {
        0 => refs[index].1.clone(),
        n => {
            let Some(&(id, _)) = index.checked_add_signed(n as isize).and_then(|i| refs.get(i)) else { return };
            if !app.session.doc.parts.contains_key(&id) {
                return;
            }
            app.session.doc.end_of(StoryRef::Part(id))
        }
    };
    run(app, "caret.set", json!({"pos":target}));
}

pub(super) fn phone_context_bar(app: &mut WordApp, ui: &mut Ui) {
    let Some((id, kind)) = part(app) else {
        if crate::objects::selected(app).is_some() {
            egui::Panel::bottom("word-phone-object").exact_size(48.0).show(ui, |ui| {
                egui::ScrollArea::horizontal().id_salt("word-object-actions").show(ui, |ui| {
                    ui.horizontal(|ui| {
                        object_actions(app, ui);
                    })
                });
            });
        }
        return;
    };
    let label = match kind {
        PartKind::Header => "Header",
        PartKind::Footer => "Footer",
        PartKind::Footnote => "Footnote",
        PartKind::Endnote => "Endnote",
        PartKind::TextBox => "Text Box",
        _ => return,
    };
    egui::Panel::bottom("word-phone-story").exact_size(48.0).show(ui, |ui| {
        egui::ScrollArea::horizontal().show(ui, |ui| {
            ui.horizontal(|ui| {
                ui.strong(tl!(label));
                match kind {
                    PartKind::Header | PartKind::Footer => {
                        if tap(ui, "Done") {
                            run(app, "insert.closeHeader", json!({}));
                        }
                        if tap(ui, "Page Number") {
                            run(app, "insert.pageNumber", json!({"position":"current"}));
                        }
                        if tap(ui, "Link to Previous") {
                            request_confirmation(app, "layout.linkToPrevious", tl!("Use the previous section’s content for this header or footer?").to_owned());
                        }
                        if tap(ui, if kind == PartKind::Header { "Remove Header" } else { "Remove Footer" }) {
                            let (cmd, message) = if kind == PartKind::Header { ("insert.removeHeader", "Remove all headers?") } else { ("insert.removeFooter", "Remove all footers?") };
                            request_confirmation(app,cmd,tl!(message).to_owned());
                        }
                        if tap(ui, "Clear") {
                            let detail = if kind == PartKind::Header {
                                "Clear this header on every page that uses it?"
                            } else {
                                "Clear this footer on every page that uses it?"
                            };
                            request_confirmation(app, "insert.clearActiveHeaderFooter", detail.to_owned());
                        }
                    }
                    PartKind::Footnote | PartKind::Endnote => {
                        if tap(ui, "Return to reference") {
                            navigate_note(app, id, 0);
                        }
                        if tap(ui, "Previous") {
                            navigate_note(app, id, -1);
                        }
                        if tap(ui, "Next") {
                            navigate_note(app, id, 1);
                        }
                    }
                    PartKind::TextBox => {
                        if tap(ui, "Select frame")
                            && let Some(at) = app.session.doc.text_box_anchor(id)
                        {
                            let end = Pos { off: at.off + wordcraft_doc::para::OBJ.len_utf8(), ..at.clone() };
                            run(app, "select.range", json!({"anchor":at,"focus":end}));
                        }
                    }
                    _ => {}
                }
            })
        });
    });
}

pub(super) fn request_confirmation(app: &mut WordApp, command: &'static str, detail: String) {
    app.dialog = Some(crate::dialogs::Dialog::PhoneConfirm {
        document: app.session.document_id(),
        revision: app.session.rev(),
        selection: app.session.sel.clone(),
        command,
        detail,
    });
}

/// Context checks that inspect fields can walk the story. Cache until the selection or content changes.
#[derive(Clone)]
struct FieldContext {
    rev: u64,
    sel: Selection,
    toc: bool,
    field: bool,
}

pub(super) fn management(app: &mut WordApp, ui: &mut Ui, group: Group, tab: &mut Tab) -> bool {
    if group == Group::Table {
        if let Some((path, _, _)) = app.session.sel.focus.path.cell() {
            if let Some(table) = app.session.doc.table(app.session.sel.focus.story, &path) {
                let armed = super::gesture_option(app,ui,"resize-table",false);
                let size = format!("{} × {}", table.rows.len(), table.grid.len());
                if ui.add(egui::Button::new(tl!("Resize Table")).min_size(egui::vec2(80.,44.)).selected(armed)).clicked() {
                    super::set_gesture_option(app,ui.ctx(),"resize-table",!armed);
                    *tab = Tab::Edit;
                }
                if tap(ui, "Delete Table") {
                    request_confirmation(app, "table.deleteTable", format!("{} ({size})", tl!("Delete Table")));
                }
                return true;
            }
        }
    }
    if group == Group::Insert
        && let Some((address, _, range)) = crate::dialogs::link_at_selection(&app.session)
    {
        ui.horizontal_wrapped(|ui| {
            if tap(ui, "Open Hyperlink") {
                crate::canvas::follow_link(app, address);
                *tab = Tab::Edit;
            }
            if tap(ui, "Remove Hyperlink") && run(app, "select.range", json!({"anchor":range.anchor,"focus":range.focus})) {
                run(app,"insert.removeLink",json!({}));
                *tab = Tab::Edit;
            }
            if tap(ui, "Edit Hyperlink") {
                run(app, "ui.dialog", json!({"name":"link"}));
                *tab = Tab::Edit;
            }
        });
        return true;
    }
    if group == Group::Review || (group == Group::Insert && app.session.math.is_some()) {
        let math = group == Group::Insert;
        let trigger = ui.add(Button::new(tl!(if math { "Structure Commands" } else { "Spelling Suggestions" })).min_size(egui::vec2(120.,44.)));
        if trigger.clicked() && !math {
            app.canvas.context_issue = app.session.run("review.suggestions", &json!({})).ok().filter(|v| !v.is_null());
        }
        egui::Popup::menu(&trigger).show(|ui| {
            ui.spacing_mut().interact_size.y = 44.;
            egui::ScrollArea::vertical().max_height(ui.ctx().content_rect().height()*0.52).show(ui,|ui| {
                if math {
                    for gallery in wordcraft_engine::math_gallery::STRUCTURES {
                        ui.collapsing(tl!(gallery.label), |ui| {
                            for (_, templates) in gallery.sections {
                                for template in *templates {
                                    if tap(ui,template.label) && run(app,"equation.insertStructure",json!({"id":template.id})) {
                                        ui.close(); *tab=Tab::Edit;
                                    }
                                }
                            }
                        });
                    }
                    crate::canvas::phone_equation_menu(app,ui);
                } else if app.canvas.context_issue.is_some() { crate::canvas::phone_spelling_menu(app,ui); } else { ui.label(tl!("No suggestions")); }
            });
        });
        return true;
    }
    if group == Group::Insert {
        ui.menu_button(tl!("Page Number"), |ui| {
            ui.spacing_mut().interact_size.y = 44.;
            for (pos,label) in [("top","Header"),("bottom","Footer")] {
                ui.label(tl!(label));
                ui.horizontal_wrapped(|ui| {
                    for (align,key) in [("left","Left"),("center","Center"),("right","Right")] {
                        if tap(ui,key) && run(app,"insert.pageNumber",json!({"position":pos,"align":align})) {
                            *tab=Tab::Edit; ui.close();
                        }
                    }
                });
            }
            if tap(ui,"Current Position") && run(app,"insert.pageNumber",json!({"position":"current"})) { *tab=Tab::Edit; ui.close(); }
        });
        return true;
    }
    if !matches!(group, Group::Home | Group::Layout) {
        return false;
    }
    let mut shown = false;
    if group == Group::Layout {
        let key = tab_key(app.session.document_id(), ui.ctx()).with("field-context");
        let cx =
            ui.data(|d| d.get_temp::<FieldContext>(key)).filter(|s| s.rev == app.session.rev() && s.sel == app.session.sel).unwrap_or_else(|| {
                let value = FieldContext {
                    rev: app.session.rev(),
                    sel: app.session.sel.clone(),
                    toc: wordcraft_engine::cmd::references::caret_in_toc(&app.session),
                    field: !wordcraft_engine::cmd::fields::selected(&app.session).is_empty(),
                };
                ui.data_mut(|d| d.insert_temp(key, value.clone()));
                value
            });
        if cx.toc {
            if tap(ui, "Update Table of Contents") {
                run(app, "references.updateToc", json!({}));
                *tab = Tab::Edit;
            }
            if tap(ui, "Remove Table of Contents") {
                request_confirmation(app, "references.removeToc", tl!("Remove Table of Contents").to_string());
            }
        }
        if cx.field {
            if tap(ui, "Update fields in this story") {
                run(app, "references.updateFields", json!({}));
                *tab = Tab::Edit;
            }
            if tap(ui, "Toggle Field Codes") { run(app,"fields.toggleCode",json!({})); *tab=Tab::Edit; }
            if tap(ui, "Edit Field…") {
                run(app, "fields.setCode", json!({}));
                *tab = Tab::Edit;
            }
        }
        shown |= cx.toc || cx.field;
    }
    if group == Group::Home && crate::objects::selected(app).is_some() {
        ui.horizontal_wrapped(|ui| {
            if object_actions(app, ui) {
                *tab = Tab::Edit;
            }
        });
        shown = true;
    }
    shown
}

/// Returns true when the sheet should close to reveal the picture picker or property editor.
fn object_actions(app: &mut WordApp, ui: &mut Ui) -> bool {
    if crate::ribbon::has_picture_selected(&app.session) {
        for (label, cmd) in [("Change Picture", "ui.changePicture"), ("Size", "picture.size"), ("Reset Picture", "picture.reset")] {
            if tap(ui, label) {
                return run(app, cmd, json!({}));
            }
        }
    }
    for (cmd, label) in [("arrange.raiseOne","Bring Forward"), ("arrange.lowerOne","Send Backward")] {
        if ui.add_enabled(crate::widgets::enabled(app,cmd), Button::new(tl!(label)).min_size(egui::vec2(44.,44.))).clicked() {
            run(app,cmd,json!({}));
        }
    }
    if tap(ui, "Alt Text") {
        return run(app, "view.altTextPane", json!({"value":true}));
    }
    if tap(ui, "Delete") {
        request_confirmation(app, "text.delete", tl!("Delete selected object?").to_string());
    }
    false
}
