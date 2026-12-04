//! Phone editing dock and categorized touch panels. Changes use the same commands,
//! selection and undo history as the canvas and the advanced ribbon.
//!
//! Every command reachable from the desktop ribbon is collected in [`GROUPS`], organised by the
//! ribbon tab it lives on. This is the single source of truth for the phone tool sheet: the
//! category rail, the tool search and the live formatting strip all read from it. Commands
//! the phone cannot use (pen input, extra windows, master views, desktop file pickers) are left
//! out; commands that need a parameter are routed to an existing dialog in [`action`].
use crate::locale::tr;
use super::{Page, canvas_page};
use crate::{
    SlideApp,
    dialogs::Dialog,
    icons::{self, Icon},
    ribbon,
};
use egui::{Color32, Rect, Sense, Ui, pos2, vec2};
use serde_json::{Value, json};

#[derive(Clone, Copy, PartialEq, Eq, Default)]
pub(crate) enum Category {
    #[default]
    Insert,
    Text,
    Object,
    Slides,
    More,
}

/// Command ID, toolbar icon and catalog key.
type Action = (&'static str, Icon, &'static str);

/// Group catalog key and commands. The English name doubles as the desktop
/// ribbon tab name so the phone groups follow the same structure as the desktop ribbon.
pub(crate) const GROUPS: &[(&str, &[Action])] = &[
    (
        "Export",
        &[
            ("export.pdf", Icon::More, "PDF document (.pdf)"),
            ("export.png", Icon::More, "PNG images (current slide)"),
            ("export.pngAll", Icon::More, "PNG images (all slides)"),
            ("export.jpeg", Icon::More, "JPEG image (current slide)"),
            ("export.pptx", Icon::More, "PowerPoint Presentation (.pptx)"),
            ("export.outline", Icon::More, "Outline (.txt)"),
            ("export.gif", Icon::More, "Animated GIF (.gif)"),
            ("export.rtf", Icon::More, "Outline/RTF (.rtf)"),
        ],
    ),
    (
        "Font",
        &[
            ("format.bold", Icon::Bold, "Bold"),
            ("format.italic", Icon::Italic, "Italic"),
            ("format.underline", Icon::Underline, "Underline"),
            ("format.strikethrough", Icon::Strikethrough, "Strikethrough"),
            ("format.superscript", Icon::Superscript, "Superscript"),
            ("format.subscript", Icon::Subscript, "Subscript"),
            ("format.grow", Icon::FontGrow, "Larger"),
            ("format.shrink", Icon::FontShrink, "Smaller"),
            ("format.clear", Icon::ClearFormatting, "Clear formatting"),
            ("text.edit", Icon::TextBox, "Edit text"),
            ("format.fontDialog", Icon::Fonts, "Font…"),
            ("format.font", Icon::Fonts, "Font"),
            ("format.size", Icon::FontGrow, "Font size"),
            ("format.color", Icon::FontColor, "Font color"),
            ("format.highlight", Icon::Highlight, "Highlight"),
            ("format.case", Icon::ChangeCase, "Change case"),
            ("format.spacing", Icon::CharSpacing, "Character spacing"),
            ("format.textShadow", Icon::TextShadow, "Text shadow"),
        ],
    ),
    (
        "Paragraph",
        &[
            ("format.alignLeft", Icon::AlignLeft, "Align left"),
            ("format.alignCenter", Icon::AlignCenter, "Center"),
            ("format.alignRight", Icon::AlignRight, "Align right"),
            ("format.justify", Icon::Justify, "Justify"),
            ("format.bullets", Icon::Bullets, "Bullets"),
            ("format.numbering", Icon::Numbering, "Numbering"),
            ("format.indent", Icon::IncreaseIndent, "Increase indent"),
            ("format.outdent", Icon::DecreaseIndent, "Decrease indent"),
            ("format.lineSpacing", Icon::LineSpacing, "Line spacing"),
            ("format.anchor", Icon::AlignText, "Align text"),
            ("format.paragraphDialog", Icon::LineSpacing, "Paragraph…"),
            ("format.columns", Icon::Columns, "Columns"),
            ("format.direction", Icon::AlignText, "Text direction"),
        ],
    ),
    (
        "Edit",
        &[
            ("format.painter", Icon::FormatPainter, "Format painter"),
            ("edit.copy", Icon::Copy, "Copy"),
            ("edit.cut", Icon::Cut, "Cut"),
            ("edit.paste", Icon::Paste, "Paste"),
            ("edit.delete", Icon::DeleteSlide, "Delete"),
            ("edit.duplicate", Icon::DuplicateSlide, "Duplicate"),
            ("edit.undo", Icon::Undo, "Undo"),
            ("edit.redo", Icon::Redo, "Redo"),
            ("font.replace", Icon::Fonts, "Replace fonts"),
            ("font.rescan", Icon::Fonts, "Rescan fonts"),
            ("smartArt.fromText", Icon::ConvertSmartArt, "Convert to SmartArt"),
            ("format.painterApply", Icon::FormatPainter, "Apply formatting"),
            ("edit.pasteText", Icon::Paste, "Paste text only"),
        ],
    ),
    (
        "Quick",
        &[
            ("slide.new", Icon::NewSlide, "New slide"),
            ("slide.reset", Icon::ResetSlide, "Reset slide"),
            ("section.add", Icon::Section, "Add section"),
            ("section.removeAll", Icon::Section, "Remove sections"),
        ],
    ),
    (
        "Insert",
        &[
            ("insert.textBox", Icon::TextBox, "Text box"),
            ("app.insertPictureDialog", Icon::Picture, "Picture"),
            ("shape.insert", Icon::Shapes, "Shape"),
            ("insert.table", Icon::Table, "Table"),
            ("insert.chart", Icon::Chart, "Chart"),
            ("mobile.smartart", Icon::SmartArt, "SmartArt"),
            ("mobile.equation", Icon::Equation, "Equation"),
            ("mobile.symbol", Icon::Symbol, "Symbol"),
            ("design.headerFooter", Icon::HeaderFooter, "Header & Footer"),
            ("insert.slideNumber", Icon::SlideNumber, "Slide number"),
            ("insert.dateTime", Icon::DateTime, "Date & time"),
            ("insert.wordArt", Icon::WordArt, "WordArt"),
            ("insert.zoom", Icon::Zoom, "Slide zoom"),
            ("insert.hyperlink", Icon::Action, "Link"),
            ("app.insertVideoDialog", Icon::Video, "Video"),
            ("app.insertAudioDialog", Icon::Audio, "Audio"),
            ("insert.actionButton", Icon::Action, "Action button"),
            ("insert.photoAlbum", Icon::Picture, "Photo album"),
            ("insert.photoAlbumEdit", Icon::Picture, "Edit photo album"),
            ("slide.duplicate", Icon::DuplicateSlide, "Duplicate slide"),
            ("insert.icon", Icon::Icons, "Icons"),
        ],
    ),
    (
        "Slides",
        &[
            ("slide.new", Icon::NewSlide, "New slide"),
            ("slide.duplicate", Icon::DuplicateSlide, "Duplicate slide"),
            ("slide.hide", Icon::HideSlide, "Hide slide"),
            ("slide.delete", Icon::DeleteSlide, "Delete slide"),
            ("slide.reset", Icon::ResetSlide, "Reset slide"),
            ("section.add", Icon::Section, "Add section"),
            ("section.removeAll", Icon::Section, "Remove sections"),
            ("transition.set", Icon::EffectOptions, "Transition"),
            ("show.fromCurrent", Icon::PlayFromCurrent, "Present"),
            ("show.fromStart", Icon::PlayFromStart, "Play from start"),
            ("slide.layout", Icon::NewSlide, "Layout"),
        ],
    ),
    (
        "Design",
        &[
            ("design.colors", Icon::Colors, "Theme colors"),
            ("design.fonts", Icon::Fonts, "Theme fonts"),
            ("design.background", Icon::FormatBackground, "Format background"),
            ("design.slideSize", Icon::SlideSize, "Slide size"),
            // The desktop's Design tab browses theme files from here too; the phone has no tab.
            ("app.browseThemeDialog", Icon::Themes, "Browse for themes…"),
            ("design.theme", Icon::Themes, "Themes"),
            ("design.variant", Icon::Colors, "Variants"),
            ("design.effects", Icon::ShapeEffects, "Effects"),
        ],
    ),
    (
        "Transitions",
        &[
            ("transition.set", Icon::EffectOptions, "Transition"),
            ("transition.applyAll", Icon::ApplyToAll, "Apply to all"),
            ("transition.sound", Icon::Sound, "Sound"),
            ("transition.timing", Icon::Duration, "Timing"),
            ("transition.options", Icon::EffectOptions, "Effect options"),
        ],
    ),
    (
        "Animations",
        &[
            ("animation.preview", Icon::Preview, "Preview"),
            ("animation.timing", Icon::Duration, "Timing"),
            ("animation.painter", Icon::AnimationPainter, "Animation painter"),
            ("animation.add", Icon::Plus, "Add animation"),
            ("animation.set", Icon::EffectOptions, "Replace existing animations"),
            ("animation.options", Icon::EffectOptions, "Effect options"),
        ],
    ),
    (
        "Slide Show",
        &[
            ("show.fromStart", Icon::PlayFromStart, "Play from start"),
            ("show.fromCurrent", Icon::PlayFromCurrent, "Play from current"),
            ("show.setup", Icon::SetUpShow, "Set up show"),
            ("show.end", Icon::Stop, "End show"),
            ("view.reading", Icon::ViewReading, "Reading view"),
        ],
    ),
    (
        "Review",
        &[
            ("app.find", Icon::Search, "Find"),
            ("app.replace", Icon::Search, "Replace"),
            ("review.spelling", Icon::Spelling, "Spelling"),
            ("mobile.accessibility", Icon::Accessibility, "Check Accessibility"),
            ("review.thesaurusPane", Icon::Thesaurus, "Thesaurus"),
            ("comment.add", Icon::NewComment, "New comment"),
            ("comment.delete", Icon::ShowComments, "Comments"),
            ("comment.prev", Icon::PrevComment, "Previous comment"),
            ("comment.next", Icon::NextComment, "Next comment"),
            ("review.endCompare", Icon::Compare, "End review"),
            ("app.pasteSpecial", Icon::Paste, "Paste special"),
            ("review.accept", Icon::Check, "Revisions"),
        ],
    ),
    (
        "View",
        &[
            ("view.normal", Icon::ViewNormal, "Normal"),
            ("view.sorter", Icon::ViewSorter, "Slide sorter"),
            ("view.outline", Icon::ViewOutline, "Outline"),
            ("view.notes", Icon::ViewNotesPage, "Speaker notes"),
            ("view.notesPage", Icon::ViewNotesPage, "Notes page"),
            // The masters sit here rather than behind the desktop's View tab, which the phone has
            // no ribbon for.
            ("view.slideMaster", Icon::ViewOutline, "Slide master"),
            ("view.handoutMaster", Icon::ViewSorter, "Handout master"),
            ("view.notesMaster", Icon::ViewNotesPage, "Notes master"),
            ("view.fit", Icon::FitToWindow, "Fit slide"),
            ("view.zoom", Icon::ZoomGlass, "Zoom"),
            ("view.zoomDialog", Icon::ZoomGlass, "Zoom…"),
            ("view.zoomIn", Icon::Plus, "Zoom in"),
            ("view.zoomOut", Icon::Minus, "Zoom out"),
            ("view.gridlines", Icon::Gridlines, "Gridlines"),
            ("guide.add", Icon::Guides, "Add guide"),
            ("view.guides", Icon::Guides, "Guides"),
            ("view.ruler", Icon::Ruler, "Ruler"),
            ("view.gridOptions", Icon::Grid, "Grid options"),
            ("view.dark", Icon::More, "Dark mode"),
            ("view.grayscale", Icon::Grayscale, "Grayscale"),
        ],
    ),
    (
        "Arrange",
        &[
            ("arrange.bringToFront", Icon::BringToFront, "To front"),
            ("arrange.bringForward", Icon::BringForward, "Forward"),
            ("arrange.sendBackward", Icon::SendBackward, "Backward"),
            ("arrange.sendToBack", Icon::SendToBack, "To back"),
            ("arrange.align", Icon::AlignObjCenter, "Align objects"),
            ("arrange.distribute", Icon::DistributeH, "Distribute"),
            ("arrange.rotateLeft", Icon::RotateLeft, "Rotate left"),
            ("arrange.rotateRight", Icon::RotateRight, "Rotate right"),
            ("arrange.flipHorizontal", Icon::FlipH, "Flip horizontal"),
            ("arrange.flipVertical", Icon::FlipV, "Flip vertical"),
            ("arrange.group", Icon::Group, "Group"),
            ("arrange.ungroup", Icon::Ungroup, "Ungroup"),
            ("arrange.regroup", Icon::Group, "Regroup"),
            ("shape.sizePosition", Icon::Arrange, "Size & position"),
            ("shape.resize", Icon::Arrange, "Resize"),
            ("insert.hyperlink", Icon::Action, "Edit link"),
            ("shape.lock", Icon::Arrange, "Lock / unlock"),
            ("shape.altText", Icon::TextBox, "Alt text"),
        ],
    ),
    (
        "Shape Format",
        &[
            ("shape.fill", Icon::ShapeFill, "Shape fill"),
            ("view.pane", Icon::ShapeFill, "Format Shape"),
            ("shape.line", Icon::ShapeOutline, "Shape outline"),
            ("shape.effects", Icon::ShapeEffects, "Shape effects"),
            ("shape.editPoints", Icon::EditShape, "Edit points"),
            ("shape.sizePosition", Icon::Arrange, "Size & position"),
            ("format.textOutline", Icon::TextOutline, "Text outline"),
            ("shape.change", Icon::Shapes, "Change shape"),
            ("shape.merge", Icon::Group, "Merge shapes"),
            ("shape.smoothCorners", Icon::ShapeEffects, "Smooth corners"),
            ("format.textWarp", Icon::TextOutline, "Text effects"),
        ],
    ),
    (
        "Picture Format",
        &[
            ("app.insertPictureDialog", Icon::Picture, "Picture"),
            ("picture.crop", Icon::Crop, "Crop"),
            ("picture.adjust", Icon::Corrections, "Corrections"),
            ("app.changePictureDialog", Icon::ChangePicture, "Replace picture"),
            ("picture.removeBackground", Icon::RemoveBackground, "Remove background"),
            ("picture.compress", Icon::CompressPictures, "Compress"),
            ("picture.reset", Icon::ResetPicture, "Reset picture"),
            ("picture.style", Icon::ShapeEffects, "Picture styles"),
            ("picture.recolor", Icon::Colors, "Recolor"),
            ("picture.artisticEffect", Icon::EffectOptions, "Artistic effects"),
        ],
    ),
    (
        "Table Design",
        &[
            ("table.cellFill", Icon::Shading, "Shading"),
            ("table.options", Icon::Table, "Style options"),
            ("table.style", Icon::Table, "Table styles"),
        ],
    ),
    (
        "Table Layout",
        &[
            ("table.insertRowAbove", Icon::InsertAbove, "Insert above"),
            ("table.insertRowBelow", Icon::InsertBelow, "Insert below"),
            ("table.insertColumnLeft", Icon::InsertLeft, "Insert left"),
            ("table.insertColumnRight", Icon::InsertRight, "Insert right"),
            ("table.deleteRow", Icon::DeleteTable, "Delete rows"),
            ("table.deleteColumn", Icon::DeleteTable, "Delete columns"),
            ("table.split", Icon::SplitCells, "Split cells"),
            ("table.cellAlign", Icon::AlignText, "Align cell text"),
            ("table.cellMargins", Icon::More, "Cell margins"),
            ("table.distributeRows", Icon::DistributeH, "Distribute rows"),
            ("table.distributeColumns", Icon::DistributeV, "Distribute columns"),
            ("table.borders", Icon::Borders, "Borders"),
            ("table.merge", Icon::MergeCells, "Merge cells"),
        ],
    ),
    (
        "Chart & SmartArt",
        &[
            ("insert.chart", Icon::Chart, "Insert chart"),
            ("chart.type", Icon::Chart, "Chart type"),
            ("smartArt.addNode", Icon::SmartArt, "Add shape"),
            ("smartArt.toShapes", Icon::Shapes, "Convert to shapes"),
            ("smartArt.toText", Icon::TextBox, "Convert to text"),
        ],
    ),
    (
        "Playback",
        &[
            ("media.trim", Icon::TrimMedia, "Trim"),
            ("media.options", Icon::Volume, "Playback"),
            ("media.toggle", Icon::Play, "Play / pause"),
        ],
    ),
    (
        "More",
        &[
            // Pictures, an animated GIF or a PDF of the deck: the desktop's Export page, which the
            // phone has no backstage for.
            ("app.preferences", Icon::Settings, "Preferences"),
            ("app.about", Icon::Info, "About"),
            ("view.gridOptions", Icon::Grid, "Grid options"),
            ("show.setup", Icon::SetUpShow, "Set up show"),
            ("review.thesaurusPane", Icon::Thesaurus, "Thesaurus"),
            ("media.options", Icon::Volume, "Playback"),
        ],
    ),
];

