//! Narrow-window navigation. The sheet uses its own layout state so rotating a phone or
//! resizing a desktop window preserves the user's docked pane widths and visibility.
use crate::side_panels::Pane;
use crate::{LeftPanel, PdfCraftApp, QuickTool, RightPanel, panels};

#[derive(Default)]
pub(crate) struct Layout {
    pub active: bool,
    #[cfg(target_arch = "wasm32")]
    bars_hidden: bool,
    pub sheet: Option<Pane>,
    object_controls: bool,
    pub(crate) reply: Option<(pdfcraft_engine::DocId,u64,usize,usize,String)>,
    pub(crate) delete_request: Option<(pdfcraft_engine::DocId, u64, Vec<usize>)>,
    pub settings_section: Option<crate::dialogs::preferences::Section>,
    pub settings_filter: String,
}

impl Layout {
    pub fn resize(&mut self, width: f32) {
        self.active = cfg!(target_arch = "wasm32") || width <= 600.0;
        if !self.active {
            self.sheet = None;
        }
    }
}

#[cfg(target_arch = "wasm32")]
fn update_reading_bars(app: &mut PdfCraftApp, ctx: &egui::Context) -> bool {
    let view = app.active.and_then(|index| app.views.get(index));
    let reading = matches!(app.quick_tool, QuickTool::Hand | QuickTool::Select)
        && app.left != LeftPanel::Tool("form")
        && app.compact.sheet.is_none() && !app.all_tools_full && !app.modal_open()
        && !egui::Popup::is_any_open(ctx) && !ctx.text_edit_focused()
        && view.is_some_and(|view| view.content.draft.is_none() && !view.has_finished_touch_selection());
    let toggle = app.active.and_then(|i| app.views.get_mut(i)).is_some_and(|view| std::mem::take(&mut view.toggle_reading_bars));
    let layout = &mut app.compact;
    let hidden = reading && (layout.bars_hidden ^ toggle);
    if hidden != layout.bars_hidden {
        layout.bars_hidden = hidden;
        crate::android::post_parent(&serde_json::json!({"type":"pdfcraft:readingBars", "hidden":hidden}));
    }
    hidden
}

fn button(ui: &mut egui::Ui, label: &str, width: f32, enabled: bool, selected: bool) -> bool {
    ui.add_enabled_ui(enabled, |ui| ui.add_sized([width, 44.0], egui::Button::new(label).truncate().selected(selected))).inner.clicked()
}

