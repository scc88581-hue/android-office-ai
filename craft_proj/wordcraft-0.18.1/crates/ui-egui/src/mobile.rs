//! A narrow document window. The phone uses the engine's editable, width-wrapped layout.
use crate::{WordApp, canvas, i18n::Lang, theme};
use egui::{Button, Context, Ui};
use serde_json::json;
use wordcraft_layout::ViewMode;

mod context;
mod table_edit;
#[path = "../../../../mobile_viewport.rs"]
mod viewport;
use context::phone_context_bar;

pub(crate) fn narrow(ctx: &Context) -> bool {
    ctx.content_rect().width() <= 600.0 || (ctx.input(|i| i.has_touch_screen()) && viewport::layout_height(ctx) <= 600.0)
}

/// Width available to a narrow dialog, including when a parent scroll area offers extra room.
pub(crate) fn dialog_width(ui: &Ui, desktop: f32) -> f32 {
    if narrow(ui.ctx()) {
        desktop.min(ui.available_width()).min(ui.ctx().content_rect().width() - 56.0).max(1.0)
    } else {
        desktop
    }
}

/// Place independent panes below each other in a phone dialog.
pub(crate) fn dialog_panes<R>(ui: &mut Ui, add: impl FnOnce(&mut Ui) -> R) -> egui::InnerResponse<R> {
    if narrow(ui.ctx()) { crate::rtl::vertical(ui, add) } else { crate::rtl::horizontal_top(ui, add) }
}

pub(crate) fn touch_navigation(ctx: &Context) -> bool {
    #[cfg(target_arch = "wasm32")]
    if crate::android::selecting() {
        return false;
    }
    #[cfg(target_arch = "wasm32")]
    if !crate::android::editing() { return true; }
    narrow(ctx)
}

#[derive(Clone, Copy, Default, PartialEq)]
enum Tab {
    File,
    #[default]
    Edit,
    Tools,
    Format,
    Settings,
}

fn tab_key(doc: u64, ctx: &Context) -> egui::Id {
    egui::Id::unique("word-phone-toolbar").with((doc, ctx.viewport_id()))
}

#[cfg(target_arch = "wasm32")]
pub(crate) fn close_sheet(app: &WordApp, ctx: &Context) -> bool {
    let key = tab_key(app.session.document_id(), ctx);
    ctx.data_mut(|d| match d.get_temp::<Tab>(key) {
        Some(Tab::Format | Tab::Tools | Tab::Settings | Tab::File) => {
            d.insert_temp(key, Tab::Edit);
            true
        }
        _ => false,
    })
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Group { Home, Insert, Layout, Review, Table, Search }

impl Group {
    fn label(self) -> &'static str {
        match self {
            Self::Home => "Home", Self::Insert => "Insert", Self::Layout => "Layout",
            Self::Review => "Review", Self::Table => "Table", Self::Search => "Search",
        }
    }
}

#[cfg(target_arch = "wasm32")]
pub(crate) fn open_tools(app: &WordApp, ctx: &Context) {
    let key = tab_key(app.session.document_id(), ctx);
    ctx.data_mut(|d| {
        d.insert_temp(key, Tab::Tools);
        d.insert_temp(key.with("group"), Group::Home);
    });
}

const TOOLS: &[(Group, &str, &[&str])] = &[
    (
        Group::Table, "Table",
        &[
            "table.insertRowAbove",
            "table.insertRowBelow",
            "table.deleteRow",
            "table.insertColumnLeft",
            "table.insertColumnRight",
            "table.deleteColumn", "table.deleteCells",
            "table.merge", "table.split", "table.splitTable",
        ],
    ),
    (
        Group::Table, "Cell Size",
        &["table.distributeRows", "table.distributeColumns", "table.cellMargins", "table.properties"],
    ),
    (
        Group::Table, "Data",
        &["table.repeatHeader", "table.sort", "table.formula"],
    ),
    (
        Group::Table, "Select",
        &[
            "table.selectRow", "table.selectColumn", "table.selectTable",
        ],
    ),
    (
        Group::Home, "Font",
        &[
            "format.bold",
            "format.italic",
            "format.underline",
            "format.strikethrough",
            "format.growFont",
            "format.shrinkFont",
            "format.superscript",
            "format.subscript",
            "format.clear",
        ],
    ),
    (Group::Insert, "Insert", &["insert.picture", "insert.table", "insert.textBox", "insert.equation", "insert.blankPage", "insert.pageBreak", "insert.horizontalLine"]),
    (Group::Insert, "Header & Footer", &["insert.header", "insert.footer"]),
    (Group::Insert, "Content Controls", &["developer.richText","developer.plainText","developer.picture","developer.checkBox","developer.comboBox","developer.dropDown","developer.datePicker","developer.repeatingSection","developer.designMode","developer.properties"]),
    (Group::Layout,"References",&["references.updateCaptions","references.updateFigures","references.updateIndex","references.sources","references.bibliography"]),
    (Group::Insert, "Footnotes", &["references.footnote", "references.endnote"]),
    (
        Group::Home, "Paragraph",
        &["para.alignLeft", "para.alignCenter", "para.alignRight", "para.justify", "para.bullets", "para.numbering", "para.restartNumbering", "list.define", "view.marks", "para.indent", "para.outdent"],
    ),
    (Group::Home, "Clipboard", &["edit.copy", "edit.cut", "edit.paste", "edit.pasteText", "edit.pasteMerge", "edit.formatPainter"]),
    (Group::Home, "Paragraph Spacing", &["para.addSpaceBefore", "para.removeSpaceAfter", "para.ltr", "para.rtl"]),
    (Group::Home, "Editing", &["select.word", "select.all", "edit.undo", "edit.redo"]),
    (Group::Review, "Comments", &["view.commentsPane", "review.newComment", "review.previousComment", "review.nextComment", "review.deleteComment"]),
    (Group::Review, "Review", &["review.trackChanges", "review.previousChange", "review.nextChange", "review.accept", "review.reject", "review.spelling", "review.language"]),
];