/// Index of the group a dock category opens. `Text` and `Object` use the live strip, so they
/// point at the formatting and arrange groups respectively.
fn group_for(category: Category) -> usize {
    let name = match category {
        Category::Insert => "Insert",
        Category::Text => "Font",
        Category::Object => "Arrange",
        Category::Slides => "Slides",
        Category::More => "More",
    };
    GROUPS.iter().position(|g| g.0 == name).unwrap_or(0)
}

// The dock writes the selected group and the sheet reads it from two different panels, so the id
// must be stable rather than derived from either panel's UI scope.
fn group_key() -> egui::Id {
    egui::Id::unique("deckcraft.phone-tool-group")
}

fn group_index(ui: &Ui) -> usize {
    ui.data(|d| d.get_temp::<usize>(group_key())).unwrap_or_else(|| group_for(Category::Insert))
}

fn set_group_index(ui: &Ui, index: usize) {
    ui.data_mut(|d| d.insert_temp(group_key(), index));
}

fn open(app: &mut SlideApp, page: Page, category: Category, ui: &Ui) {
    if page == Page::Tools && matches!(category, Category::Text | Category::Object) {
        let toggle = app.live_tools && app.phone_category == category;
        canvas_page(app, ui);
        app.phone_category = category;
        app.live_tools = !toggle;
    } else if app.phone_page == page && app.phone_category == category && app.ui.pane.is_none() {
        canvas_page(app, ui);
    } else {
        app.live_tools = false;
        app.close_backstage();
        app.ui.pane = None;
        app.phone_category = category;
        app.phone_page = page;
    }
    set_group_index(ui, group_for(category));
}