fn selected_comment_controls(app: &mut PdfCraftApp, ui: &mut egui::Ui, page: usize, index: usize) {
    if button(ui, tl!("Properties"), 90.0, true, false) {
        app.open_comment_props(page, index);
        return;
    }
    let Some((i, id)) = app.active_ids() else { return };
    if !app.views[i].comments.also.is_empty() { return; } // The properties dialog handles mixed values.
    let Some(doc) = app.session.get(id) else { return };
    let Some(annotation) = doc.info.annotations.iter().find(|a| (a.page,a.index)==(page,index)) else { return };
    let replyable = !annotation.is_reply() && !doc.comment_props(page,index).is_some_and(|p| p.locked);
    if button(ui, tl!("Delete"), 64., doc.annotation_deletable(page,index), false) {
        app.apply_edit(pdfcraft_engine::Edit::DeleteAnnotation { page,index }); return;
    }
    if button(ui, tl!("Reply"), 60., replyable,false) {
        app.compact.reply = Some((id, doc.edit_generation(),page,index,String::new())); return;
    }
    let status = crate::icons::button(ui,"ellipsis",44.,false,tl!("Set status"));
    use pdfcraft_engine::ReviewState;
    let picked = egui::Popup::menu(&status).show(|ui| {
        for state in [ReviewState::Accepted,ReviewState::Completed,ReviewState::Cancelled,ReviewState::Rejected,ReviewState::None] {
            if button(ui,tl!(state.name()),140.,replyable,false) { ui.close(); return Some(state); }
        } None
    }).and_then(|r| r.inner);
    if let Some(state) = picked {
        app.apply_edit(pdfcraft_engine::Edit::SetAnnotationStatus { page,index,state,author:app.comment_prefs.author.clone() }); return;
    }
    let popup = crate::icons::button(ui, "sliders-horizontal", 44.0, false, tl!("Appearance"));
    let change = egui::Popup::menu(&popup).show(|ui| {
        let key = egui::Id::new("phone-comment-look");
        let target = (id.0, doc.edit_generation(), page, index);
        type Cached = ((u64, u64, usize, usize), pdfcraft_engine::CommentProps);
        let cached = ui.data(|d| d.get_temp::<Cached>(key)).filter(|v| v.0 == target);
        let props = match cached {
            Some((_, props)) => props,
            None => {
                let Some(props) = doc.comment_props(page, index) else { return None };
                ui.data_mut(|d| d.insert_temp(key, (target, props.clone())));
                props
            }
        };
        let mut edited = props.clone();
        ui.add_enabled_ui(props.restylable && !props.locked, |ui| {
            ui.label(tl!("Colour"));
            if let Some(color) = crate::comments::swatch_grid(ui, props.color) {
                edited.color = Some(color);
            }
            ui.label(tl!("Opacity"));
            ui.horizontal_wrapped(|ui| {
                for percent in [10, 25, 50, 75, 100] {
                    let value = f64::from(percent) / 100.0;
                    if button(ui, &format!("{percent}%"), 48.0, true, (props.opacity-value).abs() < 0.001) {
                        edited.opacity = value;
                    }
                }
            });
            if let Some(width) = props.width {
                ui.label(tl!("Line thickness"));
                ui.horizontal_wrapped(|ui| {
                    for pt in [0.5, 1.0, 2.0, 3.0, 5.0] {
                        if button(ui, &format!("{pt}"), 44.0, true, (width-pt).abs() < 0.001) {
                            edited.width = Some(pt);
                        }
                    }
                });
            }
        });
        let mut edits = Vec::new();
        crate::comment_props::changes(&props, &edited, page, index, &props, &mut edits);
        if edits.is_empty() { None } else {
            ui.close();
            Some(pdfcraft_engine::Edit::Batch { label: "Change comment properties".into(), edits })
        }
    }).and_then(|result| result.inner);
    if let Some(edit) = change { app.apply_edit(edit); }
}