/// Parameterized desktop commands must open their engine forms on a phone as well.
const FORMS: &[(Group, &str, &[(&str, &str)])] = &[
    (Group::Home, "Formatting", &[("font", "Font"), ("paragraph", "Paragraph"), ("borders", "Borders and Shading"), ("shading", "Shading"), ("tabs", "Tabs"), ("phonetic", "Phonetic Guide")]),
    (Group::Insert, "Insert", &[
        ("link", "Insert Hyperlink"), ("bookmark", "Bookmark"), ("icons", "Icons"), ("symbol", "Symbol"),
        ("dropCap", "Drop Cap"), ("dateTime", "Date and Time"), ("field", "Field"), ("insertChart", "Insert Chart"), ("insertSmartArt", "SmartArt"),
    ]),
    (Group::Layout, "Layout", &[
        ("pageSetup", "Page Setup"), ("pageBorders", "Page Borders"), ("watermark", "Custom Watermark"),
        ("columns", "Columns"), ("pageNumbers", "Page Numbers"), ("lineNumbers", "Line Numbers"),
    ]),
    (Group::Layout, "References", &[
        ("toc", "Table of Contents"), ("caption", "Caption"), ("crossReference", "Cross-reference"),
        ("createSource", "Add New Source…"), ("noteOptions", "Footnote and Endnote"), ("index", "Index"), ("tableOfFigures", "Table of Figures"),
    ]),
    (Group::Home, "Styles", &[("newStyle", "Create New Style"), ("manageStyles", "Manage Styles")]),
    (Group::Home, "Editing", &[("replace", "Find and Replace"), ("goto", "Go To"), ("wordCount", "Word Count")]),
    (Group::Review, "Tracking", &[("trackChangesOptions", "Track Changes Options")]),
];

/// Word's Wrap Text styles for the phone: label, and the `arrange.wrap` parameter.
const WRAP_BUTTONS: [(&str, &str); 7] = [
    ("In Line with Text", "inline"),
    ("Square", "square"),
    ("Tight", "tight"),
    ("Through", "through"),
    ("Top and Bottom", "topAndBottom"),
    ("Behind Text", "behindText"),
    ("In Front of Text", "inFrontOfText"),
];

/// The selected object's wrap style as an `arrange.wrap` value; `None` when nothing is selected.
fn wrap_target(session: &wordcraft_engine::Session) -> Option<&'static str> {
    use wordcraft_doc::para::Wrap;
    let wrap = wordcraft_engine::cmd::objects::selected(session).and_then(|(_, o)| o.frame().map(|(_, _, f)| f.wrap))?;
    Some(match wrap {
        Wrap::Inline => "inline",
        Wrap::Square => "square",
        Wrap::Tight => "tight",
        Wrap::Through => "through",
        Wrap::TopAndBottom => "topAndBottom",
        Wrap::BehindText => "behindText",
        Wrap::InFrontOfText => "inFrontOfText",
    })
}

// Mixed selections use the same formatting state as the desktop ribbon. Computing it// walks the selected runs, so only recompute when the selection or its formatting changes.
#[derive(Clone)]
struct FormatState {
    rev: u64,
    selection: wordcraft_engine::Selection,
    pending: Option<wordcraft_doc::props::CharProps>,
    value: std::sync::Arc<serde_json::Value>,
}

fn formatting(app: &WordApp, ui: &Ui) -> std::sync::Arc<serde_json::Value> {
    let id = tab_key(app.session.document_id(), ui.ctx()).with("formatting");
    ui.data_mut(|data| {
        if let Some(s) = data.get_temp::<FormatState>(id)
            && s.rev == app.session.rev() && s.selection == app.session.sel && s.pending == app.session.pending {
            return s.value;
        }
        let value = std::sync::Arc::new(wordcraft_engine::cmd::format::state(&app.session));
        data.insert_temp(id, FormatState { rev: app.session.rev(), selection: app.session.sel.clone(),
            pending: app.session.pending.clone(), value: value.clone() });
        value
    })
}

fn command_button(app: &mut WordApp, ui: &mut Ui, id: &str, width: f32, show_label: bool, state: &serde_json::Value) -> bool {
    let Some(spec) = app.session.registry.get(id) else { return false };
    let label = tl!(spec.label).to_string();
    let field = if id == "format.strikethrough" { Some("strike") } else { id.strip_prefix("format.") };
    let active = field.is_some_and(|f| state[f].as_bool() == Some(true)) || (id == "view.marks" && app.session.view.marks);
    let can_delete_cell = id != "table.deleteCells" || app.session.sel.focus.path.cell().is_some_and(|(path, row, col)| {
        app.session.doc.table(app.session.sel.focus.story, &path)
            .and_then(|table| table.rows.get(row))
            .is_some_and(|row| row.cells.len() > 1 && col < row.cells.len())
    });
    let enabled = can_delete_cell && crate::chrome::qat_enabled(app, id);
    if ui.add_enabled_ui(enabled, |ui| tool_button(ui, id, &label, width, show_label, active)).inner.clicked() {
        if id == "table.deleteCells" {
            context::request_confirmation(app, "table.deleteCells", "Delete this cell and shift the remaining cells left?".into());
            return true;
        }
        let result = match id {
            "view.commentsPane" => app.run(id, json!({"value": true})),
            "insert.table" => app.run("ui.dialog", json!({"name": "insertTable"})),
            "insert.header" => app.run("insert.editHeader", json!({})),
            "insert.footer" => app.run("insert.editFooter", json!({})),
            _ => app.run(id, json!({})),
        };
        return result.is_ok();
    }
    false
}