fn tile(ui: &mut Ui, icon: Icon, label: &str, width: f32, dock: bool, selected: bool, enabled: bool) -> bool {
    ui.add_enabled_ui(enabled, |ui| {
        let (r, response) = ui.allocate_exact_size(vec2(width, 44.0), Sense::click());
        response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, enabled, label));
        let v = ui.visuals();
        let ink = if !enabled {
            v.weak_text_color()
        } else if selected {
            v.selection.stroke.color
        } else {
            v.text_color()
        };
        let fill = if selected {
            v.selection.bg_fill
        } else if response.hovered() {
            v.widgets.hovered.weak_bg_fill
        } else if dock {
            Color32::TRANSPARENT
        } else {
            v.faint_bg_color
        };
        ui.painter().rect_filled(r, 9.0, fill);
        if dock {
            let bounds = Rect::from_center_size(pos2(r.center().x, r.top() + 12.0), vec2(20.0, 20.0));
            icons::paint(ui.painter(), bounds, icon, ink, !enabled);
            let font = egui::FontId::proportional(11.);
            ui.painter().text(pos2(r.center().x, r.bottom() - 3.), egui::Align2::CENTER_BOTTOM, label, font, ink);
            return response.on_hover_text(label).clicked();
        }
        // Compact horizontal tile: small icon on the left, label to its right. One 44dp row
        // instead of a tall 64dp square, so many more commands fit on the phone sheet.
        let icon_size = 16.0;
        let pad = 7.0;
        let bounds = Rect::from_center_size(pos2(r.left() + pad + icon_size * 0.5, r.center().y), vec2(icon_size, icon_size));
        icons::paint(ui.painter(), bounds, icon, ink, !enabled);
        let text_width = (r.width() - pad * 2.0 - icon_size - 5.0).max(1.0);
        let text = ui.painter().layout(label.into(), egui::FontId::proportional(12.0), ink, text_width);
        ui.painter().galley(pos2(bounds.right() + 5.0, r.center().y - text.size().y * 0.5), text, ink);
        response.clicked()
    })
    .inner
}

pub(super) fn dock(app: &mut SlideApp, ui: &mut Ui, index: usize, count: usize, editing_text: bool) {
    let select = app.session.tool.objects_only;
    egui::Panel::bottom("phone-navigation").resizable(false).exact_size(50.0).show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 2.0;
            if cfg!(target_arch = "wasm32") {
                ui.add_space(56.0);
            }
            let w = ((ui.available_width() - 8.0) / 5.0).max(1.0);
            let number = format!("{}/{}", if count == 0 { 0 } else { index + 1 }, count);
            if tile(ui, Icon::Slide, &number, w, true, app.phone_page == Page::Slides, true) {
                open(app, Page::Slides, Category::Slides, ui);
            }
            let cat = if select { Category::Object } else { Category::Insert };
            if tile(
                ui,
                if select { Icon::Arrange } else { Icon::NewSlide },
                if select { tr("Object") } else { tr("Insert") },
                w,
                true,
                (app.live_tools || app.phone_page == Page::Tools) && app.phone_category == cat,
                count > 0,
            ) {
                open(app, Page::Tools, cat, ui);
            }
            if select {
                if tile(ui, Icon::Copy, tr("Copy"), w, true, false, ribbon::enabled(app, "edit.copy")) {
                    let _ = app.run("edit.copy", json!({}));
                }
            } else if tile(
                ui,
                Icon::Fonts,
                tr("Text"),
                w,
                true,
                app.live_tools && app.phone_category == Category::Text,
                count > 0,
            ) {
                open(app, Page::Tools, Category::Text, ui);
            }
            if editing_text {
                if tile(ui, Icon::Check, tr("Done"), w, true, false, true) {
                    let _ = app.run("text.exit", json!({}));
                    canvas_page(app, ui);
                }
            } else if tile(ui, Icon::Undo, tr("Undo"), w, true, false, ribbon::enabled(app, "edit.undo")) {
                let _ = app.run("edit.undo", json!({}));
            }
            if tile(ui, Icon::More, tr("More"), w, true, app.phone_page == Page::Tools && app.phone_category == Category::More, true) {
                open(app, Page::Tools, Category::More, ui);
            }
        });
    });
}

pub(super) fn live(app: &mut SlideApp, ui: &mut Ui) {
    let cat = app.phone_category;
    let (_, actions) = GROUPS[group_for(cat)];
    let state = if cat == Category::Text { ribbon::fmt_state(app) } else { Value::Null };
    egui::ScrollArea::horizontal().id_salt(("live-format", cat as u8)).show(ui, |ui| {
        ui.horizontal(|ui| {
            if super::button(ui, 44.0, "×", false, true) {
                app.live_tools = false;
            }
            for &(id, _, en) in actions.iter() {
                let active = matches!(id, "format.bold" | "format.italic" | "format.underline") && state[&id[7..]] == true;
                if super::button(ui, 44.0, tr(en), active, enabled(app, id)) {
                    action(app, ui, id);
                }
            }
            ui.menu_button(tr("Color"), |ui| colors(app, ui, cat));
            if cat == Category::Object {
                if super::button(ui, 44.0, tr("Deselect"), false, true) {
                    let _ = app.session.key("Escape", Default::default());
                }
                if super::button(ui, 44.0, tr("Multi-select"), app.additive, true) {
                    app.additive = !app.additive;
                }
                if super::button(ui, 44.0, "15°", app.snap_rotation, true) {
                    app.snap_rotation = !app.snap_rotation;
                }
                for (name, dx, dy) in [("←", -6, 0), ("→", 6, 0), ("↑", 0, -6), ("↓", 0, 6)] {
                    if super::button(ui, 44.0, name, false, ribbon::enabled(app, "arrange.nudge")) {
                        let _ = app.run("arrange.nudge", json!({"dx":dx,"dy":dy}));
                    }
                }
            }
        })
    });
}