pub fn show(app: &mut PdfCraftApp, ui: &mut egui::Ui) {
    if let Some(mut draft) = app.compact.reply.take()
        && let Some(doc) = app.session.get(draft.0)
        && app.active_ids().is_some_and(|(_,id)|id==draft.0)
        && doc.edit_generation()==draft.1 && doc.allows_annotation()
        && let Some(annotation) = doc.info.annotations.iter().find(|a|(a.page,a.index)==(draft.2,draft.3)) {
        let mut post = false;
        let mut close = false;
        egui::Panel::bottom("phone-comment-reply").show(ui, |ui| {
            ui.label(format!("{} {} · {}",tl!("Page"),draft.2+1,annotation.contents.as_deref().unwrap_or("").chars().take(60).collect::<String>()));
            ui.add(crate::widgets::block(&mut draft.4).desired_rows(2).desired_width(f32::INFINITY).hint_text(tl!("Add a reply")));
            ui.horizontal(|ui| {
                close = button(ui,tl!("Cancel"),96.,true,false);
                post = button(ui,tl!("Post"),96.,!draft.4.trim().is_empty(),false);
            });
        });
        if post {
            close = app.apply_edit(pdfcraft_engine::Edit::ReplyToAnnotation {page:draft.2,index:draft.3,text:draft.4.trim().into(),author:app.comment_prefs.author.clone()});
        }
        if !close { app.compact.reply=Some(draft); }
        return;
    }
    if let Some((id, generation, pages)) = app.compact.delete_request.clone() {
        if app.active_ids().is_none_or(|(_,active)| active != id) || app.session.get(id).is_none_or(|doc| doc.edit_generation() != generation) {
            app.compact.delete_request = None;
        } else {
            let modal = egui::Modal::new(egui::Id::new("phone-delete-pages")).show(ui.ctx(), |ui| {
                ui.heading(tl!("Delete pages"));
                let labels = pages.iter().map(|p| (p + 1).to_string()).collect::<Vec<_>>().join(", ");
                egui::ScrollArea::vertical().max_height(120.).show(ui, |ui| ui.label(labels));
                ui.horizontal(|ui| {
                    if button(ui, tl!("Cancel"), 96., true, false) { app.compact.delete_request = None; }
                    if button(ui, tl!("Delete"), 96., true, false) {
                        app.compact.delete_request = None;
                        app.apply_confirmed_edit(pdfcraft_engine::Edit::DeletePages { pages });
                    }
                });
            });
            if modal.should_close() { app.compact.delete_request = None; }
        }
    }
    #[cfg(target_arch = "wasm32")]
    if update_reading_bars(app, ui.ctx()) { return; }
    let document = app.active.is_some();
    let aim = if let QuickTool::Measure(t)=app.quick_tool {t.crosshair() && app.compact.sheet.is_none() && !app.all_tools_full} else {false};
    egui::Panel::bottom("compact-navigation").resizable(false).exact_size(if aim {90.} else {50.}).show(ui, |ui| {
        if aim {
            crate::measure_ui::aim_bar(app,ui);
            return;
        }
        ui.horizontal(|ui| {
            // Host menu slot (see host.html #menu-btn); keeps the mobile buttons clear of it.
            ui.add_space(56.0);
            if app.active.is_some_and(|i| app.views[i].organize) && !app.all_tools_full {
                let (i,id) = app.active_ids().unwrap();
                let targets = app.views[i].target_pages();
                let editable = app.session.get(id).is_some_and(|d| d.allows_assembly());
                let can_delete = editable && app.session.get(id).is_some_and(|d| targets.len() < d.info.pages.len());
                if crate::icons::button(ui, "undo-2", 44., false, tl!("Undo")).clicked() { app.run_command("edit.undo"); }
                let actions = crate::icons::button(ui, "ellipsis", 44., false, tl!("Page options"));
                egui::Popup::menu(&actions).show(|ui| {
                    ui.spacing_mut().interact_size.y = 44.;
                    if ui.add_enabled(app.session.get(id).is_some_and(|d| d.allows_copying()), egui::Button::new(tl!("Export selected pages"))).clicked() {
                        app.views[i].pending_action = Some(crate::canvas::ViewAction::ExportSelectedPages);
                        ui.close();
                    }
                    for (label, degrees) in [("Rotate Counterclockwise",-90),("Rotate Clockwise",90)] {
                        if ui.add_enabled(editable, egui::Button::new(tl!(label))).clicked() {
                            app.apply_edit(pdfcraft_engine::Edit::RotatePages { pages: targets.clone(), degrees }); ui.close();
                        }
                    }
                    for (label, cut) in [("Copy",false),("Cut",true)] {
                        if ui.add_enabled(if cut { can_delete } else { app.session.get(id).is_some_and(|d| d.allows_copying()) }, egui::Button::new(tl!(label))).clicked() { app.copy_pages(cut); ui.close(); }
                    }
                    for (label,before) in [("Paste before",true),("Paste after",false)] {
                        if ui.add_enabled(editable && app.page_clipboard.is_some(),egui::Button::new(tl!(label))).clicked() { app.paste_pages_at(before); ui.close(); }
                    }
                    if ui.add_enabled(can_delete,egui::Button::new(tl!("Delete"))).clicked() {
                        app.apply_edit(pdfcraft_engine::Edit::DeletePages { pages: targets.clone() }); ui.close();
                    }
                });
                if button(ui, tl!("Page options"), ui.available_width(), true, app.compact.sheet == Some(Pane::Tools)) {
                    app.left = LeftPanel::Tool("organize");
                    app.compact.sheet = if app.compact.sheet == Some(Pane::Tools) { None } else { Some(Pane::Tools) };
                }
                return;
            }
            if document && app.left == LeftPanel::Tool("form") && app.compact.sheet.is_none() && !app.all_tools_full {
                let (index, id) = app.active_ids().unwrap();
                let selected = !app.form_preview && app.views[index].prepare.selected.is_some();
                let count = if selected { 5.0 } else if app.form_preview { 1.0 } else { 2.0 };
                let width = ((ui.available_width() - ui.spacing().item_spacing.x * (count - 1.0)) / count).max(1.0);
                if !app.form_preview && button(ui, tl!("Form fields"), width, true, false) {
                    app.compact.sheet = Some(Pane::Tools);
                }
                if selected {
                    if button(ui, tl!("Properties"), width, true, false) {
                        app.run_command("form.field.properties");
                    }
                    let editable = crate::android::editing() && app.session.get(id).is_some_and(|d| d.allows_modification());
                    let actions = crate::icons::button(ui,"ellipsis",width.min(44.),false,tl!("More options"));
                    egui::Popup::menu(&actions).show(|ui| {
                        let Some(anchor) = app.views[index].prepare.selected.clone() else {return};
                        let others = app.views[index].prepare.also.clone();
                        let extended=app.views[index].prepare.touch_extend;
                        if button(ui,tl!("Select multiple"),170.,editable,extended) {
                            app.views[index].prepare.touch_extend=!extended; ui.close();
                        }
                        if others.is_empty() {
                            if button(ui,tl!("Duplicate"),170.,editable,false) {
                                if let Some(doc) = app.session.get(id) {
                                    let previous = doc.form.iter().map(|f| f.obj).collect::<std::collections::HashSet<_>>();
                                    if app.apply_edit(pdfcraft_engine::Edit::CopyIndependentField {name:anchor.0,widget:anchor.1})
                                        && let Some(copy) = app.session.get(id).and_then(|d| d.form.iter().find(|f| !previous.contains(&f.obj))) {
                                        app.views[index].prepare.selected=Some((copy.name.clone(),0));
                                    }
                                }
                                ui.close();
                            }
                        } else {
                            use crate::prepare::Arrange;
                            for (label,op) in [("Align left",Arrange::AlignLeft),("Align right",Arrange::AlignRight),("Align top",Arrange::AlignTop),("Align bottom",Arrange::AlignBottom),("Same width",Arrange::SameWidth),("Same height",Arrange::SameHeight),("Same size",Arrange::SameSize)] {
                                if button(ui,tl!(label),170.,editable,false) {
                                    if let Some(edit)=app.session.get(id).and_then(|d| crate::prepare::arrange(&d.form,&anchor,&others,op)) { app.apply_edit(edit); }
                                    ui.close();
                                }
                            }
                        }
                    });
                    if button(ui, tl!("Delete"), width, editable, false)
                        && let Some(edit) = crate::prepare::delete_selected(&mut app.views[index])
                    {
                        app.apply_edit(edit);
                    }
                }
                if button(ui, tl!("Done"), width, true, false)
                    && let Some((_, id)) = app.active_ids()
                    && app.commit_typing_in(id)
                {
                    app.form_preview = false;
                    app.views[index].prepare.touch_extend = false;
                    app.left = LeftPanel::AllTools;
                    app.quick_tool = QuickTool::Select;
                }
                return;
            }
            if document && app.compact.sheet.is_none() && !app.all_tools_full && !matches!(app.quick_tool, QuickTool::Hand | QuickTool::Select) {
                let objects = app.quick_tool == QuickTool::EditText && app.active.is_some_and(|i| app.views[i].object_mode);


                for (icon, label, command) in [
                    ("undo-2", tl!("Undo"), "edit.undo"),
                    ("redo-2", tl!("Redo"), "edit.redo"),
                ] {
                    let enabled = pdfcraft_engine::commands::command(command).is_some_and(|spec| app.command_enabled(spec));
                    if ui.add_enabled_ui(enabled, |ui| crate::icons::button(ui, icon, 44.0, false, label)).inner.clicked() {
                        app.run_command(command);
                    }
                }
                let image = if objects { app.active_ids().and_then(|(i,id)| {
                    let (page,targets) = crate::object_ui::phone_targets(&app.views[i])?;
                    let [target] = targets.as_slice() else { return None };
                    if target.kind != pdfcraft_engine::ObjectKind::Image { return None; }
                    let doc = app.session.get(id)?;
                    let img = doc.page_images(page).get(target.index)?.clone();
                    Some((i,page,target.index,img,doc.allows_modification(),doc.allows_copying()))
                }) } else { None };
                if let Some((i,page,index,img,editable,copyable)) = image {
                    let id = app.views[i].id;
                    let generation = app.session.get(id).map(|d| d.edit_generation());
                    let key = ui.scope_id().with(("image-tools",id.0,generation,page,index));
                    let crop = ui.add_enabled(editable && !img.is_form,egui::Button::new(crate::icons::image("crop",20.,ui.visuals().text_color())).min_size(egui::vec2(44.,44.)));
                    if crop.on_hover_text(tl!("Crop")).clicked() {
                        let mut selection = crate::edit_text_ui::ImageSelection::at(page,index);
                        selection.crop = Some(crate::edit_text_ui::CropMode::new(img.visible_rect.unwrap_or(img.rect)));
                        app.views[i].objects = Default::default();
                        app.views[i].image_selection=Some(selection);
                        app.compact.object_controls=false;
                    }
                    ui.push_id(key,|ui| {
                        let more=crate::icons::button(ui,"image",44.,false,tl!("Image"));
                        egui::Popup::menu(&more).show(|ui| {
                            let rotation = (app.views[i].rotation + app.session.get(app.views[i].id).and_then(|d|d.info.pages.get(page)).map_or(0,|p|p.rotation)) % 360;
                            for (label,h) in [("Flip horizontal",true),("Flip vertical",false)] {
                                if button(ui,tl!(label),160.,editable,false) {
                                    app.apply_edit(pdfcraft_engine::Edit::EditPageImage {page,index,change:pdfcraft_engine::ImageEdit::Flip { horizontal:h ^ (rotation % 180 == 90) }}); ui.close();
                                }
                            }
                            if button(ui,tl!("Replace image"),160.,editable && !img.is_form,false) { app.replace_page_image_dialog(page,index); ui.close(); }
                            if button(ui,tl!("Save Image As…"),160.,copyable && !img.is_form,false) { app.save_page_image(page,index); ui.close(); }
                            if button(ui,tl!("Recognize text on this page"),180.,copyable,false) { app.recognize_text_on_page(page); ui.close(); }
                        });
                    });
                }
                if objects && let Some((i,id)) = app.active_ids() {
                    let target = crate::object_ui::phone_targets(&app.views[i]);
                    let more = ui.add_enabled(target.is_some(), egui::Button::new("⋯").min_size(egui::vec2(44.,44.)));
                    egui::Popup::menu(&more).show(|ui| {
                        if let Some((page,targets)) = target && let Some(doc) = app.session.get(id) {
                            crate::object_ui::object_actions(ui, &mut app.views[i], doc, page, &targets);
                            if ui.selectable_label(app.compact.object_controls, tl!("Move")).clicked() {
                                app.compact.object_controls = !app.compact.object_controls;
                                ui.close();
                            }
                        }
                    });
                }
                let width = ((ui.available_width()-ui.spacing().item_spacing.x)/2.).max(1.);
                if button(ui, tl!("Tools"), width, true, false) {
                    app.compact.sheet = Some(Pane::Tools);
                }
                if button(ui, tl!("Done"), width, true, false)
                    && let Some((_, id)) = app.active_ids()
                    && app.commit_typing_in(id)
                {
                    app.put_down_edit_text();
                    app.run_command("view.hand_tool");
                }
                return;
            }
            // Pages and Comments moved into the tools view's own rail, beside the tool categories,
            // so the bar carries only what the page itself needs.
            if let Some((i,id)) = app.active_ids() {
                let page = app.views[i].current;
                let key = ui.id().with(("page-actions",id.0));
                let trigger = ui.add_sized([64.,44.], egui::Button::new(format!("{} ⋯",page+1)));
                if trigger.clicked() && let Some(doc) = app.session.get(id) {
                    ui.data_mut(|d| d.insert_temp(key,(page,doc.edit_generation())));
                }
                egui::Popup::menu(&trigger).show(|ui| {
                    let Some((page,generation)) = ui.data(|d| d.get_temp::<(usize,u64)>(key)) else {return};
                    let Some(doc) = app.session.get(id).filter(|d| d.edit_generation()==generation) else {ui.close();return};
                    let Some(info) = doc.info.pages.get(page) else {ui.close();return};
                    let can_delete = doc.allows_assembly() && doc.info.pages.len()>1;
                    let can_paste = doc.allows_annotation() && app.comment_clipboard.is_some();
                    let at = info.view_to_user(info.width/2.,info.height/2.).map(f64::from);
                    ui.label(format!("{} {}",tl!("Page"),page+1));
                    if button(ui,tl!("Find"),200.,true,false) {
                        app.compact.sheet = None;
                        app.all_tools_full = false;
                        app.run_command("edit.find");
                        ui.close();
                    }
                    if button(ui,tl!("Document Properties"),200.,true,false) {
                        app.run_command("file.properties");
                        ui.close();
                    }
                    for (label,cw) in [("Rotate view counterclockwise",false),("Rotate view clockwise",true)] {
                        if button(ui,tl!(label),200.,true,false) { app.views[i].rotate_view(cw); ui.close(); }
                    }
                    if button(ui,tl!("Paste comments"),200.,can_paste,false) {
                        app.views[i].comments.paste_request=Some((page,at)); ui.close();
                    }

                    if button(ui,tl!("Delete page"),200.,can_delete,false) {
                        app.apply_edit(pdfcraft_engine::Edit::DeletePages {pages:vec![page]}); ui.close();
                    }
                });
            }
            let width = ((ui.available_width() - ui.spacing().item_spacing.x) / 2.0).max(1.0);
            if button(ui, "AI", width, document, false) {
                app.select_tool("ai");
            }
            if button(ui, tl!("Tools"), width, true, app.all_tools_full) {
                app.compact.sheet = None;
                if app.all_tools_full {
                    app.all_tools_full = false;
                } else {
                    app.expand_all_tools();
                    app.compact.sheet = None;
                }
            }

        });
    });
    // An Area has its own input/paint layer and reserves no space in the document viewport.
    let toolbar = egui::Id::unique("compact-text-style");
    let format = matches!(app.quick_tool, QuickTool::EditText | QuickTool::AddText) && panels::edit::has_text_target(app);
    let objects = app.compact.object_controls && app.quick_tool == QuickTool::EditText && app.active.is_some_and(|i| {
        let view = &app.views[i];
        view.object_mode && crate::object_ui::phone_targets(view).is_some()
    });
    let selected_link = app.active_ids().and_then(|(i,id)| {
        let v = &app.views[i];
        let doc = app.session.get(id)?;
        let permitted = doc.allows_modification() && v.links.selected_generation == Some(doc.edit_generation())
            && (app.quick_tool == QuickTool::Link || (v.object_mode && !v.phone_additive));
        v.links.selected.filter(|_| permitted)
    });
    let selected_comment = app.active_ids().and_then(|(i,id)| {
        let doc = app.session.get(id)?;
        if !crate::android::editing() || !doc.allows_annotation() || app.views[i].organize { return None; }
        app.views[i].comments.selected
    });
    if !app.all_tools_full && !app.modal_open() && (selected_comment.is_some() || selected_link.is_some() || format || objects || matches!(app.quick_tool, QuickTool::Comment(_))) {
        let bounds = ui.available_rect_before_wrap().shrink(6.0);
        let t = crate::theme::Tokens::get(ui.ctx());
        let max_width = if objects && !format { 4.0 * 44.0 + 3.0 * 3.0 } else { 600.0 };
        let width = (bounds.width() - 12.0).clamp(48.0, max_width);
        // Keep it reachable above the IME; object selection can use the free lower edge.
        let typing = app.active.is_some_and(|i| app.views[i].line_editor.is_some() || app.views[i].content.draft.is_some());
        let top = typing || app.compact.sheet.is_some();
        let (pivot, anchor) = if top && objects && !typing { (egui::Align2::LEFT_TOP, bounds.left_top()) }
            else if top { (egui::Align2::RIGHT_TOP, bounds.right_top()) }
            else if objects { (egui::Align2::LEFT_BOTTOM, bounds.left_bottom()) }
            else { (egui::Align2::RIGHT_BOTTOM, bounds.right_bottom()) };
        let area = egui::Area::new(toolbar).order(egui::Order::Foreground).movable(false).fade_in(false)
            .pivot(pivot).fixed_pos(anchor).constrain_to(bounds).show(ui.ctx(), |ui| {
                egui::Frame::NONE.fill(t.card).stroke(egui::Stroke::new(1.0, t.border))
                    .corner_radius(8).inner_margin(4).show(ui, |ui| {
                        ui.set_width(width);
                        ui.horizontal(|ui| {
                            if objects && !typing && let Some((i, id)) = app.active_ids() && let Some(doc) = app.session.get(id) {
                                crate::object_ui::phone_controls(ui, &mut app.views[i], doc);
                            }
                            if !format && objects && selected_link.is_none() && selected_comment.is_none() { return; }
                            egui::ScrollArea::horizontal().id_salt("format-strip")
                                .scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::AlwaysHidden)
                                .show(ui, |ui| ui.horizontal(|ui| {
                                if format && let Some(i) = app.active && app.views[i].content.draft.is_some() {
                                    let done = crate::icons::button(ui, "check", 44.0, false, tl!("Done adding text")).clicked();
                                    let cancel = crate::icons::button(ui, "x", 44.0, false, tl!("Discard this text (Esc)")).clicked();
                                    app.views[i].content.compact_text_actions = Some((done, cancel));
                                }
                                if let Some((page, index)) = selected_link {
                                    if button(ui, tl!("Link Properties"), 116.0, true, false) {
                                        app.open_link_props(page, None, Some(index));
                                    }
                                    if button(ui, tl!("Remove link"), 110.0, true, false)
                                        && app.apply_edit(pdfcraft_engine::Edit::DeleteLink { page, index })
                                        && let Some(i) = app.active {
                                        app.views[i].links.selected = None;
                                    }
                                }
                                if format {
                                    panels::edit::format_section(app, ui, &t, true);
                                    let detailed = app.active.is_some_and(|i| {
                                        let v = &app.views[i];
                                        v.line_editor.is_some() || v.content.draft.is_some() || v.content.selected.is_some()
                                    });
                                    if !detailed && let Some((i,id)) = app.active_ids()
                                        && crate::icons::button(ui, "pencil", 44.0, false, tl!("Edit text")).clicked()
                                        && let Some((page,targets)) = app.views[i].objects.selection()
                                        && let [target] = targets.as_slice()
                                        && let Some(key) = app.session.get(id).and_then(|d| d.text_blocks(page).get(target.index).map(pdfcraft_engine::BlockKey::of)) {
                                        app.views[i].objects = Default::default();
                                        app.views[i].pending_text_open = Some((page,key));
                                    }
                                    if detailed {
                                        let more = crate::icons::button(ui, "sliders-horizontal", 44.0, false, tl!("Format text"));
                                        egui::Popup::menu(&more).close_behavior(egui::PopupCloseBehavior::CloseOnClickOutside)
                                            .show(|ui| {
                                                ui.set_width((bounds.width() - 24.0).clamp(120.0, 360.0));
                                                egui::ScrollArea::vertical().max_height((bounds.height() * 0.58).max(80.0))
                                                    .show(ui, |ui| panels::edit::format_section(app, ui, &t, false));
                                            });
                                    }
                                }
                                if let Some((page, index)) = selected_comment {
                                    selected_comment_controls(app, ui, page, index);
                                } else if let QuickTool::Comment(tool) = app.quick_tool {
                                    ui.label(tl!("New comment"));
                                    let _ = crate::comments::quick_bar_controls(ui, tool, &mut app.comment_prefs);
                                }
                                }));
                        });
                    });
            });
        ui.ctx().data_mut(|d| d.insert_temp(toolbar, area.response.rect));
    } else {
        ui.ctx().data_mut(|d| d.remove::<egui::Rect>(toolbar));
    }
    if app.compact.sheet == Some(Pane::Tools) && app.left == LeftPanel::AllTools && !app.all_tools_full {
        app.expand_all_tools();
        app.compact.sheet = None;
    }
    let catalogue = app.all_tools_full;
    let Some(pane) = (if catalogue { Some(Pane::Tools) } else { app.compact.sheet }) else { return };
    if pane == Pane::Side && (!document || app.right.is_none()) {
        app.compact.sheet = None;
        return;
    }
    let height = ui.available_height().max(1.0);
    if pane == Pane::Tools && !catalogue && app.left == LeftPanel::Tool("measure") {
        crate::measure_ui::mobile_dialog(app, ui.ctx());
        return;
    }
    // Pages opens over the document. Tools stay a resizable sheet.
    let pages_sheet = pane == Pane::Side;
    let panel = if pages_sheet {
        egui::Panel::bottom("compact-pages").resizable(false).exact_size(height)
    } else if pane == Pane::Tools && !catalogue && app.left == LeftPanel::Tool("comment")
        && app.active.is_some_and(|i| app.views[i].mobile_modes) {
        egui::Panel::bottom("compact-comment-tools").resizable(true).default_size((height * 0.38).min(320.0)).size_range(height * 0.25..=height * 0.75)
    } else {
        egui::Panel::bottom("compact-sheet").resizable(true).default_size((height * 0.38).min(320.0)).size_range(height * 0.28..=height * 0.94)
    };
    panel.show(ui, |ui| {
        ui.spacing_mut().interact_size.y = 44.0;
        if catalogue {
            panels::all_tools_ui::show(app, ui);
            return;
        }
        let tool = app.quick_tool;
        match pane {
            Pane::Tools => {
                // Panel-local Close normally changes the docked preference. Consume it here.
                let docked = std::mem::replace(&mut app.left_open, true);
                panels::left_panel(app, ui);
                if app.left_open && app.left == LeftPanel::AllTools {
                    app.expand_all_tools();
                    app.compact.sheet = None;
                } else if !app.left_open || app.quick_tool != tool {
                    // A dialog opening does not close the sheet: the modal covers it, and the same
                    // tool is still there to tap when the dialog is dismissed.
                    app.compact.sheet = None;
                }
                app.left_open = docked;
            }
            Pane::Side => {
                ui.horizontal_wrapped(|ui| {
                    ui.menu_button(tl!("Navigation"), |ui| {
                        for (panel, name) in [
                            (RightPanel::Pages, "Pages"),
                            (RightPanel::Bookmarks, "Bookmarks"),
                            (RightPanel::Comments, "Comments"),
                            (RightPanel::Fields, "Form fields"),
                            (RightPanel::Layers, "Layers"),
                            (RightPanel::Attachments, "Attachments"),
                            (RightPanel::Signatures, "Signatures"),
                            (RightPanel::Tags, "Tags"),
                        ] {
                            if ui.button(tl!(name)).clicked() {
                                app.choose_right_panel(Some(panel));
                                ui.close();
                            }
                        }
                    });
                    if ui.button(tl!("Fit to width scrolling")).clicked() {
                        app.run_command("view.fit_width_scrolling");
                        app.compact.sheet = None;
                    }
                });
                panels::right_panel(app, ui);
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resizing_preserves_open_sheet_on_phone_and_restores_docked_layout_on_desktop() {
        let mut app = PdfCraftApp::new();
        app.left_open = false;
        app.compact.resize(390.0);
        app.select_tool("comment");
        app.compact.resize(360.0);
        assert_eq!(app.compact.sheet, Some(Pane::Tools));
        assert!(!app.left_open);
        app.compact.resize(900.0);
        assert!(!app.compact.active);
        assert_eq!(app.compact.sheet, None);
        assert!(!app.left_open);
    }
}

pub(crate) fn style_control_at(ctx: &egui::Context, pos: egui::Pos2) -> bool {
    ctx.data(|d| d.get_temp::<egui::Rect>(egui::Id::unique("compact-text-style")))
        .is_some_and(|r| r.contains(pos) || (egui::Popup::is_any_open(ctx) && ctx.layer_id_at(pos).is_some_and(|l| l.order == egui::Order::Foreground)))
}