fn live_tools(app: &mut WordApp, ui: &mut Ui, tab: &mut Tab) {
    let state = formatting(app, ui);
    ui.horizontal_centered(|ui| {
        let width = (ui.available_width() - crate::phone_pointer::TARGET - ui.spacing().item_spacing.x).max(1.0);
        ui.allocate_ui_with_layout(egui::vec2(width, crate::phone_pointer::TARGET), egui::Layout::left_to_right(egui::Align::Center), |ui| {
          egui::ScrollArea::horizontal().max_width(width).id_salt("word-live-format").show(ui, |ui| {
        ui.horizontal_centered(|ui| {
            for id in ["format.bold", "format.italic", "format.underline", "format.growFont", "format.shrinkFont"] {
                command_button(app, ui, id, crate::phone_pointer::TARGET, false, &state);
            }
            for (dialog, label) in [("font", "Font"), ("paragraph", "Paragraph"), ("manageStyles", "Styles")] {
                if ui.add_sized([58.0, 44.0], Button::new(tl!(label))).clicked() {
                    let _ = app.run("ui.dialog", json!({"name": dialog}));
                }
            }
            if crate::crop::can_toggle(app) && ui.button(tl!("Crop")).clicked() {
                let _ = app.run("ui.crop", json!({}));
            }
            if crate::objects::selected(app).is_some() {
                let key = tab_key(app.session.document_id(), ui.ctx());
                for (label, dx, dy) in [("←", -6, 0), ("→", 6, 0), ("↑", 0, -6), ("↓", 0, 6)] {
                    if ui.add_sized([44.0, 44.0], Button::new(label)).clicked() {
                        let _ = app.run("arrange.nudge", json!({"dx": dx, "dy": dy}));
                    }
                }
                for (salt, label, default) in [("snap", "15°", true), ("add", "＋", false)] {
                    let id = key.with(salt);
                    let active = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(default);
                    if ui.add_sized([44.0, 44.0], Button::new(label).selected(active)).clicked() {
                        ui.data_mut(|d| d.insert_temp(id, !active));
                    }
                }
            }
            if app.session.math.is_some() || !app.session.sel.is_collapsed() {
                if ui.button(tl!("Delete")).clicked() {
                    let id = if app.session.math.is_some() { "equation.delete" } else { "text.delete" };
                    let _ = app.run(id, json!({}));
                }
                if ui.button(tl!("Cancel")).clicked() {
                    app.canvas.obj_drag = None;
                    app.canvas.cancel_text_drag();
                    let _ = app.run("select.collapse", json!({}));
                }
            }
            for (id, label) in [("edit.copy","Copy"), ("edit.cut","Cut"), ("edit.paste","Paste")] {
                if ui.add_enabled(crate::chrome::qat_enabled(app, id), Button::new(tl!(label))).clicked() {
                    let _ = app.run(id, json!({}));
                }
            }
            if wordcraft_engine::cmd::smart_art::selected_smart_art(&app.session).is_some() && ui.button(tl!("Text Pane")).clicked() {
                let _ = app.run("smartArt.textPane", json!({"value":true}));
            }
            if wordcraft_engine::cmd::chart::selected_chart(&app.session).is_some() && ui.button(tl!("Edit Data")).clicked() {
                let _ = app.run("ui.dialog", json!({"name":"chartData"}));
            }
            if ui.button(tl!("Comments")).clicked() { let _ = app.run("view.commentsPane", json!({"value":true})); }
        });
          });
        });
        if ui.add_sized([44.0, 44.0], Button::new("⋯")).accessible_name(tl!("More")).on_hover_text(tl!("More")).clicked() {
            *tab = Tab::Tools;
        }
    });
}

pub(crate) fn gesture_option(app: &WordApp, ui: &Ui, salt: &str, default: bool) -> bool {
    ui.data(|d| d.get_temp::<bool>(tab_key(app.session.document_id(), ui.ctx()).with(salt))).unwrap_or(default)
}

/// Sets one of those gesture options, as a menu does: the phone's stand-in for holding Shift.
pub(crate) fn set_gesture_option(app: &WordApp, ctx: &Context, salt: &str, value: bool) {
    let key = tab_key(app.session.document_id(), ctx).with(salt);
    ctx.data_mut(|d| d.insert_temp(key, value));
}