pub(super) fn panel(app: &mut SlideApp, ui: &mut Ui) {
    let select = app.session.tool.objects_only;
    let mut index = group_index(ui);
    if select && !matches!(app.phone_category, Category::Object | Category::More) {
        app.phone_category = Category::Object;
        index = group_for(Category::Object);
    }

    let size = ui.available_size();
    let rail = (size.x * 0.28).clamp(70.0, 108.0);
    let search = GROUPS.len();
    ui.horizontal_top(|ui| {
        ui.allocate_ui_with_layout(vec2(rail, size.y), egui::Layout::top_down(egui::Align::Min), |ui| {
            ui.set_width(rail);
            if super::button(ui, rail, tr("Search"), index == search, true) {
                index = search;
            }
            egui::ScrollArea::vertical().id_salt("deck-phone-tool-rail").show(ui, |ui| {
                for (i, &(en, _)) in GROUPS.iter().enumerate() {
                    let label = tr(en);
                    let response = ui.add_sized([ui.available_width(), 44.0], egui::Button::new(label).selected(i == index));
                    if response.clicked() { index = i; }
                    let key = response.id.with("active");
                    if i == index && !ui.data(|d| d.get_temp::<bool>(key)).unwrap_or(false) {
                        response.scroll_to_me(Some(egui::Align::Center));
                    }
                    ui.data_mut(|d| d.insert_temp(key, i == index));
                }
            });
        });
        ui.separator();
        ui.vertical(|ui| {
            if index == search {
                search_tools(app, ui);
            } else {
                egui::ScrollArea::vertical().auto_shrink([false, false]).id_salt(("phone-actions", index)).show(ui, |ui| {
                    egui::Frame::group(ui.style()).corner_radius(10).inner_margin(8).show(ui, |ui| {
                        ui.set_width(ui.available_width());
                        group_actions(app, ui, index);
                    });
                });
            }
        });
    });
    set_group_index(ui, index);
}

fn search_tools(app: &mut SlideApp, ui: &mut Ui) {
    let key = ui.make_persistent_id("deck-phone-tool-query");
    let mut query = ui.data(|d| d.get_temp::<String>(key)).unwrap_or_default();
    let input = ui.add(egui::TextEdit::singleline(&mut query)
        .hint_text(tr("Search tools"))
        .desired_width(f32::INFINITY));
    if input.changed() {
        ui.data_mut(|d| d.insert_temp(key, query.clone()));
    }
    let needle = query.trim().to_lowercase();
    if needle.is_empty() { return; }
    let mut seen = std::collections::HashSet::new();
    egui::ScrollArea::vertical().auto_shrink([false, false]).id_salt(("deck-phone-tool-results", &needle)).show(ui, |ui| {
        for &(_, actions) in GROUPS {
            for &(id, icon, en) in actions {
                if (tr(en).to_lowercase().contains(&needle) || en.to_lowercase().contains(&needle)) && seen.insert(id)
                    && tile(ui, icon, tr(en), ui.available_width(), false, false, enabled(app, id))
                {
                    input.surrender_focus();
                    action(app, ui, id);
                }
            }
        }
        if seen.is_empty() {
            ui.weak(tr("No matching tools"));
        }
    });
}

fn export_format(id: &str) -> Option<&str> {
    id.strip_prefix("export.").filter(|fmt| matches!(*fmt, "pdf" | "png" | "pngAll" | "jpeg" | "pptx" | "outline" | "gif" | "rtf"))
}

#[cfg(test)]
#[test]
fn phone_search_exports_a_real_pdf_without_saving_over_the_presentation() {
    use egui_kittest::{Harness, kittest::Queryable};
    use std::sync::{Arc, Mutex};
    let sent = Arc::new(Mutex::new(Vec::new()));
    let sink = sent.clone();
    let services = crate::Services {
        download: Some(Box::new(move |name, bytes| {
            sink.lock().unwrap().push((name.to_string(), bytes.to_vec()));
        })),
        ..Default::default()
    };
    let app = SlideApp::new(deckcraft_engine::Session::with_new(), services);
    let mut h = Harness::builder().with_size(vec2(390., 800.)).build_ui_state(|ui, app: &mut SlideApp| {
        search_tools(app, ui);
    }, app);
    h.run_steps(3);
    h.get_by_role(egui::accesskit::Role::TextInput).click();
    h.run_steps(2);
    h.get_by_role(egui::accesskit::Role::TextInput).type_text("pdf");
    h.run_steps(3);
    h.get_by_label("PDF document (.pdf)").click();
    h.run_steps(3);
    let output = sent.lock().unwrap();
    assert_eq!(output.len(), 1);
    assert!(output[0].0.ends_with(".pdf"));
    assert!(output[0].1.starts_with(b"%PDF-") && output[0].1.windows(5).any(|w| w == b"%%EOF"));
    assert!(!h.state().session.active().unwrap().is_dirty());
}

fn mobile_dialog(id: &str) -> Option<&str> {
    if id == "media.trim" { return Some("trim"); }
    id.strip_prefix("mobile.").filter(|name| matches!(*name, "smartart" | "equation" | "symbol" | "accessibility"))
}

pub(super) fn phone_action(id: &str) -> bool {
    export_format(id).is_some() || mobile_dialog(id).is_some()
}

fn enabled(app:&SlideApp,id:&str)->bool {
    match id {
        "format.painter" if app.session.painter.is_some() => true,
        "animation.painter" if app.session.anim_painter.is_some() => true,
        "review.accept" => app.session.active().is_some_and(|d| d.compare.is_some()),
        "text.edit" => editable_shape(app).is_some(),
        "media.trim" => app.session.active().is_some_and(|d|d.selected_shapes().iter().any(|s|matches!(s.kind,deckcraft_model::ShapeKind::Media(_)))),
        "view.pane" => app.session.active().is_some_and(|d|!d.selection.shapes.is_empty()),
        _ if phone_action(id) => app.session.active().is_some(),
        _ => ribbon::enabled(app,id),
    }
}

pub(super) fn editable_shape(app: &SlideApp) -> Option<u32> {
    let doc = app.session.active()?;
    let [id] = doc.selection.shapes.as_slice() else { return None };
    let shape = doc.shape(*id)?;
    (!shape.locked && (shape.text.is_some() || matches!(shape.kind, deckcraft_model::ShapeKind::Shape))).then_some(id.0)
}

fn group_actions(app: &mut SlideApp, ui: &mut Ui, index: usize) {
    let select = app.session.tool.objects_only;
    let state = ribbon::fmt_state(app);
    // A table's text and a chart's numbers are not the shape's own text: on a desktop a
    // double-click opens them. A phone tap cannot rely on that, so the selected object gets a
    // button that opens its content directly.
    let (table, chart) = app.session.active().map_or((None, None), |d| {
        let pick = |is: &dyn Fn(&deckcraft_model::ShapeKind) -> bool| {
            d.selection.shapes.iter().rev().find_map(|id| d.shape(*id).filter(|s| is(&s.kind)).map(|s| s.id.0))
        };
        (
            pick(&|k| matches!(k, deckcraft_model::ShapeKind::Table(_))),
            pick(&|k| matches!(k, deckcraft_model::ShapeKind::Chart(_))),
        )
    });
    if table.is_some() || chart.is_some() {
        ui.horizontal(|ui| {
            let width = ((ui.available_width() - ui.spacing().item_spacing.x) / 2.0).max(1.0);
            let cell = table.and_then(|id| {
                let d = app.session.active()?;
                let sid = deckcraft_model::ShapeId(id);
                let deckcraft_model::ShapeKind::Table(t) = &d.shape(sid)?.kind else { return None };
                let tapped = ui.data(|m| m.get_temp(egui::Id::unique(("phone-table-cell", d.uid, d.selection.slide, id))));
                let (r, c) = d.selection.text.as_ref().filter(|v| v.shape == sid).and_then(|v| v.cell)
                    .or_else(|| d.selection.cells.filter(|v| v.0 == sid).map(|v| v.2)).or(tapped)?;
                t.cell(r, c).map(|_| (id, r, c))
            });
            if table.is_some() && super::button(ui, width, tr("Edit cell text"), false, cell.is_some())
                && let Some((id, row, col)) = cell
            {
                canvas_page(app, ui);
                #[cfg(target_arch = "wasm32")]
                app.begin_text_edit(ui.ctx());
                let _ = app.run("text.edit", json!({"id": id, "cell": [row, col]}));
            }
            if chart.is_some() && super::button(ui, width, tr("Chart Design"), false, true) {
                let _ = app.run("app.dialog", json!({"id": "chartOptions"}));
            }
            if chart.is_some()
                && super::button(ui, width, tr("Edit chart data"), false, true)
            {
                // The selected chart's numbers live in the data dialog the Chart Design tab
                // opens on a desktop.
                let _ = app.run("app.dialog", json!({"id": "chartData"}));
            }
        });
        ui.separator();
    }
    if select && matches!(app.phone_category, Category::Object | Category::More)
        && app.session.active().is_some_and(|d| d.selection.shapes.is_empty())
    {
        ui.weak(tr("Select an object on the slide to arrange it."));
    }
    // The chosen group's actions; `ribbon::enabled` greys out commands that need a selection.
    let gname = GROUPS[index].0;
    let results: &[Action] = GROUPS[index].1;
    if gname == "Animations" && super::button(ui, ui.available_width(), tr("Slide animations"), false, true) {
        canvas_page(app, ui);
        app.ui.pane = Some("animation".into());
    }
    if gname == "Export" {
        // Export is a plain text list (no icon) — one per row, full width.
        for &(id, _icon, en) in results {
            if super::button(ui, ui.available_width(), tr(en), false, enabled(app, id)) {
                action(app, ui, id);
            }
        }
    } else {
        let columns = if ui.available_width() >= 335.0 { 3 } else { 2 };
        for row in results.chunks(columns) {
            ui.horizontal(|ui| {
                let width = ((ui.available_width() - ui.spacing().item_spacing.x * (columns - 1) as f32) / columns as f32).max(1.0);
                for &(id, icon, en) in row {
                    let active = match id {
                        "format.bold" => state["bold"] == true,
                        "format.italic" => state["italic"] == true,
                        "format.underline" => state["underline"] == true,
                        "format.painter" => app.session.painter.is_some(),
                        "animation.painter" => app.session.anim_painter.is_some(),
                        "slide.hide" => app.session.active().and_then(|d| d.current_slide()).is_some_and(|s| s.hidden),
                        _ => false,
                    };
                    if tile(ui, icon, tr(en), width, false, active, enabled(app, id)) {
                        action(app, ui, id);
                    }
                }
            });
        }
    }
    if matches!(gname, "Font" | "Shape Format") {
        colors(app, ui, if gname == "Font" { Category::Text } else { Category::Object });
    }
    if gname == "More" {
        if super::button(ui, ui.available_width(), tr("Settings"), false, true) {
            app.phone_page = Page::Settings;
        }
        if !cfg!(target_arch = "wasm32") && super::button(ui, ui.available_width(), tr("File"), false, true) {
            app.phone_page = Page::File;
        }
    }
}

pub(super) fn animation_list(app: &mut SlideApp, ui: &mut Ui) {
    let Some(doc) = app.session.active() else { return };
    let Some(slide) = doc.current_slide() else { return };
    let rows: Vec<_> = slide.animations.iter().map(|a| {
        let name = doc.shape(a.shape).map(|s| s.name.clone()).unwrap_or_default();
        let effect = deckcraft_model::anim::animation_info(&a.effect, a.class).map_or(a.effect.as_str(), |entry| entry.1);
        (a.shape.0, name, effect.to_owned(), a.duration_ms, a.delay_ms, a.start)
    }).collect();

    if rows.is_empty() { ui.label(tr("No animations on this slide")); }
    let triggers: Vec<_> = doc.shapes().iter().map(|s|(s.id.0,s.name.clone())).collect();
    let key = ui.scope_id().with(("effect-list", doc.uid, slide.id.0));
    egui::ScrollArea::vertical().id_salt(key).show(ui, |ui| {
        for (i, (shape, name, effect, duration, delay, start)) in rows.iter().enumerate() {
            let selected = ui.data(|data| data.get_temp::<usize>(key)) == Some(i);
            let title = format!("{}. {} · {}", i + 1, name, tr(effect));
            if super::button(ui, ui.available_width(), &title, selected, true) {
                if selected { ui.data_mut(|m| m.remove::<usize>(key)); }
                else {
                    ui.data_mut(|m| m.insert_temp(key, i));
                    let _ = app.run("edit.select", json!({"ids":[shape]}));
                }
            }
            if !selected { continue; }
            for (key, en, ms) in [("duration","Duration",duration),("delay","Delay",delay)] {
                ui.horizontal(|ui| {
                    ui.label(tr(en));
                    let mut seconds = f64::from(*ms) / 1000.0;
                    if ui.add(egui::DragValue::new(&mut seconds).range(0.0..=600.0).speed(0.1).suffix(" s")).changed() {
                        let mut args = json!({"index":i});
                        args[key] = json!((seconds * 1000.0).round() as u32);
                        let _ = app.run("animation.timing", args);
                    }
                });
            }
            ui.horizontal_wrapped(|ui| {
                use deckcraft_model::anim::AnimStart;
                for (value,en,mode) in [("onClick","On click",AnimStart::OnClick),("withPrevious","With previous",AnimStart::WithPrevious),("afterPrevious","After previous",AnimStart::AfterPrevious)] {
                    if super::button(ui,44.0,tr(en),*start == mode,true) {
                        let _ = app.run("animation.timing",json!({"index":i,"start":value}));
                    }
                }
            });
            let current = app.session.active().and_then(|d| d.current_slide()).and_then(|s| s.animations.get(i));
            let build = current.map(|a| a.text_build);
            let trigger = current.and_then(|a| a.trigger).map(|id|id.0);
            ui.horizontal_wrapped(|ui| {
                use deckcraft_model::anim::TextBuild;
                for (value,label,mode) in [("asOne","As One Object",TextBuild::AsOne),("byParagraph","By Paragraph",TextBuild::ByParagraph)] {
                    if super::button(ui,72.,tr(label), build == Some(mode),true) {
                        let _=app.run("animation.options",json!({"index":i,"textBuild":value}));
                    }
                }
            });
            ui.menu_button(tr("Trigger"),|ui| {
                ui.spacing_mut().interact_size.y = 44.;
                if ui.selectable_label(trigger.is_none(),tr("None")).clicked() {
                    let _=app.run("animation.timing",json!({"index":i,"trigger":null})); ui.close();
                }
                egui::ScrollArea::vertical().max_height(220.).show(ui,|ui| {
                    for (id,name) in &triggers {
                        if ui.selectable_label(trigger==Some(*id),name).clicked() {
                            let _=app.run("animation.timing",json!({"index":i,"trigger":id})); ui.close();
                        }
                    }
                });
            });
            let mut move_to = None;
            let mut remove = false;
            ui.horizontal_wrapped(|ui| {
                if super::button(ui,44.0,tr("Move up"),false,i>0) { move_to = i.checked_sub(1); }
                if super::button(ui,44.0,tr("Move down"),false,i+1<rows.len()) { move_to = Some(i+1); }
                remove = super::button(ui,44.0,tr("Remove"),false,true);
            });
            if remove {
                let _ = app.run("animation.remove", json!({"index":i}));
                ui.data_mut(|m| m.remove::<usize>(key));
                break;
            }
            if let Some(to) = move_to {
                if app.run("animation.move", json!({"index":i,"to":to})).is_ok() {
                    ui.data_mut(|m| m.insert_temp(key,to));
                }
                break;
            }
        }
    });
}