fn tools(app: &mut WordApp, ui: &mut Ui, tab: &mut Tab) {
    let key = tab_key(app.session.document_id(), ui.ctx()).with("group");
    let mut group = ui.data(|d| d.get_temp::<Group>(key)).unwrap_or(Group::Home);
    let in_table = app.session.sel.focus.path.cell().is_some();
    if group == Group::Table && !in_table { group = Group::Home; }
    let search_id = key.with("tool-search");
    let height = ui.available_height().max(1.0);
    // The categories down the left, the chosen one's tools beside them: both scroll vertically, so
    // a phone reaches every tool with one thumb.
    let rail = 78.0_f32.min((ui.available_width() * 0.4).max(48.0));
    let mut open_settings = false;
    ui.horizontal_top(|ui| {
        ui.spacing_mut().item_spacing.x = 8.0;
        ui.allocate_ui_with_layout(egui::vec2(rail, height), egui::Layout::top_down(egui::Align::Min), |ui| {
            ui.set_min_size(egui::vec2(rail, height));
            ui.set_max_width(rail);
            if close_button(ui, tl!("Close")) { *tab = Tab::Edit; }
            egui::ScrollArea::vertical().id_salt("word-phone-group-rail").auto_shrink([false, false]).show(ui, |ui| {
                for item in [Group::Home, Group::Insert, Group::Search, Group::Layout, Group::Review, Group::Table] {
                    if item == Group::Table && !in_table { continue; }
                    let width = ui.available_width().max(1.0);
                    if ui.add_sized([width, 44.0], Button::new(tl!(item.label())).wrap().selected(item == group)).clicked() {
                        group = item;
                    }
                }
                // Settings lives here now that the bar carries only the document's own tabs.
                ui.add_space(6.0);
                let width = ui.available_width().max(1.0);
                if ui.add_sized([width, 44.0], Button::new(tl!("Settings")).wrap()).clicked() {
                    open_settings = true;
                }
            });
        });
        let tools_width = ui.available_width().max(1.0);
        ui.allocate_ui_with_layout(egui::vec2(tools_width, height), egui::Layout::top_down(egui::Align::Min), |ui| {
            ui.set_min_size(egui::vec2(tools_width, height));

            let searching = group == Group::Search;
            let mut query = String::new();
            if searching {
                let mut text = ui.data(|d| d.get_temp::<String>(search_id)).unwrap_or_default();
                ui.add_sized([ui.available_width(), 40.0], egui::TextEdit::singleline(&mut text).hint_text(tl!("Search")));
                query = text.trim().to_lowercase();
                ui.data_mut(|d| d.insert_temp(search_id, text));
            }
            if searching && query.is_empty() { return; }
            let matches = |id: &str, label: &str| {
                let aliases = match id {
                    "paragraph" => "line spacing 行距 段落间距",
                    "insert.table" => "insert table 插入表格",
                    "font" => "字体 字号",
                    "ui.crop" => "crop image 裁剪图片 裁切",
                    _ => "",
                };
                [id, label, tl!(label), aliases].iter().any(|s| s.to_lowercase().contains(&query))
            };
            let state = formatting(app, ui);
            egui::ScrollArea::vertical().id_salt(key.with(group as u8)).auto_shrink([false, false]).show(ui, |ui| {
                let mut found = false;
                if crate::crop::can_toggle(app) && matches("ui.crop", "Crop") {
                    found = true;
                    if ui.button(tl!("Crop")).clicked() && app.run("ui.crop", json!({})).is_ok() {
                        *tab = Tab::Edit;
                    }
                }
                if !searching && group != Group::Insert {
                    found |= context::management(app, ui, group, tab);
                }
                for &(category, title, ids) in TOOLS {
                    if category == Group::Table && !in_table { continue; }
                    if query.is_empty() && category != group { continue; }
                    let ids: Vec<_> = ids.iter().copied().filter(|id| query.is_empty() ||
                        (crate::chrome::qat_enabled(app, id) && app.session.registry.get(id).is_some_and(|s| matches(id, s.label)))).collect();
                    if ids.is_empty() { continue; }
                    found = true;
                    tool_group(ui, (title != group.label()).then_some(title), |ui, columns| {
                        for row in ids.chunks(columns) {
                            ui.horizontal(|ui| {
                                let width = column(ui, columns);
                                for &id in row {
                                    if command_button(app, ui, id, width, true, &state) && (id.starts_with("insert.") || id.starts_with("references.") || app.dialog.is_some()
                                        || id == "review.newComment" || id == "view.commentsPane" || id.starts_with("developer.") || id == "edit.formatPainter") { *tab = Tab::Edit; }
                                }
                            });
                        }
                    });
                }
                if group == Group::Insert {
                    found |= context::management(app, ui, group, tab);
                }
                for &(category, title, forms) in FORMS {
                    if query.is_empty() && category != group { continue; }
                    let forms: Vec<_> = forms.iter().copied().filter(|(id, label)| matches(id, label)).collect();
                    if forms.is_empty() { continue; }
                    found = true;
                    tool_group(ui, (title != group.label()).then_some(title), |ui, columns| {
                        for row in forms.chunks(columns) {
                            ui.horizontal(|ui| {
                                let width = column(ui, columns);
                                for &(name, label) in row {
                                    if ui.add_sized([width, 48.0], Button::new(tl!(label)).wrap().fill(ui.visuals().faint_bg_color)).clicked()
                                        && app.run("ui.dialog", json!({"name":name})).is_ok() { *tab = Tab::Edit; }
                                }
                            });
                        }
                    });
                }
                // Parameterised commands use the same values as the ribbon, with no precision
                // dragging or nested hover menus. A query can also find contextual options.
                if (group == Group::Home || searching) && matches("para.indents", "First Line") {
                    found = true;
                    tool_group(ui, Some("First Line"), |ui, _| {
                        if ui.button(format!("{} · 2 em", tl!("First Line"))).clicked() {
                            let _ = app.run("para.set", json!({"props":{"indentFirstChars":2.0,"indentFirst":0.0}}));
                        }
                    });
                }
                let wrap = wrap_target(&app.session);
                let presets: &[(&str, &str, &str, bool, &[(&str, &str)])] = &[
                    ("Styles", "styles.apply", "style", group == Group::Home || !query.is_empty(), &[
                        ("Normal", "Normal"), ("Title", "Title"), ("Heading 1", "Heading 1"),
                        ("Heading 2", "Heading 2"), ("Heading 3", "Heading 3"), ("Quote", "Quote"),
                    ]),
                    ("Change Case", "format.changeCase", "mode", group == Group::Home || searching, &[
                        ("Sentence case.", "sentence"), ("lowercase", "lower"), ("UPPERCASE", "upper"), ("Capitalize Each Word", "title"),
                    ]),
                    ("Multilevel List", "para.multilevel", "kind", group == Group::Home || searching, &[
                        ("1. 1.1. 1.1.1.", "legal"), ("I. A. 1. a.", "outline"),
                    ]),
                    ("Display for Review", "review.markup", "value", group == Group::Review || searching, &[
                        ("All Markup", "all"), ("No Markup", "noMarkup"),
                    ]),
                    ("Section Breaks", "layout.break", "kind", group == Group::Layout || searching, &[
                        ("Next Page","nextPage"), ("Continuous","continuous"), ("Odd Page","oddPage"), ("Even Page","evenPage"), ("Column Break","column"),
                    ]),
                    ("Text Highlight Color","format.highlight","color",group == Group::Home || searching,&[
                        ("Yellow","yellow"),("Green","green"),("Cyan","cyan"),("Magenta","magenta"),("No Color","none"),
                    ]),
                    ("Shape Fill","shape.fill","color",crate::widgets::enabled(app,"shape.fill") && (group == Group::Home || searching),&[
                        ("Blue","4472C4"),("Red","C0504D"),("Green","70AD47"),("White","FFFFFF"),("Black","000000"),
                    ]),
                    ("Shape Outline","shape.outline","color",crate::widgets::enabled(app,"shape.outline") && (group == Group::Home || searching),&[
                        ("Blue","4472C4"),("Red","C0504D"),("Green","70AD47"),("White","FFFFFF"),("Black","000000"),
                    ]),
                    ("Shapes", "insert.shape", "kind", group == Group::Insert || !query.is_empty(), &[
                        ("Rectangle", "rectangle"), ("Ellipse", "ellipse"), ("Star", "star"), ("Line", "line"),
                    ]),
                    ("AutoFit", "table.autofit", "mode", in_table && (group == Group::Table || !query.is_empty()), &[
                        ("AutoFit Contents", "contents"), ("AutoFit Window", "window"), ("Fixed Column Width", "fixed"),
                    ]),
                    ("Wrap Text", "arrange.wrap", "wrap", wrap.is_some(), &WRAP_BUTTONS),
                    ("Rotate", "arrange.rotate", "direction", wrap.is_some(), &[
                        ("Rotate Right 90°", "right"), ("Rotate Left 90°", "left"),
                        ("Flip Horizontal", "flipHorizontal"), ("Flip Vertical", "flipVertical"),
                    ]),
                ];
                for &(title, command, parameter, available, options) in presets {
                    if !available { continue; }
                    let choices: Vec<_> = options.iter().copied()
                        .filter(|(label, _)| matches(command, label) || matches(command, title)).collect();
                    if choices.is_empty() { continue; }
                    found = true;
                    tool_group(ui, (title != group.label()).then_some(title), |ui, columns| {
                        for row in choices.chunks(columns) {
                            ui.horizontal(|ui| {
                                let width = column(ui, columns);
                                for &(label, value) in row {
                                    let selected = match command {
                                        "arrange.wrap" => wrap == Some(value),
                                        "review.markup" => app.session.view.show_markup == (value == "all"),
                                        _ => false,
                                    };
                                    if ui.add_sized([width, 44.0], Button::new(tl!(label)).wrap().selected(selected)).clicked() {
                                        if app.run(command, json!({(parameter):value})).is_ok() && matches!(command,"insert.shape" | "layout.break") { *tab = Tab::Edit; }
                                    }
                                }
                            });
                        }
                    });
                }
                if !found && !query.is_empty() { ui.weak(tl!("No results")); }
            });
        });
    });
    ui.data_mut(|d| d.insert_temp(key, group));
    if open_settings { *tab = Tab::Settings; }
}
fn tool_group(ui: &mut Ui, title: Option<&str>, body: impl FnOnce(&mut Ui, usize)) {
    egui::Frame::group(ui.style()).corner_radius(10).inner_margin(8).show(ui, |ui| {
        ui.set_min_width(ui.available_width());
        if let Some(title) = title { ui.strong(tl!(title)); }
        // Keep longer translated labels usable on a folded phone and add columns on a tablet.
        let columns = ((ui.available_width() + 6.0) / 116.0).floor().clamp(1.0, 4.0) as usize;
        body(ui, columns);
    });
}