fn colors(app: &mut SlideApp, ui: &mut Ui, cat: Category) {
    let (id, en) =
        if cat == Category::Text { ("format.color", "Text color") } else { ("shape.fill", "Shape fill") };
    ui.label(tr(en));
    let colors = [
        ("#202124", "Charcoal"),
        ("#FFFFFF", "White"),
        ("#B84442", "Red"),
        ("#A76B1A", "Ochre"),
        ("#247851", "Green"),
        ("#2468AC", "Blue"),
        ("#8253A3", "Violet"),
    ];
    ui.add_enabled_ui(enabled(app, id), |ui| {
        ui.horizontal_wrapped(|ui| {
            ui.spacing_mut().item_spacing.x = 2.0;
            for (hex, en) in colors {
                let label = tr(en);
                let (r, resp) = ui.allocate_exact_size(vec2(44.0, 44.0), Sense::click());
                resp.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, ui.is_enabled(), label));
                let color = Color32::from_hex(hex).unwrap_or(Color32::GRAY);
                ui.painter().circle_filled(r.center(), 12.0, color);
                ui.painter().circle_stroke(r.center(), 12.0, ui.visuals().widgets.noninteractive.bg_stroke);
                if resp.clicked() {
                    let _ = app.run(id, json!({"color":hex}));
                }
            }
        })
    });
}

/// Run a phone tool. Commands that carry a required parameter go through an existing dialog or
/// a dedicated phone page rather than being executed bare (which would report "missing …").
pub(super) fn action(app: &mut SlideApp, ui: &Ui, id: &str) {
    // Export group: `export.<fmt>` runs the export directly, no desktop-style dialog.
    if let Some(fmt) = export_format(id) {
        // The default PDF export is slides only, excluding hidden slides and speaker notes.
        app.export_as(fmt, json!({}));
        return;
    }
    if let Some(dialog) = mobile_dialog(id) {
        let _ = app.run("app.dialog", json!({"id": dialog}));
        return;
    }
    match id {
        // Text and paragraph dialogs.
        "format.fontDialog" | "format.font" | "format.size" | "format.spacing" => {
            let _ = app.run("format.fontDialog", json!({}));
        }
        "format.bullets" | "format.numbering" => app.dialog = Some(Dialog::new("bullets")),
        "format.paragraphDialog" | "format.lineSpacing" => { let _ = app.run("format.paragraphDialog", json!({})); }
        "format.columns" => app.dialog = Some(Dialog::new("columns")),
        "font.replace" => app.dialog = Some(Dialog::new("replaceFonts")),
        // Design dialogs.
        "design.background" => {
            canvas_page(app, ui);
            app.ui.pane = Some("background".into());
        }
        "insert.hyperlink" => app.dialog = Some(Dialog::new("hyperlink")),
        "shape.altText" => app.dialog = Some(Dialog::new("altText")),
        "shape.lock" => {
            if let Some(d) = app.session.active().filter(|d| !d.selection.shapes.is_empty()) {
                let locked = d.selected_shapes().iter().all(|s| s.locked);
                let _ = app.run("shape.lock", json!({"locked": !locked}));
            }
        }
        "design.slideSize" => app.dialog = Some(Dialog::new("slideSize")),
        // Insert dialogs.
        "insert.table" => app.dialog = Some(Dialog::new("table")),
        "insert.dateTime" => app.dialog = Some(Dialog::new("dateTime")),
        "insert.photoAlbum" | "insert.photoAlbumEdit" => app.dialog = Some(Dialog::new("photoAlbum")),
        "insert.actionButton" => app.dialog = Some(Dialog::new("action")),
        // Review / file dialogs.
        "app.find" | "app.replace" => {
            let mut d = Dialog::new("find");
            d.fields.insert("replace".into(), if id == "app.replace" { "1" } else { "0" }.into());
            app.dialog = Some(d);
        }
        "comment.prev" | "comment.next" => {
            canvas_page(app, ui);
            ribbon::navigate_comment(app, id);
        }
        "picture.compress" => {
            ui.data_mut(|d| d.remove::<(u32, bool, bool)>(egui::Id::unique("phone-compression-options")));
            app.phone_gallery = Some(id.to_owned());
            app.phone_page = Page::Gallery;
        }
        "format.painter" if app.session.painter.is_some() => app.session.painter = None,
        "animation.painter" if app.session.anim_painter.is_some() => app.session.anim_painter = None,
        "review.accept" => {
            canvas_page(app, ui);
            app.ui.pane = Some("revisions".into());
        }
        "comment.delete" => {
            canvas_page(app, ui);
            app.ui.pane = Some("comments".into());
        }
        "text.edit" => {
            if let Some(id) = editable_shape(app) {
                canvas_page(app, ui);
                #[cfg(target_arch = "wasm32")]
                app.begin_text_edit(ui.ctx());
                let _ = app.run("text.edit", json!({"id":id}));
            }
        }
        "design.headerFooter" | "insert.slideNumber" => app.dialog = Some(Dialog::new("headerFooter")),
        "view.pane" => {
            canvas_page(app, ui);
            app.ui.format_tab = "fill".into();
            app.ui.pane = Some("format".into());
        }
        "comment.add" => app.dialog = Some(Dialog::new("comment")),
        "app.pasteSpecial" => app.dialog = Some(Dialog::new("pasteSpecial")),
        "review.spelling" => app.dialog = Some(Dialog::new("spelling")),
        "app.preferences" => app.dialog = Some(Dialog::new("preferences")),
        "app.about" => app.dialog = Some(Dialog::new("about")),
        "show.setup" => app.dialog = Some(Dialog::new("setupShow")),
        "view.sorter" | "view.outline" | "view.notesPage" | "view.slideMaster" | "view.notesMaster" | "view.handoutMaster" | "view.notes" => {
            canvas_page(app, ui);
            if app.run(id, json!({})).is_ok() && id == "view.notes" && app.ui.notes {
                ui.ctx().memory_mut(|m| m.request_focus(egui::Id::unique("notes_edit")));
            }
        }
        // View dialogs.
        "view.zoom" | "view.zoomDialog" => app.dialog = Some(Dialog::new("zoom")),
        "view.gridOptions" => app.dialog = Some(Dialog::new("gridOptions")),
        // Shape dialogs.
        "picture.crop" => app.dialog = Some(Dialog::new("pictureCrop")),
        "shape.sizePosition" | "shape.resize" => app.dialog = Some(Dialog::new("sizePosition")),
        // Commands whose arguments are picked from a phone option gallery. Replaces the
        // desktop ribbon drop-downs that lived behind "Advanced tools".
        "arrange.align" | "arrange.distribute" | "format.anchor" | "format.color" | "format.highlight" | "format.textOutline"
        | "shape.fill" | "shape.line" | "table.cellFill" | "table.cellAlign" | "table.cellMargins" | "format.case"
        | "table.options" | "media.options" | "picture.adjust" | "shape.effects"
        | "transition.sound" | "transition.timing" | "animation.timing" | "chart.type" | "insert.chart"
        | "design.theme" | "design.variant" | "design.effects" | "format.direction"
        | "shape.smoothCorners" | "table.borders" | "shape.merge" | "picture.artisticEffect" | "picture.recolor"
        | "picture.style" | "table.style" | "shape.change" | "format.textWarp"
        | "insert.icon" | "animation.set" | "animation.add" | "animation.options"
        | "transition.options" | "slide.layout" | "insert.zoom" | "table.merge" | "guide.add" => {
            app.phone_gallery = Some(id.to_string());
            app.phone_page = Page::Gallery;
        }
        // Commands with a phone-specific home.
        "transition.set" => app.phone_page = Page::Transitions,
        "shape.insert" => app.phone_page = Page::Shapes,
        "insert.textBox" => {
            canvas_page(app, ui);
            #[cfg(target_arch = "wasm32")]
            app.begin_text_edit(ui.ctx());
            app.session.set_tool(deckcraft_engine::ToolKind::TextBox);
            app.set_status(tr("Tap or drag on the slide to place the text box"));
        }
        "app.insertPictureDialog" | "show.fromCurrent" | "show.fromStart" | "show.end" => {
            canvas_page(app, ui);
            let _ = app.run(id, json!({}));
        }
        _ => {
            let _ = app.run(id, json!({}));
        }
    }
}

pub(super) fn gallery(app: &mut SlideApp, ui: &mut Ui) {
    let shapes = app.phone_page == Page::Shapes;
    let items: Vec<_> = if shapes {
        deckcraft_geom::preset::CATALOG.iter().map(|p| (p.name, p.label)).collect()
    } else {
        deckcraft_model::anim::TRANSITIONS.iter().map(|e| (e.0, e.1)).collect()
    };
    let current = app
        .session
        .active()
        .and_then(|d| d.current_slide())
        .and_then(|s| s.transition.as_ref())
        .map(|t| t.kind.clone())
        .unwrap_or_else(|| "none".into());
    egui::ScrollArea::vertical().show(ui, |ui| {
        for row in items.chunks(2) {
            ui.horizontal(|ui| {
                let w = (ui.available_width() - ui.spacing().item_spacing.x) / 2.0;
                for &(v, en) in row {
                    let name = tr(en).to_owned();
                    if super::button(ui, w, &name, !shapes && current == v, true) {
                        if shapes {
                            app.session.set_tool(deckcraft_engine::ToolKind::Shape { preset: v.to_owned() });
                            app.set_status(tr("Drag to draw the shape"));
                        } else {
                            let _ = app.run("transition.set", json!({"kind":v}));
                        }
                        canvas_page(app, ui);
                    }
                }
            });
        }
    });
}


// ---------------------------------------------------------------------------
// Phone option gallery — the touch replacement for desktop ribbon drop-downs
// and galleries. Each migrated command that needs a parameter maps to a list
// of (JSON arguments, label) pairs here; tapping an option runs the command and
// returns to the canvas. Data comes from the same engine catalogs the desktop
// ribbon uses, so both surfaces stay in sync.
// ---------------------------------------------------------------------------

/// Build the option list for a migrated parameter command.
fn gallery_options(app: &SlideApp, id: &str) -> (String, Vec<(Value, String)>) {
    let label = |en: &str| tr(en).to_owned();
    let named = |title, items: Vec<(Value, String)>| (title, items.into_iter().map(|(v, s)| (v, tr(&s).to_owned())).collect());
    // Engine catalogs with owned labels must stay owned. Galley redraws occur every frame.
    // (title, [(args, english label)])
    let (title, raw): (String, Vec<(Value, &str)>) = match id {
        "picture.crop" => (label("Crop"), [(0.1,"Crop 10% each side"),(0.2,"Crop 20% each side"),(0.0,"Reset Crop")]
            .into_iter().map(|(v,l)|(json!({"left":v,"right":v,"top":v,"bottom":v}),l)).collect()),
        "guide.add" => (label("Add guide"), vec![(json!({"vertical":true}),"Vertical"),(json!({"vertical":false}),"Horizontal")]),
        "design.theme" => {
            let v = deckcraft_model::theme::builtin_themes().into_iter()
                .map(|t| (json!({"name": t.name.clone()}), t.name)).collect();
            return named(label("Theme"), v)
        }
        "design.variant" => {
            let th = app.session.active().and_then(|d| d.doc.masters.first().map(|m| m.theme.clone()));
            let v = th.map(|t| deckcraft_model::theme::theme_variants(&t).into_iter().enumerate()
                .map(|(i, c)| (json!({"index": i}), c.name)).collect()).unwrap_or_default();
            return named(label("Variant"), v)
        }
        "design.effects" => {
            let v = deckcraft_model::theme::builtin_format_schemes().into_iter().map(|f| (json!({"name": f.name.clone()}), f.name)).collect();
            return named(label("Effects"), v)
        }
        "format.color" | "format.highlight" | "format.textOutline" | "shape.fill" | "shape.line" | "table.cellFill" => {
            let mut options = vec![(json!({"color":"#202124"}),"Black"), (json!({"color":"#FFFFFF"}),"White"),
                (json!({"color":"#C94743"}),"Red"), (json!({"color":"#E7B942"}),"Yellow"), (json!({"color":"#247851"}),"Green"),
                (json!({"color":"#2468AC"}),"Blue"), (json!({"color":"#8253A3"}),"Purple")];
            if id != "format.color" { options.push((json!({"none":true}), "None")); }
            (label("Color"), options)
        }
        "arrange.align" | "arrange.distribute" => {
            let target = if app.session.active().is_some_and(|d| d.selection.shapes.len() >= 2) { "selection" } else { "slide" };
            let title = if target == "slide" {label("Relative to slide")} else {label("Relative to selection")};
            let items = if id == "arrange.align" {
                [("left","Left"), ("center","Center"), ("right","Right"), ("top","Top"), ("middle","Middle"), ("bottom","Bottom")]
                    .into_iter().map(|(edge,l)|(json!({"edge":edge,"to":target}),l)).collect()
            } else { vec![(json!({"dir":"horizontal","to":target}), "Horizontal"), (json!({"dir":"vertical","to":target}), "Vertical")] };
            (title, items)
        }
        "format.anchor" | "table.cellAlign" => (label("Vertical alignment"), [("top","Top"),("middle","Middle"),("bottom","Bottom")]
            .into_iter().map(|(v,l)|(json!({"anchor":v}),l)).collect()),
        "table.cellMargins" => (label("Cell margins"), [("none","None"),("narrow","Narrow"),("normal","Normal"),("wide","Wide")]
            .into_iter().map(|(v,l)|(json!({"preset":v}),l)).collect()),
        "format.case" => (label("Letter case"), [("lower","abc"),("upper","ABC"),("title","Title Case"),("sentence","Sentence case")]
            .into_iter().map(|(v,l)|(json!({"mode":v}),l)).collect()),
        "chart.type" | "insert.chart" => (label("Chart type"), ribbon::chart_menu_types().into_iter().flatten()
            .map(|kind|(json!({"type":format!("{kind:?}")}),kind.label())).collect()),
        "picture.adjust" => (label("Corrections"), vec![(json!({"brightness":-0.2}),"Darker"),(json!({"brightness":0.2}),"Brighter"),
            (json!({"contrast":0.2}),"More contrast"),(json!({"grayscale":true}),"Grayscale"),(json!({"reset":true}),"Reset")]),
        "shape.effects" => (label("Shape effects"), vec![(json!({"shadow":"outer"}),"Outer shadow"),(json!({"shadow":"inner"}),"Inner shadow"),
            (json!({"reflection":"tight"}),"Reflection"),(json!({"softEdges":3}),"Soft edges"),(json!({"reset":true}),"Reset")]),
        "media.options" => (label("Playback"), vec![(json!({"autoplay":true}),"Autoplay"),(json!({"autoplay":false}),"On click"),
            (json!({"loop":true}),"Loop"),(json!({"loop":false}),"Play once"),(json!({"volume":0}),"Mute"),(json!({"volume":1}),"Full volume"),
            (json!({"acrossSlides":true}),"Play Across Slides"),(json!({"acrossSlides":false}),"Play on this slide only")]),
        "table.options" => {
            let flags = app.session.active().and_then(|d| d.selected_shapes().into_iter().find_map(|s| {
                if let deckcraft_model::ShapeKind::Table(t) = &s.kind {
                    Some([("headerRow",t.first_row,"Header row"), ("totalRow",t.last_row,"Totals row"),
                          ("bandedRows",t.band_row,"Banded rows"),("firstColumn",t.first_col,"First column"),
                          ("lastColumn",t.last_col,"Last column"),("bandedColumns",t.band_col,"Banded columns")])
                } else { None }
            }));
            let items = flags.into_iter().flatten().map(|(key, enabled, en)| {
                let label = format!("{}{}", if enabled { "✓ " } else { "" }, tr(en));
                (json!({(key):!enabled}), label)
            }).collect();
            return (label("Table style options"), items);
        }
        "animation.timing" => (label("Start animation"), [("onClick","On click"),("withPrevious","With previous"),("afterPrevious","After previous")]
            .into_iter().map(|(v,l)|(json!({"start":v}),l)).collect()),
        "transition.timing" => (label("Duration"), [(250,"0.25 s"),(500,"0.5 s"),(1000,"1 s"),(2000,"2 s"),(3000,"3 s")]
            .into_iter().map(|(v,l)|(json!({"duration":v}),l)).collect()),
        "transition.sound" => {
            let mut options = vec![(json!({"none":true}), "None")];
            options.extend(deckcraft_engine::sounds::BUILTIN.iter().map(|(v,l)|(json!({"builtin":v}),*l)));
            (label("Transition sound"), options)
        }
        "format.direction" => {
            let v = [("Horizontal", "horizontal"), ("Rotate all text 90°", "rotate90"),
                     ("Rotate all text 270°", "rotate270"), ("Stacked", "stacked")].into_iter()
                .map(|(l, d)| (json!({"dir": d}), l)).collect();
            (label("Text Direction"), v)
        }
        "table.borders" => {
            let v = [("No Border", "none"), ("All Borders", "all"), ("Outside Borders", "outside"),
                     ("Inside Borders", "inside"), ("Top Border", "top"), ("Bottom Border", "bottom"),
                     ("Left Border", "left"), ("Right Border", "right"), ("Inside Horizontal Border", "insideH"),
                     ("Inside Vertical Border", "insideV"), ("Diagonal Down Border", "diagDown"),
                     ("Diagonal Up Border", "diagUp")].into_iter()
                .map(|(l, w)| (json!({"which": w}), l)).collect();
            (label("Borders"), v)
        }
        "shape.merge" => {
            let v = deckcraft_engine::cmd::merge::OPS.iter().map(|(o, l)| (json!({"op": o}), *l)).collect();
            (label("Merge Shapes"), v)
        }
        "picture.artisticEffect" => {
            let mut v: Vec<(Value, &str)> = vec![(json!({"effect":"none"}), "None")];
            v.extend(deckcraft_engine::cmd::artistic::EFFECTS.iter().map(|(e, l)| (json!({"effect":e}), *l)));
            (label("Artistic Effects"), v)
        }
        "picture.recolor" => {
            let v = deckcraft_engine::cmd::recolor::presets().into_iter()
                .map(|(id, l)| (json!({"preset": id}), l)).collect();
            return named(label("Recolor"), v)
        }
        "picture.style" => {
            let v = deckcraft_engine::cmd::picture_style::STYLES.iter().map(|(id, l)| (json!({"style":id}), *l)).collect();
            (label("Picture Styles"), v)
        }
        "table.style" => {
            let v = deckcraft_model::table::table_styles().into_iter()
                .map(|(id, l)| (json!({"style": id}), l)).collect();
            return named(label("Table Styles"), v)
        }
        "shape.change" => {
            let v = deckcraft_geom::preset::CATALOG.iter().map(|p| (json!({"preset":p.name}), p.label)).collect();
            (label("Change Shape"), v)
        }
        "format.textWarp" => {
            let mut v: Vec<(Value, &str)> = vec![(json!({"preset":"none"}), "None")];
            v.extend(deckcraft_geom::warp::CATALOG.iter().map(|p| (json!({"preset":p.id}), p.label)));
            (label("Text Effects"), v)
        }
        "shape.smoothCorners" => {
            let v = [("None", 0, 0.0), ("Slight", 25, 0.10), ("Medium", 50, 0.20), ("Strong", 100, 0.35)]
                .into_iter().map(|(l, sm, fraction)| (json!({"smoothing":sm,"radiusFraction":fraction}), l)).collect();
            (label("Smooth corners"), v)
        }
        "insert.icon" => {
            let v = deckcraft_engine::icons::icons().iter().map(|i| (json!({"name":i.name}), i.label)).collect();
            (label("Icons"), v)
        }
        "animation.set" | "animation.add" => {
            let v = deckcraft_model::anim::ANIMATIONS.iter()
                .map(|a| (json!({"effect":a.0,"class":a.2.xml()}), a.1)).collect();
            (label("Animation"), v)
        }
        // Dynamic option commands use the current selection; build them in render.
        "animation.options" | "transition.options" | "slide.layout" => {
            let v: Vec<(Value, &str)> = Vec::new();
            let t = match id {
                "animation.options" => label("Effect Options"),
                "transition.options" => label("Effect Options"),
                _ => label("Layout"),
            };
            (t, v)
        }
        "insert.zoom" => (label("Choose a destination slide"), Vec::new()),
        _ => (id.to_string(), Vec::new()),
    };
    let items = raw.into_iter().map(|(args, en)| (args, tr(en).to_owned())).collect();
    (title, items)
}