fn column(ui: &Ui, n: usize) -> f32 {
    ((ui.available_width() - ui.spacing().item_spacing.x * (n - 1) as f32) / n as f32).max(1.0)
}

fn settings(app: &mut WordApp, ui: &mut Ui) {
    ui.heading(tl!("Theme"));
    ui.horizontal(|ui| {
        let width = column(ui, 3);
        for option in theme::Appearance::ALL {
            if ui.add_sized([width, 44.0], Button::new(tl!(option.label())).wrap().selected(app.ui.theme == option)).clicked() {
                let _ = app.run("ui.theme", json!({"value":option.code()}));
            }
        }
    });
    ui.heading(tl!("Animation effects"));
    ui.horizontal(|ui| {
        let width = column(ui, 3);
        for option in theme::Animations::ALL {
            if ui.add_sized([width, 44.0], Button::new(tl!(option.label())).wrap().selected(app.ui.animations == option)).clicked() {
                let _ = app.run("ui.animations", json!({"value":option.code()}));
            }
        }
    });
    if app.has_document() {
        ui.heading(tl!("Zoom"));
        ui.horizontal(|ui| {
            let width = column(ui, 4);
            for percent in [80, 100, 125, 150] {
                let selected = (app.session.view.zoom * 100.0).round() == percent as f32;
                if ui.add_sized([width, 44.0], Button::new(format!("{percent}%")).selected(selected)).clicked() {
                    let _ = app.run("view.zoom", json!({"value":percent}));
                }
            }
        });
    }
    let id = ui.scope_id().with("phone-languages");
    let mut open = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
    if choice(ui, tl!("Language"), open) {
        open = !open;
    }
    if open {
        for (code, name) in std::iter::once(("auto", tl!("Use system setting"))).chain(Lang::all().map(|l| (l.code(), l.name()))) {
            if choice(ui, name, app.ui.language == code) {
                let _ = app.run("ui.language", json!({"value":code}));
                open = false;
            }
        }
    }
    ui.data_mut(|d| d.insert_temp(id, open));
}

fn choice(ui: &mut Ui, label: &str, selected: bool) -> bool {
    ui.add_sized([ui.available_width(), 44.0], Button::new(label).selected(selected)).clicked()
}

fn file(app: &mut WordApp, ui: &mut Ui, tab: &mut Tab) {
    if choice(ui, tl!("Blank document"), false) && app.run("file.new", json!({"template":"blank"})).is_ok() {
        app.ui.backstage = false;
        *tab = Tab::Edit;
    }
    if choice(ui, tl!("Open"), false) {
        let _ = app.run("ui.openFileDialog", json!({}));
    }
    if app.has_document() && choice(ui, tl!("Save"), false) {
        let _ = app.run("file.save", json!({}));
    }
    if app.has_document() {
        ui.heading(tl!("Switch Windows"));
        for doc in app.session.documents() {
            if choice(ui, &doc.title, doc.active) && app.run("view.switchWindows", json!({"id":doc.id})).is_ok() {
                app.ui.backstage = false;
                *tab = Tab::Edit;
            }
        }
    }
}

pub(crate) fn show(app: &mut WordApp, ui: &mut Ui, t: theme::Tokens) -> bool {
    let ctx = ui.ctx().clone();
    let view_id = ui.scope_id().with("phone-document-view");
    let previous = ctx.data(|d| d.get_temp::<(u64, ViewMode)>(view_id));
    let doc = app.session.document_id();
    if app.services.host_save.is_some() {
        let in_cell = app.session.sel.focus.path.cell().is_some();
        #[cfg(target_arch = "wasm32")]
        let in_cell = in_cell && crate::android::editing();
        if !in_cell { table_edit::leave(app, &ctx); }
    }
    #[cfg(target_arch = "wasm32")]
    if app.services.host_save.is_some() && app.has_document() {
        let print = crate::android::editing() || crate::android::selecting() || crate::android::print_reading_layout();
        let key = view_id.with("host-layout");
        if ctx.data(|d| d.get_temp::<(u64, bool)>(key)) != Some((doc, print)) {
            let _ = app.run(if print { "view.printLayout" } else { "view.webLayout" }, json!({}));
            // Fit the original paper to the phone, but reflow text at its normal reading size.
            let zoom = if print { json!({"value":"pageWidth"}) } else { json!({"value":100}) };
            let _ = app.run("view.zoom", zoom);
            ctx.data_mut(|d| d.insert_temp(key, (doc, print)));
        }
    }
    #[cfg(target_arch = "wasm32")]
    if !crate::android::editing() {
        if app.services.host_save.is_none() && app.has_document() && previous.is_none_or(|(id, _)| id != doc) {
            ctx.data_mut(|d| d.insert_temp(view_id, (doc, app.session.view.mode)));
            let _ = app.run("view.webLayout", json!({}));
        }
        let paper = crate::android::reading_colors().map_or(t.canvas, |(_, bg)| egui::Color32::from_rgb(bg.0, bg.1, bg.2));
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(paper)).show(ui, |ui| {
            if app.has_document() { canvas::show(app, ui); }
        });
        return true;
    }
    // Android owns the file menu even on a foldable in tablet posture.
    if !narrow(&ctx) && app.services.host_save.is_none() {
        if let Some((id, mode)) = previous {
            ctx.data_mut(|d| d.remove::<(u64, ViewMode)>(view_id));
            if id == doc && app.session.view.mode == ViewMode::Web {
                let cmd = match mode {
                    ViewMode::Print => "view.printLayout",
                    ViewMode::Web => "view.webLayout",
                    ViewMode::Read => "view.readMode",
                    ViewMode::Draft => "view.draft",
                    ViewMode::Outline => "view.outline",
                };
                let _ = app.run(cmd, json!({}));
            }
        }
        return false;
    }
    mobile_style(ui);
    let tab_id = tab_key(doc, &ctx);
    let mut tab = ctx.data(|d| d.get_temp::<Tab>(tab_id)).unwrap_or(if app.has_document() { Tab::Edit } else { Tab::File });
    if app.has_document() && previous.is_none_or(|(id, _)| id != doc) {
        ctx.data_mut(|d| d.insert_temp(view_id, (doc, app.session.view.mode)));
        if app.services.host_save.is_none() { let _ = app.run("view.webLayout", json!({})); }
        tab = Tab::Edit;
    }
    egui::Panel::bottom("phone-navigation").resizable(false).exact_size(50.0).show(ui, |ui| {
        ui.horizontal(|ui| {
            let embedded = app.services.host_save.is_some() && app.has_document();
            if embedded {
                let state = formatting(app, ui);
                let controls = ["edit.undo", "edit.redo"];
                ui.spacing_mut().item_spacing.x = 4.0;
                for id in controls { command_button(app, ui, id, 44.0, false, &state); }
            }
            let width = column(ui, if embedded || cfg!(target_arch = "wasm32") { 2 } else { 3 });
            if embedded && ui.add_sized([width, 44.0], Button::new(tl!("Formatting")).selected(tab == Tab::Format)).clicked() {
                tab = if tab == Tab::Format { Tab::Edit } else { Tab::Format };
            }
            for (target, title) in [(Tab::File, "File"), (Tab::Edit, "Edit"), (Tab::Tools, "Tools")] {
                if (cfg!(target_arch = "wasm32") && target == Tab::File) || (embedded && target == Tab::Edit) {
                    continue;
                }
                let enabled = app.has_document() || matches!(target, Tab::File | Tab::Settings);
                let table = embedded && target == Tab::Tools && app.session.sel.focus.path.cell().is_some();
                let title = if table { "Table" } else { title };
                if ui.add_enabled_ui(enabled, |ui| ui.add_sized([width, 44.0], Button::new(tl!(title)).selected(tab == target))).inner.clicked() {
                    if table { ui.data_mut(|d| d.insert_temp(tab_id.with("group"), Group::Table)); }
                    tab = if tab == target { Tab::Edit } else { target };
                    if app.has_document() {
                        app.ui.backstage = false;
                    }
                }
            }
        });
    });
    if app.has_document() && matches!(tab, Tab::Edit | Tab::Format) {
        if app.services.host_save.is_some() && app.session.view.mode == ViewMode::Print && crate::objects::selected(app).is_none() {
            table_edit::bar(app, ui);
        }
        phone_context_bar(app, ui);
    }
    if tab == Tab::Format {
        egui::Panel::bottom("word-live-strip").resizable(false).exact_size(crate::phone_pointer::LIVE_STRIP)
            .frame(egui::Frame::NONE.fill(ui.visuals().panel_fill)).show(ui, |ui| live_tools(app, ui, &mut tab));
    } else if tab != Tab::Edit || !app.has_document() {
        app.canvas.focused = false;
        app.canvas.want_focus = false;
        let height = ui.available_height().max(1.0);
        let panel = egui::Panel::bottom("phone-sheet-v2");
        let panel = if tab == Tab::Tools {
            // Keep the category bar stationary when switching between short and long groups.
            let max_height = height * 0.72;
            let min_height = 220.0_f32.min(max_height);
            panel.resizable(true).default_size((height * 0.45).clamp(min_height, max_height.min(400.0))).size_range(min_height..=max_height)
        } else {
            panel.resizable(true).default_size((height * 0.42).min(320.0)).size_range(height * 0.40..=height * 0.55)
        };
        let sheet = panel
            .frame(sheet_frame(ui))
            .show(ui, |ui| {
                if tab == Tab::Tools { tools(app, ui, &mut tab); return; }
                let title = match tab {
                    Tab::Tools => "Tools",
                    Tab::Settings => "Settings",
                    _ => "File",
                };
                if sheet_header(ui, tl!(title), tl!("Close")) {
                    tab = Tab::Edit;
                }
                egui::ScrollArea::vertical().id_salt(("phone-sheet", tab as u8)).show(ui, |ui| match tab {
                    Tab::File => file(app, ui, &mut tab),
                    Tab::Tools | Tab::Format => {},
                    Tab::Settings => settings(app, ui),
                    Tab::Edit if !app.has_document() => file(app, ui, &mut tab),
                    Tab::Edit => {}
                });
            });
        if tab == Tab::Tools {
            let key = tab_id.with("tool-viewport");
            let bottom = sheet.response.rect.top().round() as i32;
            if ctx.data(|d|d.get_temp::<i32>(key)) != Some(bottom) {
                app.canvas.scroll_to_caret = true;
                ctx.data_mut(|d|d.insert_temp(key,bottom));
            }
        }
    }
    if tab != Tab::Tools { ctx.data_mut(|d|d.remove::<i32>(tab_id.with("tool-viewport"))); }
    if app.has_document() {
        if app.services.host_save.is_some() && !crate::dialogs::phone_property_sheet(app, ui) { crate::panes::phone_context(app, ui); }
        // A picked picture, shape or chart is usually under the finger, so its arrows sit in the
        // page's free corner.
        let picked = crate::objects::selected(app).is_some();
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(t.canvas)).show(ui, |ui| {
            // Only the drawer occupies input below the canvas; the visible page can still be selected.
            ui.visuals_mut().disabled_alpha = 1.0;
            ui.add_enabled_ui(matches!(tab, Tab::Edit | Tab::Format | Tab::Tools), |ui| canvas::show(app, ui));
            if picked && matches!(tab, Tab::Edit | Tab::Format) {
                move_pad(app, ui.ctx(), ui.max_rect());
            }
        });
    }
    ctx.data_mut(|d| d.insert_temp(tab_id, tab));
    true
}