/// Render the phone option gallery for `app.phone_gallery`. Returns to the canvas
/// after a choice, mirroring the existing shape/transition galleries.
pub(super) fn option_gallery(app: &mut SlideApp, ui: &mut Ui) {
    let id = app.phone_gallery.clone().unwrap_or_default();

    if id == "picture.compress" {
        egui::ScrollArea::vertical().id_salt("phone-compress").show(ui, |ui| {
            let key = egui::Id::unique("phone-compression-options");
            let (mut ppi, mut all, mut discard) = ui.data(|d| d.get_temp(key)).unwrap_or((220_u32, false, false));
            ui.spacing_mut().interact_size.y = 44.0;
            ui.heading(tr("Compress"));
            ui.horizontal_wrapped(|ui| {
                for value in [330, 220, 150, 96] {
                    ui.selectable_value(&mut ppi, value, format!("{value} ppi"));
                }
            });
            ui.checkbox(&mut all, tr("Apply to all"));
            ui.checkbox(&mut discard, tr("Delete cropped areas of pictures"));
            ui.data_mut(|d| d.insert_temp(key, (ppi, all, discard)));
            if super::button(ui, ui.available_width(), tr("Compress"), false, true)
                && app.run(&id, json!({"ppi":ppi, "all":all, "deleteCropped":discard})).is_ok()
            {
                ui.data_mut(|d| d.remove::<(u32, bool, bool)>(key));
                canvas_page(app, ui);
            } else if super::button(ui, ui.available_width(), tr("Cancel"), false, true) {
                ui.data_mut(|d| d.remove::<(u32, bool, bool)>(key));
                canvas_page(app, ui);
            }
        });
        return;
    }
    if id == "table.merge" { super::details::merge_cells(app,ui); return; }
    if id == "insert.zoom" {
        if crate::ribbon::zoom_menu(app,ui) { canvas_page(app,ui); }
        return;
    }
    let (title, mut items) = gallery_options(app, &id);

    // Dynamic option lists that depend on the current selection.
    if id == "animation.options" {
        if let (Some(d), Some(sid)) = (app.session.active(), app.session.active().and_then(|d| d.selection.shapes.first().copied())) {
            if let Some(s) = d.current_slide() {
                let multiple = s.animations.iter().filter(|a| a.shape == sid).count() > 1;
                for (index, a) in s.animations.iter().enumerate().filter(|(_, a)| a.shape == sid) {
                    if let Some(info) = deckcraft_model::anim::animation_info(&a.effect, a.class) {
                        items.extend(info.5.iter().map(|o| {
                            let en = ribbon::animation_option_label(&a.effect, o);
                            let label = tr(&en).to_owned();
                            let label = if multiple { format!("{}. {} · {}", index + 1, tr(info.1), label) } else { label };
                            (json!({"index": index, "option":o}), label)
                        }));
                    }
                }
            }
        }
    } else if id == "transition.options" {
        if let Some(s) = app.session.active().and_then(|d| d.current_slide()) {
            if let Some(t) = s.transition.as_ref() {
                if let Some(entry) = deckcraft_model::anim::TRANSITIONS.iter().find(|x| x.0 == t.kind) {
                    items = entry.4.iter().map(|o| {
                        let label = deckcraft_model::anim::transition_option_label(&t.kind, o);
                        (json!({"option":o}), tr(&label).to_owned())
                    }).collect();
                }
            }
        }

    } else if id == "slide.layout" {
        if let Some(d) = app.session.active() {
            if let Some(m) = d.doc.masters.first() {
                items = m.layouts.iter().map(|l| (json!({"layout": l.id.0}), l.name.clone())).collect();
            }
        }
    }

    egui::ScrollArea::vertical().id_salt(("phone-gallery", &id)).show(ui, |ui| {
        if id=="transition.timing" {
            super::details::advance_timing(app,ui);
        }
        ui.heading(&title);
        ui.separator();
        if items.is_empty() {
            ui.weak(tr("Select an object on the slide first."));
        }
        let w = ((ui.available_width() - ui.spacing().item_spacing.x) / 2.0).max(120.0);
        for row in items.chunks(2) {
            ui.horizontal(|ui| {
                for (args, label) in row {
                    if super::button(ui, w, label, false, true) {
                        if app.run(&id, args.clone()).is_err() { return; }
                        if id=="guide.add" { let _=app.run("view.guides",json!({"on":true})); }
                        canvas_page(app, ui);
                    }
                }
            });
        }
    });
}