/// Four small translucent arrows in the page's left corner: they nudge the selection by six points
/// a tap, so an object can be placed without the drag hiding it under the finger.
fn move_pad(app: &mut WordApp, ctx: &egui::Context, bounds: egui::Rect) {
    let arrow_size = egui::vec2(40.0, 36.0);
    let mut nudge = None;
    egui::Area::new(egui::Id::unique("word-move-pad"))
        .order(egui::Order::Middle)
        .movable(false)
        .fade_in(false)
        .pivot(egui::Align2::LEFT_BOTTOM)
        .fixed_pos(egui::pos2(bounds.left() + 8.0, bounds.bottom() - 8.0))
        .show(ctx, |ui| {
            let fill = if ui.visuals().dark_mode { egui::Color32::from_rgb(28, 29, 32) } else { egui::Color32::WHITE }
                .gamma_multiply(0.85);
            egui::Frame::NONE
                .fill(fill)
                .stroke(egui::Stroke::new(1.0, ui.visuals().widgets.noninteractive.bg_stroke.color.gamma_multiply(0.6)))
                .corner_radius(10)
                .inner_margin(4)
                .show(ui, |ui| {
                    ui.spacing_mut().item_spacing = egui::vec2(2.0, 2.0);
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

// Phone controls follow the PdfCraft compact panel's spacing and visual hierarchy.
pub(crate) fn dialog_touch_targets(ui: &mut Ui) {
    let spacing = ui.spacing_mut();
    spacing.interact_size = spacing.interact_size.max(egui::vec2(44.0, 44.0));
    spacing.button_padding = spacing.button_padding.max(egui::vec2(10.0, 8.0));
    spacing.item_spacing = spacing.item_spacing.max(egui::vec2(6.0, 6.0));
}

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

pub(crate) fn sheet_frame(ui: &Ui) -> egui::Frame {
    egui::Frame::NONE
        .fill(ui.visuals().panel_fill)
        .corner_radius(egui::CornerRadius { nw: 12, ne: 12, sw: 0, se: 0 })
        .inner_margin(egui::Margin::same(12))
        .stroke(egui::Stroke::new(1.0, ui.visuals().widgets.noninteractive.bg_stroke.color))
}

fn sheet_header(ui: &mut Ui, title: &str, close_label: &str) -> bool {
    let (handle, _) = ui.allocate_exact_size(egui::vec2(ui.available_width(), 6.0), egui::Sense::hover());
    ui.painter().rect_filled(egui::Rect::from_center_size(handle.center(), egui::vec2(32.0, 3.0)), 2.0, ui.visuals().weak_text_color());
    let mut close = false;
    ui.horizontal(|ui| {
        ui.label(egui::RichText::new(title).size(20.0).strong());
        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
            close = close_button(ui, close_label);
        });
    });
    ui.separator();
    close
}

fn close_button(ui: &mut Ui, label: &str) -> bool {
    ui.add_sized([44.0, 44.0], Button::new(egui::RichText::new("×").size(22.0)))
        .on_hover_text(label).accessible_name(label).clicked()
}

/// Whether a phone tool button draws an icon. Wordcraft's icon catalog is incomplete, so the
/// tools sheet (which shows a label) is text-only; only the icon-only live format bar draws one.
fn tools_show_icon(show_label: bool) -> bool { !show_label }

fn tool_button(ui: &mut Ui, id: &str, label: &str, width: f32, show_label: bool, active: bool) -> egui::Response {
    let ink = if active { ui.visuals().selection.stroke.color } else if ui.is_enabled() { ui.visuals().text_color() } else { ui.visuals().weak_text_color() };
    let text = show_label.then(|| ui.painter().layout(label.to_owned(), egui::FontId::proportional(13.0), ink, (width - 8.0).max(1.0)));
    // Wordcraft's icon catalog is incomplete — deriving one from the command id produced wrong
    // or missing glyphs. In the tools sheet (show_label) use a compact text-only button; the
    // live format bar (no label) keeps its icon so those buttons are not blank.
    let height = text.as_ref().map_or(44.0, |t| (t.size().y + 12.0).max(44.0));
    let (rect, response) = ui.allocate_exact_size(egui::vec2(width, height), egui::Sense::click());
    response.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, ui.is_enabled(), label));
    let fill = if active { ui.visuals().selection.bg_fill } else if response.hovered() { ui.visuals().widgets.hovered.weak_bg_fill }
        else if show_label { ui.visuals().faint_bg_color } else { egui::Color32::TRANSPARENT };
    ui.painter().rect_filled(rect, 8.0, fill);
    if show_label {
        // Text centred in the button — no icon.
        if let Some(text) = text {
            ui.painter().galley(egui::pos2(rect.center().x - text.size().x / 2.0, rect.center().y - text.size().y / 2.0), text, ink);
        }
    } else if tools_show_icon(show_label) {
        let icon_rect = egui::Rect::from_center_size(rect.center(), egui::vec2(20.0, 20.0));
        let icon = match id {
            "format.strikethrough" => "strike",
            "format.growFont" => "grow",
            "format.shrinkFont" => "shrink",
            "view.marks" => "pilcrow",
            "select.word" | "select.all" => "select",
            _ => id.rsplit('.').next().unwrap_or("select"),
        };
        crate::icons::paint(ui.painter(), icon_rect, icon, ink, ink);
    }
    response.on_hover_text(label)
}

#[cfg(test)]
mod tests {
    use super::*;
    use egui_kittest::kittest::Queryable;

    #[test]
    fn phone_tools_sheet_is_text_only_and_live_bar_keeps_icon() {
        // The tools sheet passes show_label=true: incomplete icons must not be drawn there.
        assert!(!tools_show_icon(true), "tools sheet buttons must be text-only");
        // The live format bar passes show_label=false: it needs its icon or the button is blank.
        assert!(tools_show_icon(false), "icon-only live format bar must keep its icon");
    }

    #[test]
    fn phone_opens_a_document_then_tools_and_settings() {
        let mut app = WordApp::new(wordcraft_engine::Session::new(wordcraft_doc::Document::new()), crate::Services::default());
        app.start_screen();
        let mut h = egui_kittest::Harness::builder().with_size(egui::vec2(360.0, 640.0)).build_ui_state(
            |ui, app: &mut WordApp| {
                app.logic(ui.ctx());
                app.ui(ui);
            },
            app,
        );
        h.run_steps(4);
        h.get_by_label("Blank document").click();
        h.run_steps(4);
        assert!(h.state().has_document());
        assert_eq!(h.state().session.view.mode, ViewMode::Web);
        h.get_by_label("Tools").click();
        h.run_steps(3);
        assert!(h.get_by_label("Bold").rect().min.y > 200.0, "tools leave the document visible above the sheet");
        assert!(h.get_by_label("Close").rect().min.y > 160.0);
        h.get_by_label("Bold").click();
        h.run_steps(3);
        h.get_by_label("Settings").click();
        h.run_steps(3);
        h.get_by_label("Dark").click();
        h.run_steps(3);
        assert_eq!(h.state().ui.theme, theme::Appearance::Dark);
        h.input_mut().events.push(egui::Event::PointerMoved(egui::pos2(180.0, 500.0)));
        h.input_mut().events.push(egui::Event::MouseWheel {
            unit: egui::MouseWheelUnit::Point, delta: egui::vec2(0.0, -200.0), phase: egui::TouchPhase::Move,
            modifiers: egui::Modifiers::NONE, source: egui::MouseWheelSource::Unknown,
        });
        h.run_steps(10);
        h.get_by_label("125%").click();
        h.run_steps(3);
        assert_eq!(h.state().session.view.zoom, 1.25);
        h.set_size(egui::vec2(1100.0, 700.0));
        h.run_steps(4);
        assert_eq!(h.state().session.view.mode, ViewMode::Print);
    }
}
