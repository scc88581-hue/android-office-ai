//! Phone-sized workbook chrome. The grid and its formula draft are shared with the desktop UI.
use crate::{SheetApp, formula_bar, grid, i18n::Language, tabs, theme};
use egui::{Button, Context, Id, Ui};
use serde_json::json;
pub(crate) mod actions;
pub(crate) mod sheet_options;
mod pivot_options;
#[path = "../../../../mobile_viewport.rs"]
mod viewport;
pub(crate) use viewport::layout_height;

/// Pointer policy chosen by the embedding app. Standalone sheets keep their desktop gestures.
#[derive(Clone, Copy, Default, PartialEq, Eq)]
pub(crate) enum Interaction {
    #[default]
    Desktop,
    Read,
    Select,
    Edit,
}

impl Interaction {
    pub(crate) fn host(self) -> bool { self != Self::Desktop }
}

pub(crate) fn enabled(ctx: &Context) -> bool {
    let width = ctx.content_rect().width();
    // A phone held sideways is short rather than narrow; its ribbon is just as unusable.
    width <= 600.0 || (width <= 960.0 && ctx.input(|i| i.has_touch_screen()) && layout_height(ctx) <= 520.0)
}

/// A menu row's minimum size: 20 points under a mouse; a finger needs a target it can hit, so the
/// phone gets full touch rows and wider menus.
pub(crate) fn menu_row(ctx: &Context, min_width: f32) -> egui::Vec2 {
    if enabled(ctx) { egui::vec2(min_width.max(240.0), 44.0) } else { egui::vec2(min_width, 20.0) }
}

/// The dedicated print, export and workbook information pages still handle their own commands.
pub(crate) fn handles(page: crate::backstage::Page) -> bool {
    use crate::backstage::Page as FilePage;
    matches!(page, FilePage::Home | FilePage::Open | FilePage::New | FilePage::SaveAs | FilePage::Options)
}

#[derive(Clone, Copy, Default, PartialEq)]
enum Page {
    #[default]
    Grid,
    File,
    Sheets,
    Tools,
    Settings,
    Address,
    PivotFields,
}

/// The phone tool catalogue. Every id here is a registered engine command, so the search box in
/// [`tools`] can find it and `activate_tool` can run it; commands the device can't use (serial
/// scripts, multiple windows, pen input) are simply absent. The group names double as i18n keys —
/// keep the three format groups (`Font`, `Alignment`, `Number`) because the live format strip uses
/// them to decide whether a tap should leave the tool page open.
const GROUPS: &[(&str, &[&str])] = &[
    ("Font", &[
        "home.fontName", "home.fontSize", "home.increaseFontSize", "home.decreaseFontSize",
        "home.bold", "home.italic", "home.underline", "home.doubleUnderline",
        "home.strikethrough", "home.superscript", "home.subscript",
        "home.fontColor", "home.fillColor", "home.borders", "home.drawBorder",
        "home.formatCells",
    ]),
    ("Alignment", &[
        "home.alignLeft", "home.alignCenter", "home.alignRight", "home.justify",
        "home.alignTop", "home.alignMiddle", "home.alignBottom",
        "home.decreaseIndent", "home.increaseIndent", "home.orientation", "home.wrapText",
        "home.shrinkToFit", "home.mergeCenter", "home.mergeAcross", "home.mergeCells",
        "home.unmergeCells",
    ]),
    ("Number", &[
        "home.numberFormat", "home.percent", "home.comma", "home.accounting",
        "home.increaseDecimal", "home.decreaseDecimal", "home.formatCells",
    ]),
    ("Format", &[
        "home.conditionalFormat", "home.manageRules", "home.clearRules",
        "home.formatAsTable", "home.cellStyle", "home.newCellStyle", "edit.formatPainter",
    ]),
    ("Cells", &[
        "home.insertCells", "home.insertRows", "home.insertColumns",
        "home.deleteCells", "home.deleteRows", "home.deleteColumns", "home.deleteSheet",
        "home.rowHeight", "home.columnWidth", "home.defaultWidth",
        "home.autofitRowHeight", "home.autofitColumnWidth",
        "home.hideRows", "home.hideColumns", "home.unhideRows", "home.unhideColumns",
        "sheet.hide", "sheet.unhide", "home.lockCell", "sheet.tabColor",
    ]),
    ("Edit", &[
        "edit.undo", "edit.redo", "edit.copy", "edit.cut", "edit.paste", "edit.pasteSpecial",
        "edit.clearContents", "edit.clearAll", "edit.clearFormats", "edit.clearComments",
        "edit.clearHyperlinks", "edit.fillDown", "edit.fillRight", "edit.fillUp", "edit.fillLeft",
        "edit.fillSeries", "edit.flashFill", "edit.selectAll", "edit.goTo", "edit.goToSpecial",
        "edit.find", "edit.replace",
    ]),
    ("Insert", &[
        "insert.table", "insert.pivotTable", "insert.recommendedCharts", "insert.chart",
        "insert.chartRecommendations", "insert.picture", "insert.shape", "insert.textBox",
        "insert.link", "insert.checkbox", "insert.equation", "insert.symbol", "insert.icons",
        "insert.slicer", "insert.sparkline", "review.newComment",
    ]),
    ("Formulas", &[
        "formulas.autoSum", "formulas.insertFunction", "formulas.recentlyUsed",
        "formulas.financial", "formulas.logical", "formulas.text", "formulas.dateTime",
        "formulas.lookupReference", "formulas.mathTrig", "formulas.moreFunctions",
        "formulas.nameManager", "formulas.defineName", "formulas.createFromSelection",
        "formulas.useInFormula", "formulas.pasteName",
        "formulas.calculateNow", "formulas.calculationOptions", "formulas.calculateSheet",
        "formulas.showFormulas", "formulas.tracePrecedents", "formulas.traceDependents",
        "formulas.removeArrows", "formulas.errorChecking", "formulas.evaluateFormula",
        "formulas.traceError", "formulas.watchWindow",
    ]),
    ("Data", &[
        "data.sortAscending", "data.sortDescending", "data.sort", "data.reapply",
        "data.filter", "data.clearFilter", "data.filterBy", "data.advancedFilter",
        "data.validation", "data.removeDuplicates", "data.textToColumns", "formulas.convertToNumber",
        "data.circleInvalid", "data.consolidate", "data.group", "data.ungroup",
        "data.subtotal", "data.showDetail", "data.hideDetail", "data.showLevels",
        "data.dataTable", "data.scenarioManager", "data.goalSeek", "data.forecastSheet", "data.analysisToolPak", "data.solver",
    ]),
    ("Review", &[
        "review.spelling", "review.thesaurus", "review.workbookStatistics",
        "review.checkAccessibility", "review.newComment", "review.showComments",
        "review.deleteComment", "review.previousComment", "review.nextComment",
        "review.replyComment", "review.resolveComment", "review.convertToComments",
        "review.newNote", "review.showNote", "review.showAllNotes",
        "review.protectSheet", "review.unprotectSheet", "review.protectWorkbook",
        "review.allowEditRanges",
    ]),
    ("View", &[
        "view.normal", "view.pageBreakPreview", "view.pageLayout",
        "view.gridlines", "view.headings", "view.formulaBar", "view.ruler",
        "view.freezePanes", "view.freezeTopRow", "view.freezeFirstColumn", "view.unfreezePanes",
        "view.split", "view.zoom", "view.zoom100", "view.zoomToSelection",
        "view.showZeros", "view.rightToLeft",
    ]),
    ("Page Layout", &[
        "pageLayout.theme", "pageLayout.margins", "pageLayout.orientation", "pageLayout.size",
        "pageLayout.printArea", "pageLayout.printTitles",
        "pageLayout.breaks", "pageLayout.background",
        "pageLayout.scaleToFit", "pageLayout.pageSetup", "pageLayout.printGridlines", "pageLayout.printHeadings",
        "arrange.align", "arrange.bringForward", "arrange.sendBackward",
    ]),
    ("Table Design", &[
        "table.rename", "table.resize", "table.style", "table.headerRow", "table.totalRow",
        "table.bandedRows", "table.bandedColumns", "table.firstColumn", "table.lastColumn",
        "table.totalFunction", "table.removeDuplicates", "table.convertToRange",
        "table.summarizePivot", "table.insertSlicer",
    ]),
    ("Chart Design", &[
        "chart.set", "chart.changeColors", "chart.quickLayout", "chart.addElement",
        "chart.switchRowColumn", "chart.selectData", "chart.changeType", "chart.move",
        "chart.delete", "chart.formatSelection",
    ]),
    ("PivotTable", &[
        "pivot.fieldList", "pivot.refresh", "pivot.changeSource", "pivot.fields",
        "pivot.addField", "pivot.removeField", "pivot.moveField", "pivot.valueSettings",
        "pivot.grandTotals", "pivot.subtotals", "pivot.reportLayout", "pivot.style",
        "pivot.group", "pivot.sort", "pivot.filter", "pivot.options", "pivot.calculatedField",
    ]),
    ("Sheets", &[
        "home.insertSheet", "sheet.rename", "sheet.move", "sheet.activate",
        "review.protectSheet", "review.unprotectSheet", "file.exportPdf", "file.exportCsv",
    ]),
];

/// Recently tapped command ids, newest first. With 250+ commands across 16 groups, a short
/// "recently used" shelf at the top of the full tool page saves hunting through tabs for the few
/// tools the user actually reaches for. Kept in ctx data so it survives page switches within the
/// session but not an app restart, matching the other phone UI state.
const RECENT_TOOLS: &str = "gridcraft.recent-tools";
const RECENT_TOOLS_MAX: usize = 8;

fn remember_tool(ctx: &Context, id: &str) {
    ctx.data_mut(|d| {
        let mut recent: Vec<String> = d.get_temp(Id::new(RECENT_TOOLS)).unwrap_or_default();
        recent.retain(|seen| seen != id);
        recent.insert(0, id.to_string());
        recent.truncate(RECENT_TOOLS_MAX);
        d.insert_temp(Id::new(RECENT_TOOLS), recent);
    });
}

fn recent_tool_ids(ctx: &Context) -> Vec<String> {
    ctx.data(|d| d.get_temp(Id::new(RECENT_TOOLS))).unwrap_or_default()
}

fn column(ui: &Ui) -> f32 {
    ((ui.available_width() - 3.0 * ui.spacing().item_spacing.x) / 4.0).max(1.0)
}

fn row(ui: &mut Ui, text: &str, selected: bool) -> bool {
    ui.add_sized([ui.available_width(), 44.0], Button::new(text).selected(selected)).clicked()
}

/// Categories and their commands scroll independently, including while the keyboard is visible.
fn tool_panes(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let lang = app.ui.language;
    let state = page_id(app);
    let category = state.with("tool-category");
    let filter = state.with("tool-search");
    let search = GROUPS.len();
    let mut index = ui.data(|d| d.get_temp::<usize>(category)).unwrap_or(0).min(search);
    let mut query = ui.data(|d| d.get_temp::<String>(filter)).unwrap_or_default();
    let height = ui.available_height().max(1.0);
    let rail = (ui.available_width() * 0.27).clamp(60.0, 96.0);

    ui.horizontal_top(|ui| {
        ui.allocate_ui_with_layout(egui::vec2(rail, height), egui::Layout::top_down(egui::Align::Min), |ui| {
            ui.set_width(rail);
            egui::ScrollArea::vertical().id_salt("grid-tool-categories").auto_shrink([false, false]).show(ui, |ui| {
                for (i, label) in std::iter::once((search, "Search")).chain(GROUPS.iter().enumerate().map(|(i, &(name, _))| (i, name))) {
                    let width = ui.available_width().max(1.0);
                    if ui.add_sized([width, 44.0], Button::new(lang.tr(label)).wrap().selected(index == i)).clicked() {
                        index = i;
                        if i != search { ui.memory_mut(|memory| memory.surrender_focus(filter)); }
                    }
                }
            });
        });

        let width = ui.available_width().max(1.0);
        ui.allocate_ui_with_layout(egui::vec2(width, height), egui::Layout::top_down(egui::Align::Min), |ui| {
            ui.set_width(width);
            if index == search {
                ui.horizontal(|ui| {
                    let clear = !query.is_empty();
                    let field_width = (ui.available_width() - if clear { 44.0 + ui.spacing().item_spacing.x } else { 0.0 }).max(1.0);
                    ui.add_sized([field_width, 44.0], egui::TextEdit::singleline(&mut query).id(filter).hint_text(lang.tr("Search Commands")));
                    if clear && ui.add_sized([44.0, 44.0], Button::new("×")).accessible_name(lang.tr("Clear")).clicked() {
                        query.clear();
                    }
                });
            }
            let needle = query.trim().to_lowercase();
            let mut scroll = egui::ScrollArea::vertical().id_salt(("grid-tool-groups", index)).auto_shrink([false, false]);
            if index == search && ui.data(|d| d.get_temp::<String>(filter)).as_deref() != Some(query.as_str()) {
                scroll = scroll.vertical_scroll_offset(0.0);
            }
            scroll.show(ui, |ui| {
                if let Some(&(group, commands)) = GROUPS.get(index) {
                    if crate::pivot_pane::active_pivot(app).is_some() && row(ui, lang.tr("PivotTable Fields"), false) {
                        *page = Page::PivotFields;
                    }
                    tool_group(app, ui, page, group, commands);
                    recent_tools(app, ui, page);
                } else if needle.is_empty() {
                    recent_tools(app, ui, page);
                } else {
                    let mut seen = std::collections::HashSet::new();
                    for &(group, ids) in GROUPS {
                        let hits: Vec<_> = ids.iter().copied().filter(|id| {
                            gridcraft_engine::find_command(id).is_some_and(|c|
                                lang.tr(phone_tool_label(app, id, c.label)).to_lowercase().contains(&needle) || c.label.to_lowercase().contains(&needle))
                                && seen.insert(*id)
                        }).collect();
                        if !hits.is_empty() {
                            ui.strong(lang.tr(group));
                            tool_group(app, ui, page, group, &hits);
                        }
                    }
                    if seen.is_empty() { ui.label(lang.tr("No matches")); }
                }
            });
        });
    });
    ui.data_mut(|d| { d.insert_temp(category, index); d.insert_temp(filter, query); });
}

fn phone_tool_label(app: &SheetApp, id: &str, default: &'static str) -> &'static str {
    if id != "view.split" { return default; }
    if app.grid.phone_split.is_some() { "Close horizontal split" } else { "Split horizontally" }
}

fn recent_tools(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let recent = recent_tool_ids(ui.ctx());
    if recent.is_empty() { return; }
    let lang = app.ui.language;
    ui.label(egui::RichText::new(lang.tr("Recently Used")).strong());
    ui.horizontal_wrapped(|ui| {
        for id in &recent {
            let Some(c) = gridcraft_engine::find_command(id) else { continue };
            let Some(&(owner, _)) = GROUPS.iter().find(|(_, ids)| ids.contains(&id.as_str())) else { continue };
            if ui.add_enabled((c.enabled)(&app.session).is_ok(), Button::new(lang.tr(phone_tool_label(app, id, c.label))).wrap().min_size(egui::vec2(44.0, 44.0))).clicked() {
                activate_tool(app, ui, page, owner, id);
            }
        }
    });
}

fn tool_group(app: &mut SheetApp, ui: &mut Ui, page: &mut Page, group: &str, commands: &[&str]) {
    let lang = app.ui.language;
    let style = crate::ribbon::active_style(app);
    let width = ui.available_width();
    egui::Frame::group(ui.style()).corner_radius(10).inner_margin(8).show(ui, |ui| {
        ui.set_width((width - 18.0).max(1.0));
        let cols = if ui.available_width() < 280.0 { 2 } else if width >= 570.0 { 4 } else { 3 };
        let tile_width = ((ui.available_width() - (cols - 1) as f32 * ui.spacing().item_spacing.x) / cols as f32).max(1.0);
        for chunk in commands.chunks(cols) {
            ui.horizontal(|ui| {
                for &id in chunk {
                    let Some(c) = gridcraft_engine::find_command(id) else { continue };
                    let selected = match id {
                        "pageLayout.printGridlines" | "pageLayout.printHeadings" => app.session.active().and_then(|d| d.wb.active()).is_some_and(|sheet|
                            if id == "pageLayout.printGridlines" { sheet.print.gridlines } else { sheet.print.headings }),
                        _ => style_selected(&style, id),
                    };
                    if ui.add_enabled_ui((c.enabled)(&app.session).is_ok(), |ui| tool_button(ui, id, lang.tr(phone_tool_label(app, id, c.label)), tile_width, selected)).inner.clicked() {
                        activate_tool(app, ui, page, group, id);
                    }
                }
            });
        }
    });
}
fn activate_tool(app: &mut SheetApp, ui: &mut Ui, page: &mut Page, group: &str, id: &str) {
    remember_tool(ui.ctx(), id);
    if group == "PivotTable" && matches!(id, "pivot.fieldList" | "pivot.fields" | "pivot.addField" | "pivot.removeField" | "pivot.moveField" | "pivot.valueSettings" | "pivot.sort" | "pivot.group") {
        if crate::pivot_pane::active_pivot(app).is_some() { *page = Page::PivotFields; }
        else { app.message = Some(("PivotTable".into(), app.ui.language.tr("Select a PivotTable first.").into())); }
        return;
    }
    #[cfg(target_arch = "wasm32")]
    if app.interaction == Interaction::Select && matches!(id, "formulas.autoSum" | "formulas.insertFunction" | "formulas.financial"
        | "formulas.logical" | "formulas.text" | "formulas.dateTime" | "formulas.lookupReference" | "formulas.mathTrig"
        | "formulas.moreFunctions" | "formulas.recentlyUsed") {
        if let Err(error) = app.apply_host_mode("edit", ui.ctx()) {
            app.message = Some(("GridCraft".into(), error));
            return;
        }
    }
    match id {
        "edit.copy" | "edit.cut" => app.copy_to_clipboard(ui.ctx(), id),
        "edit.paste" => app.paste_from_clipboard(),
        "edit.pasteSpecial" => app.open_dialog("pasteSpecial", json!({})),
        "edit.find" | "edit.replace" => app.open_dialog("find", json!({"replace":id == "edit.replace"})),
        "home.formatCells" => app.open_dialog("formatCells", json!({"tab":group})),
        // Commands the desktop ribbon drives through a picker/dialog need the same UI here —
        // running them bare would fail with "missing color/name/size". The format-cells dialog
        // already has Font / Border / Fill / Number tabs, so route the matching commands there.
        "home.fontName" | "home.fontSize" => app.open_dialog("formatCells", json!({"tab":"Font"})),
        "home.fontColor" => app.open_dialog("formatCells", json!({"tab":"Font"})),
        "home.fillColor" => app.open_dialog("formatCells", json!({"tab":"Fill"})),
        "home.borders" | "home.drawBorder" => app.open_dialog("formatCells", json!({"tab":"Border"})),
        "home.numberFormat" => app.open_dialog("formatCells", json!({"tab":"Number"})),
        "home.orientation" => app.open_dialog("formatCells", json!({"tab":"Alignment"})),
        "pageLayout.theme" | "pageLayout.orientation" | "pageLayout.size" | "pageLayout.breaks"
        | "pageLayout.printArea" | "pageLayout.scaleToFit" | "data.showLevels"
        | "pivot.grandTotals" | "pivot.subtotals" | "pivot.reportLayout" | "pivot.style"
        | "pivot.changeSource" | "pivot.options" | "pivot.filter" => {
            sheet_options::open(app,id);
        }
        "pageLayout.pageSetup" | "pageLayout.margins" => app.open_dialog("pageSetup",json!({})),
        "pageLayout.printTitles" => app.open_dialog("mobilePrintTitles",json!({})),
        "view.zoomToSelection" => {
            let viewport = app.grid.cells_rect.unwrap_or_else(|| ui.ctx().content_rect());
            app.run_or_alert(id, json!({"viewWidth":viewport.width(),"viewHeight":viewport.height()}));
        }
        "formulas.calculationOptions" => app.open_dialog("mobileCalcOptions", json!({})),
        "view.zoom" => app.open_dialog("zoom", json!({})),
        "edit.goTo" => app.open_dialog("goTo", json!({})),
        "edit.goToSpecial" => app.open_dialog("goToSpecial", json!({})),
        "formulas.defineName" => app.open_dialog("defineName", json!({})),
        "formulas.nameManager" => app.open_dialog("nameManager", json!({})),
        "formulas.pasteName" => app.open_dialog("pasteName", json!({})),
        "home.conditionalFormat" | "home.clearRules" => app.open_dialog("mobileRules", json!({"command":id})),
        "home.manageRules" => app.open_dialog("manageRules", json!({})),
        "home.cellStyle" => app.open_dialog("mobileCellStyle", json!({})),
        "home.newCellStyle" => app.open_dialog("mobileNewCellStyle", json!({})),
        "home.formatAsTable" | "table.style" => app.open_dialog("mobileTableStyle", json!({"command": id})),
        "home.deleteSheet" => app.open_dialog("mobileDeleteSheet", json!({})),
        "table.rename" => app.open_dialog("mobileRenameTable", json!({})),
        "review.newNote" => app.open_dialog("comment", json!({"threaded":false})),
        "review.replyComment" => app.open_dialog("mobileReply", json!({})),
        "insert.symbol" => app.open_dialog("mobileSymbol", json!({})),
        "insert.shape" => app.open_dialog("mobileShape", json!({})),
        "insert.textBox" => app.open_dialog("mobileTextBox", json!({})),
        "insert.chart" => app.open_dialog("recommendedCharts", json!({"tab":"All Charts"})),
        cmd if cmd.starts_with("chart.") => actions::chart(app, cmd),
        "arrange.bringForward" | "arrange.sendBackward" => {
            if let Some(o) = app.selected_object {
                app.run_or_alert(id, json!({"kind":o.kind.name(),"id":o.id}));
            } else { app.message = Some(("Arrange".into(), app.ui.language.tr("Select an object first.").into())); }
        }
        "arrange.align" => actions::arrange(app,id),
        "data.filterBy" => actions::filter(app,ui),
        "sheet.tabColor" => app.open_dialog("mobileTabColor",json!({})),
        "sheet.activate" => { *page = Page::Sheets; return; }
        "table.resize" => app.open_dialog("tableResize", json!({})),
        "data.subtotal" => app.open_dialog("subtotal", json!({})),
        "data.forecastSheet" => app.open_dialog("forecastSheet", json!({})),
        "data.solver" => app.open_dialog("solver", json!({})),
        "data.analysisToolPak" => app.open_dialog("analysisToolPak", json!({})),
        "data.goalSeek" => app.open_dialog("goalSeek", json!({})),
        "home.insertCells" => app.open_dialog("insertCells", json!({})),
        "home.deleteCells" => app.open_dialog("deleteCells", json!({})),
        "home.defaultWidth" => app.open_dialog("defaultWidth", json!({})),
        "sheet.unhide" => app.open_dialog("unhideSheet", json!({})),
        "review.workbookStatistics" => app.open_dialog("statistics", json!({})),
        "review.checkAccessibility" => app.open_dialog("accessibility", json!({})),
        "review.spelling" => app.open_dialog("spelling", json!({})),
        "review.allowEditRanges" => app.open_dialog("allowEditRanges", json!({})),
        "formulas.errorChecking" => app.open_dialog("errorChecking", json!({})),
        "formulas.evaluateFormula" => app.open_dialog("evaluateFormula", json!({})),
        "pivot.calculatedField" => app.open_dialog("pivotCalculatedField", json!({})),
        "edit.fillSeries" => app.open_dialog("series", json!({})),
        "insert.equation" => app.open_dialog("equation", json!({})),
        "insert.sparkline" => {
            let location = app.session.active().and_then(|doc| {
                let cell = doc.selection.active;
                doc.wb.active()?.sparklines.iter().find(|sp| sp.cell==cell).map(|_|cell.a1())
            });
            if let Some(cell) = location {
                app.open_dialog("mobileSparkline",json!({"location":cell}));
            } else {
                app.open_dialog("sparkline",json!({"type":"line"}));
            }
        },
        "formulas.financial" | "formulas.logical" | "formulas.text" | "formulas.dateTime"
        | "formulas.lookupReference" | "formulas.mathTrig" | "formulas.moreFunctions" | "formulas.recentlyUsed" => {
            let category = match id {
                "formulas.financial" => "Financial", "formulas.logical" => "Logical", "formulas.text" => "Text",
                "formulas.dateTime" => "DateTime", "formulas.lookupReference" => "Lookup", "formulas.mathTrig" => "MathTrig",
                "formulas.recentlyUsed" => crate::function_library::MOST_RECENTLY_USED, _ => crate::function_library::ALL,
            };
            app.open_dialog("insertFunction", json!({"category": category}));
        }
        "home.rowHeight" => app.open_dialog("rowHeight", json!({})),
        "home.columnWidth" => app.open_dialog("columnWidth", json!({})),
        "insert.picture" => app.open_dialog("insertPicture", json!({"placement":"overCells"})),
        "insert.link" => app.open_dialog("insertLink", json!({})),
        "review.newComment" => app.open_dialog("comment", json!({})),
        "formulas.insertFunction" => app.open_dialog("insertFunction", json!({})),
        "data.sort" => app.open_dialog("sort", json!({})),
        "data.validation" => app.open_dialog("dataValidation", json!({})),
        "data.advancedFilter" => app.open_dialog("advancedFilter", json!({})),
        "data.removeDuplicates" => app.open_dialog("removeDuplicates", json!({})),
        "data.textToColumns" => app.open_dialog("textToColumns", json!({})),
        "sheet.rename" => app.open_dialog("renameSheet", json!({})),
        "sheet.move" => app.open_dialog("mobileMoveSheet", json!({})),
        "review.protectSheet" => app.open_dialog("protectSheet", json!({})),
        "review.unprotectSheet" => app.open_dialog("unprotectSheet", json!({})),
        _ => app.run_or_alert(id, json!({})),
    }
    *page = if id == "insert.pivotTable" && crate::pivot_pane::active_pivot(app).is_some() {
        Page::PivotFields
    } else if matches!(group, "Font" | "Alignment" | "Number") { Page::Tools } else { Page::Grid };
}

/// The bar under a select-mode selection: clipboard and the formats people reach for, or the
/// stacking moves when a picture, chart, shape or slicer is the thing that was picked.
fn selection_actions(app: &mut SheetApp, ui: &mut Ui) {
    let lang = app.ui.language;
    let style = crate::ribbon::active_style(app);
    let object = app.selected_object;
    egui::Panel::bottom("grid-selection-actions").exact_size(56.0).resizable(false).show(ui, |ui| {
        egui::ScrollArea::horizontal().id_salt("selection-actions")
            .scroll_bar_visibility(egui::scroll_area::ScrollBarVisibility::AlwaysVisible).show(ui, |ui| {
            ui.horizontal(|ui| {
                let cells: &[(&str, &str)] = &[
                    ("Cut", "edit.cut"),
                    ("Copy", "edit.copy"),
                    ("Paste", "edit.paste"),
                    ("Clear Contents", "edit.clearContents"),
                    ("Bold", "home.bold"),
                    ("Italic", "home.italic"),
                    ("Underline", "home.underline"),
                    ("Font Color", "home.fontColor"),
                    ("Fill Color", "home.fillColor"),
                    ("Format Cells…", "ui:formatCells"),
                ];
                let objects: &[(&str, &str)] =
                    &[("Delete", "object.delete"), ("Bring Forward", "arrange.bringForward"), ("Send Backward", "arrange.sendBackward")];
                if let Some(o) = object.filter(|o| o.kind == gridcraft_engine::model::ObjKind::Slicer)
                    && ui.add_sized([90.,44.],Button::new(lang.tr("Filter"))).clicked() {
                    app.open_dialog("mobileSlicer", json!({"slicer":o.id}));
                }
                if object.is_none() {
                    if let Some(doc) = app.session.active() && let Some(sh) = doc.wb.active() {
                        let cell = doc.selection.active;
                        let filter = sh.has_filter_button(cell);
                        let list = sh.validations.iter().any(|d| d.kind == gridcraft_engine::model::ValidationKind::List
                            && d.in_cell_dropdown && d.ranges.iter().any(|r| r.contains(cell)));
                        if filter && ui.add_sized([80.,44.],Button::new(lang.tr("Filter"))).clicked() {
                            actions::filter(app,ui);
                        }
                        if list && ui.add_sized([80.,44.],Button::new(lang.tr("List"))).clicked() {
                            app.grid.list_picker = Some(cell);
                        }
                    }
                    for (key, label) in [("fill-range", "Fill handle"), ("add-range", "Add selection")] {
                        let on = option(app, ui.ctx(), key);
                        if ui.add(Button::new(lang.tr(label)).selected(on).min_size(egui::vec2(44.0, 44.0))).clicked() {
                            ui.data_mut(|d| { d.insert_temp(page_id(app).with(key), !on); });
                        }
                    }
                }
                for &(label, id) in if object.is_some() { objects } else { cells } {
                    let active = object.is_none() && style_selected(&style, id);
                    if ui.add(Button::new(lang.tr(label)).selected(active).min_size(egui::vec2(44.0, 44.0))).clicked() {
                        if let Some(obj) = object {
                            app.run_or_alert(id, json!({"kind": obj.kind.name(), "id": obj.id}));
                        } else if id == "ui:formatCells" {
                            app.open_dialog("formatCells", json!({}));
                        } else if matches!(id, "home.fillColor" | "home.fontColor") {
                            app.open_dialog("formatCells", json!({"tab":if id == "home.fillColor" { "Fill" } else { "Font" }}));
                        } else if matches!(id, "edit.copy" | "edit.cut") {
                            app.copy_to_clipboard(ui.ctx(), id);
                        } else if id == "edit.paste" {
                            app.paste_from_clipboard();
                        } else {
                            app.run_or_alert(id, json!({}));
                        }
                    }
                }
            });
        });
    });
}


/// Four small translucent arrows in the grid's left corner: they move the picked object six points
/// a tap, so it can be placed without the drag hiding it under the finger.
fn move_pad(app: &mut SheetApp, ctx: &Context, bounds: egui::Rect, object: gridcraft_engine::model::ObjRef, at: (f32, f32)) {
    let arrow_size = egui::vec2(40.0, 36.0);
    let mut offset = None;
    egui::Area::new(Id::unique("grid-move-pad"))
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
                            offset = Some((0.0, -6.0));
                        }
                    });
                    ui.horizontal(|ui| {
                        for (label, dx, dy) in [("←", -6.0, 0.0), ("↓", 0.0, 6.0), ("→", 6.0, 0.0)] {
                            if arrow(ui, label) {
                                offset = Some((dx, dy));
                            }
                        }
                    });
                });
        });
    if let Some((dx, dy)) = offset {
        let _ = app.run_or_alert(
            "object.move",
            json!({"kind": object.kind.name(), "id": object.id, "dx": at.0 + dx, "dy": at.1 + dy}),
        );
    }
}

fn settings(app: &mut SheetApp, ui: &mut Ui) {
    let lang = app.ui.language;
    ui.heading(lang.tr("Theme"));
    ui.horizontal(|ui| {
        let width = ((ui.available_width() - 2.0 * ui.spacing().item_spacing.x) / 3.0).max(1.0);
        for (mode, label) in [("system", "System"), ("light", "Light"), ("dark", "Dark")] {
            if ui.add_sized([width, 44.0], Button::new(lang.tr(label)).selected(app.ui.theme_mode() == mode)).clicked() {
                app.run_or_alert("view.theme", json!({"mode":mode}));
            }
        }
    });
    ui.add_enabled_ui(app.session.active().is_some(), |ui| {
        ui.heading(lang.tr("Zoom"));
        ui.horizontal(|ui| {
            let w = column(ui);
            let zoom = app.session.active().and_then(|d| d.wb.active()).map(|s| s.zoom);
            for percent in [80, 100, 125, 150] {
                if ui.add_sized([w, 44.0], Button::new(format!("{percent}%")).selected(zoom == Some(percent))).clicked() {
                    app.run_or_alert("view.zoom", json!({"percent":percent}));
                }
            }
        });
    });
    // The old format strip carried these two switches; with the strip gone they live here.
    ui.add_enabled_ui(app.session.active().is_some(), |ui| {
        ui.heading(lang.tr("Selection"));
        for (key, label) in [("add-range", "Add selection"), ("fill-range", "Fill handle")] {
            let on = option(app, ui.ctx(), key);
            if row(ui, lang.tr(label), on) {
                ui.data_mut(|d| d.insert_temp(page_id(app).with(key), !on));
            }
        }
    });
    let id = ui.scope_id().with("phone-language");
    let mut open = ui.data(|d| d.get_temp::<bool>(id)).unwrap_or(false);
    if row(ui, lang.tr("Language"), open) {
        open = !open;
    }
    if open {
        for l in Language::ALL {
            if row(ui, l.name(), l == lang) {
                app.run_or_alert("app.language.set", json!({"language":l.code()}));
                open = false;
            }
        }
    }
    ui.data_mut(|d| d.insert_temp(id, open));
}

fn file(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let l = app.ui.language;
    if row(ui, l.tr("Blank workbook"), false) {
        app.run_or_alert("file.new", json!({}));
        *page = Page::Grid;
    }
    if row(ui, l.tr("Open"), false) {
        app.open_dialog("open", json!({}));
        *page = Page::Grid;
    }
    if app.session.active().is_some() && row(ui, l.tr("Save"), false) {
        app.run_or_alert("file.save", json!({}));
    }
    if app.session.active().is_some() && row(ui, l.tr("Save As"), false) {
        app.open_dialog("saveAs", json!({}));
    }
    for w in app.open_windows() {
        if row(ui, &w.label(), w.active) {
            app.run_or_alert("view.switchWindows", json!({"window":w.window}));
            *page = Page::Grid;
        }
    }
}

fn sheets(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let Some(doc) = app.session.active() else { return };
    let wb = doc.wb.clone();
    for (i, sheet) in wb.sheets.iter().enumerate().filter(|(_, s)| s.visibility == gridcraft_engine::model::Visibility::Visible) {
        ui.horizontal(|ui| {
            let width = (ui.available_width() - 44.0 - ui.spacing().item_spacing.x).max(1.0);
            if ui.add_sized([width,44.0], Button::new(sheet.name.as_str()).selected(i == wb.active_sheet())).clicked() {
                tabs::activate_sheet(app,i);
                *page = Page::Grid;
            }
            if ui.add_sized([44.0,44.0], Button::new("⋯")).on_hover_text(app.ui.language.tr("Sheets")).clicked()
                && app.commit_edit(0,0,false,false) {
                tabs::activate_sheet(app,i);
                if app.session.active().and_then(|d| d.wb.active()).is_some_and(|active| active.uid.get() == sheet.uid.get()) {
                    app.open_dialog("mobileSheet",json!({}));
                }
            }
        });
    }
    if row(ui, app.ui.language.tr("Insert Sheet"), false) && app.commit_edit(0, 0, false, false) {
        app.run_or_alert("home.insertSheet", json!({}));
        *page = Page::Grid;
    }
}

fn address(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let id = ui.scope_id().with("phone-address");
    let mut reference = ui.data(|d| d.get_temp::<String>(id)).unwrap_or_default();
    let l = app.ui.language;
    ui.heading(l.tr("Go To"));
    let field =
        ui.add_sized([ui.available_width(), 44.0], egui::TextEdit::singleline(&mut reference).hint_text("A1:C5")).accessible_name(l.tr("Reference"));
    if (row(ui, l.tr("Go To"), false) || field.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter))) && !reference.trim().is_empty() {
        match app.run("edit.goTo", json!({"reference":reference.trim()})) {
            Ok(_) => {
                app.grid.ensure_visible = true;
                *page = Page::Grid;
                reference.clear();
            }
            Err(e) => app.message = Some(("GridCraft".into(), crate::clean_error(&e))),
        }
    }
    if row(ui, l.tr("Back"), false) {
        *page = Page::Grid;
    }
    ui.data_mut(|d| d.insert_temp(id, reference));
}

fn history_button(app: &mut SheetApp, ui: &mut Ui, id: &str, icon: crate::icons::Icon) {
    let Some(command) = gridcraft_engine::find_command(id) else { return };
    let enabled = (command.enabled)(&app.session).is_ok();
    let label = app.ui.language.tr(command.label);
    let response = ui.add_enabled_ui(enabled, |ui| {
        crate::widgets::icon_button(ui, icon, ui.visuals().text_color(), label, egui::vec2(44.0, 44.0)).accessible_name(label)
    }).inner;
    if response.clicked() { app.run_or_alert(id, json!({})); }
}

fn formula(app: &mut SheetApp, ui: &mut Ui, page: &mut Page) {
    let l = app.ui.language;
    let editing = app.editor.is_some();
    let height = 52.0;
    let panel = egui::Panel::top("phone-formula").exact_size(height).show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.spacing_mut().item_spacing.x = 3.0;
            let selection = app.session.active().map(|doc| doc.selection.current());
            let address = selection.filter(|range| !range.is_single()).map(|r| r.a1()).unwrap_or_else(|| app.name_box_text());
            if ui.add_sized([72.0, 44.0], Button::new(address).truncate()).clicked() && app.commit_edit(0, 0, false, false) {
                *page = Page::Address;
            }
            if !editing && app.interaction == Interaction::Edit
                && let Some(target) = app.session.active().and_then(|doc| doc.wb.active()?.hyperlinks.get(&doc.selection.active)).map(|h| h.target.clone())
                && ui.add_sized([44.0,44.0],Button::new("↗")).on_hover_text(l.tr("Open Hyperlink")).clicked() {
                grid::follow_link(app,&target);
            }
            if editing {
                if ui.add_sized([44.0, 44.0], Button::new("×")).on_hover_text(l.tr("Cancel")).accessible_name(l.tr("Cancel")).clicked() {
                    app.cancel_edit();
                }
                if ui.add_sized([44.0, 44.0], Button::new("✓")).on_hover_text(l.tr("Done")).accessible_name(l.tr("Done")).clicked() {
                    // On a phone the ✓ is the Enter key: commit and advance one row so entering
                    // a column of values doesn't require re-tapping the same cell each time.
                    app.commit_edit(1, 0, false, false);
                }
            } else {
                let value = formula_bar::active_input(app);
                let label = if value.is_empty() { l.tr("Formula Bar") } else { &value };
                let history_space = if app.interaction.host() { 94.0 } else { 0.0 };
                let width = (ui.available_width() - history_space).max(1.0);
                let field = Button::new(label).truncate().fill(ui.visuals().faint_bg_color);
                if ui.add_sized([width, 44.0], field).accessible_name(l.tr("Formula Bar")).clicked() {
                    #[cfg(target_arch = "wasm32")]
                    if app.interaction == Interaction::Select && app.apply_host_mode("edit", ui.ctx()).is_err() { return; }
                    *page = Page::Grid;
                    app.begin_edit(None, true);
                }
                if app.interaction.host() {
                    history_button(app, ui, "edit.undo", crate::icons::Icon::Undo);
                    history_button(app, ui, "edit.redo", crate::icons::Icon::Redo);
                }
            }
        });

    });
    if app.editor.as_ref().is_some_and(|ed| ed.from_formula_bar || ed.python) {
        let rect = panel.response.rect;
        let available = (ui.available_height() * 0.25).clamp(44.0, 132.0);
        egui::Area::new(Id::unique("gridcraft.floating-formula"))
            .fixed_pos(rect.left_bottom())
            .movable(false)
            .order(egui::Order::Foreground)
            .show(ui.ctx(), |ui| {
                egui::Frame::popup(ui.style()).show(ui, |ui| {
                    let width = (rect.width() - 32.0).max(1.0);
                    ui.set_width(width);
                    formula_bar::editor_widget(app, ui, Id::unique("gridcraft.formula_bar"), theme::ui_font(16.0), true, width, available);
                });
            });
    }
}

/// The embedded reader keeps the sheet grid and visible sheet tabs at every viewport width.
pub(crate) fn reader(app: &mut SheetApp, ui: &mut Ui, t: theme::Tokens) {
    if let Some(doc) = app.session.active() {
        let wb = doc.wb.clone();
        // The native document menu overlays the lower left edge; keep its touch target
        // outside the sheet strip even after the user scrolls the tabs horizontally.
        let strip = egui::Frame::NONE.fill(t.tab_bar).inner_margin(egui::Margin { left: 54, right: 0, top: 0, bottom: 0 });
        egui::Panel::bottom("reader-sheets").exact_size(48.0)
            .frame(strip).show(ui, |ui| {
                egui::ScrollArea::horizontal().show(ui, |ui| {
                    ui.horizontal_centered(|ui| {
                        for (index, sheet) in wb.sheets.iter().enumerate() {
                            if sheet.visibility != gridcraft_engine::model::Visibility::Visible { continue; }
                            let selected = index == wb.active_sheet();
                            let fill = if selected { t.tab_active } else { t.tab_bar };
                            let label = egui::RichText::new(&sheet.name).color(t.text);
                            if ui.add(Button::new(label).fill(fill).min_size(egui::vec2(60.0, 44.0))).clicked() {
                                tabs::activate_sheet(app, index);
                            }
                        }
                    });
                });
            });
    }
    egui::CentralPanel::default().frame(egui::Frame::NONE.fill(t.grid_bg)).show(ui, |ui| grid::show(app, ui));
}

fn page_id(app: &SheetApp) -> Id {
    Id::unique("gridcraft.phone-page").with((app.session.active_window(), app.interaction as u8))
}

pub(crate) fn option(app: &SheetApp, ctx: &Context, key: &str) -> bool {
    ctx.data(|d| d.get_temp::<bool>(page_id(app).with(key)).unwrap_or_default())
}

pub(crate) fn tools_open(app: &SheetApp, ctx: &Context) -> bool {
    ctx.data(|data| data.get_temp::<Page>(page_id(app))) == Some(Page::Tools)
}

#[cfg(target_arch = "wasm32")]
pub(crate) fn open_tools(app: &mut SheetApp, ctx: &Context) -> Result<(), String> {
    if app.session.reader_mode || !app.interaction.host() { return Err("Workbook is read-only".into()); }
    app.settle_drafts()?;
    let id = page_id(app);
    ctx.memory_mut(|memory| { if let Some(focus) = memory.focused() { memory.surrender_focus(focus); } });
    ctx.data_mut(|data| {
        data.insert_temp(id, Page::Tools);
        data.insert_temp(id.with("tool-category"), 0usize);
    });
    ctx.request_repaint();
    Ok(())
}

#[cfg(target_arch = "wasm32")]
pub(crate) fn dismiss_sheet(app: &SheetApp, ctx: &Context) -> bool {
    let id = page_id(app);
    ctx.data_mut(|data| {
        let open = data.get_temp::<Page>(id).is_some_and(|page| page != Page::Grid);
        if open { data.insert_temp(id, Page::Grid); }
        open
    })
}

pub(crate) fn show(app: &mut SheetApp, ui: &mut Ui, t: theme::Tokens) {
    mobile_style(ui);
    #[cfg(target_arch = "wasm32")]
    if let Some(viewport) = web_sys::window().filter(|w| !w.frame_element().ok().flatten().is_some_and(|e| e.has_attribute("data-native-ime"))).and_then(|w| w.visual_viewport()) {
        let visible = ((viewport.offset_top() + viewport.height()) as f32 / ui.ctx().zoom_factor() - ui.cursor().top()).max(1.0);
        let previous = ui.scope_id().with("phone-visible-height");
        let occluded = visible + 8.0 < ui.available_height();
        if occluded {
            ui.set_max_height(visible);
            if app.editor.is_some() && ui.data(|d| d.get_temp::<i32>(previous)) != Some(visible.round() as i32) {
                app.grid.ensure_visible = true;
            }
        }
        ui.data_mut(|d| d.insert_temp(previous, if occluded { visible.round() as i32 } else { 0 }));
    }
    let id = page_id(app);
    let mut page = ui.data(|d| d.get_temp::<Page>(id)).unwrap_or_default();
    if let Some(bs) = app.backstage.take() {
        page = if bs.page == crate::backstage::Page::Options { Page::Settings } else { Page::File };
    }
    let workbook = app.session.active().is_some();
    if !workbook && app.chrome.file_tab && page != Page::Settings {
        page = Page::File;
    }
    let l = app.ui.language;
    egui::Panel::bottom("phone-nav").resizable(false).exact_size(50.0).show(ui, |ui| {
        ui.horizontal(|ui| {
            // Host menu slot (see host.html #menu-btn); keeps the mobile buttons clear of it.
            ui.add_space(56.0);
            let count = if app.chrome.file_tab { 4.0 } else { 3.0 };
            let w = ((ui.available_width() - (count - 1.0) * ui.spacing().item_spacing.x) / count).max(1.0);
            for (target, label) in [(Page::File, "File"), (Page::Sheets, "Sheets"), (Page::Tools, "Tools"), (Page::Settings, "Settings")] {
                if target == Page::File && !app.chrome.file_tab {
                    continue;
                }
                let available = workbook || matches!(target, Page::File | Page::Settings);
                if ui.add_enabled_ui(available, |ui| ui.add_sized([w, 44.0], Button::new(l.tr(label)).selected(page == target))).inner.clicked() {
                    if page == target {
                        page = Page::Grid;
                    } else if target == Page::Sheets || app.commit_edit(0, 0, false, false) {
                        page = target;
                    }
                }
            }
        });
    });
    // Select mode is for acting on what the finger picked, so the actions it needs are one tap
    // away instead of a trip through the tool catalogue.
    if workbook && page == Page::Grid && matches!(app.interaction, Interaction::Select | Interaction::Edit) && app.editor.is_none() && app.dialog.is_none() {
        selection_actions(app, ui);
    }
    if page == Page::PivotFields {
        egui::Panel::top("phone-pivot-fields").exact_size(ui.available_height().min(160.0)).show(ui, |ui| {
            egui::ScrollArea::vertical().show(ui, |ui| crate::pivot_pane::fields(app, ui));
        });
    }
    if page != Page::Grid && page != Page::PivotFields {
        let height = ui.available_height().max(1.0);
        // The tool catalogue is a grid of tiles: a short sheet would show one clipped row of it.
        let default = if page == Page::Tools { (height * 0.62).min(560.0) } else { (height * 0.38).min(320.0) };
        egui::Panel::bottom("phone-sheet")
            .resizable(true)
            .default_size(default)
            .size_range(height * 0.28..=height * 0.9)
            .frame(sheet_frame(ui))
            .show(ui, |ui| {
                // No title row: the nav button that opened the sheet closes it on a second tap.
                let category = 0;
                if page == Page::Tools {
                    tool_panes(app, ui, &mut page);
                } else {
                    egui::ScrollArea::vertical().auto_shrink([false, false]).id_salt(("phone-sheet", page as u8, category)).show(ui, |ui| match page {
                    Page::File => file(app, ui, &mut page),
                    Page::Sheets => sheets(app, ui, &mut page),
                    Page::Tools => {}
                    Page::Settings => settings(app, ui),
                    Page::Address => address(app, ui, &mut page),
                    Page::PivotFields => crate::pivot_pane::fields(app, ui),
                    Page::Grid => {}
                    });
                }
            });
    }
    if workbook {
        if page == Page::Grid || (page == Page::Tools && ui.available_height() > 150.0) {
            formula(app, ui, &mut page);
        }
        crate::widgets::notice_bar(app, ui);
        // A picked picture, chart or shape is usually under the finger, so its arrows sit in the
        // grid's free corner.
        let picked = app.selected_object.and_then(|o| {
            app.session.active().and_then(|d| d.wb.active()).and_then(|sh| sh.object_anchor(o)).map(|a| (o, (a.dx, a.dy)))
        });
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(t.grid_bg)).show(ui, |ui| {
            ui.add_enabled_ui(matches!(page, Page::Grid | Page::Tools | Page::PivotFields), |ui| grid::show(app, ui));
            if page == Page::Grid && let Some((object, at)) = picked && app.dialog.is_none() {
                move_pad(app, ui.ctx(), ui.max_rect(), object, at);
            }
        });
    }
    ui.data_mut(|d| d.insert_temp(id, page));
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

fn sheet_frame(ui: &Ui) -> egui::Frame {
    egui::Frame::NONE
        .fill(ui.visuals().panel_fill)
        .corner_radius(egui::CornerRadius { nw: 12, ne: 12, sw: 0, se: 0 })
        .inner_margin(egui::Margin::same(12))
        .stroke(egui::Stroke::new(1.0, ui.visuals().widgets.noninteractive.bg_stroke.color))
}

fn style_selected(style: &gridcraft_engine::model::Style, command: &str) -> bool {
    use gridcraft_engine::model::{HAlign, Underline, VAlign};
    match command {
        "home.bold" => style.font.bold,
        "home.italic" => style.font.italic,
        "home.underline" => style.font.underline != Underline::None,
        "home.strikethrough" => style.font.strike,
        "home.wrapText" => style.align.wrap,
        "home.alignLeft" => style.align.h == HAlign::Left,
        "home.alignCenter" => style.align.h == HAlign::Center,
        "home.alignRight" => style.align.h == HAlign::Right,
        "home.alignTop" => style.align.v == VAlign::Top,
        "home.alignMiddle" => style.align.v == VAlign::Center,
        "home.alignBottom" => style.align.v == VAlign::Bottom,
        _ => false,
    }
}

fn tool_button(ui: &mut Ui, id: &str, label: &str, width: f32, selected: bool) -> egui::Response {
    // Keep localized tool names inside their touch targets even on split-screen widths.
    let ink = if selected { ui.visuals().selection.stroke.color } else if ui.is_enabled() { ui.visuals().text_color() } else { ui.visuals().weak_text_color() };
    let text = ui.painter().layout(label.to_owned(), egui::FontId::proportional(12.5), ink, (width - 8.0).max(1.0));
    let (rect, response) = ui.allocate_exact_size(egui::vec2(width, (text.size().y + 8.0).max(44.0)), egui::Sense::click());
    response.widget_info(|| egui::WidgetInfo::selected(egui::Role::Button, ui.is_enabled(), selected, label));
    let fill = if selected { ui.visuals().selection.bg_fill } else if response.hovered() { ui.visuals().widgets.hovered.weak_bg_fill } else { ui.visuals().faint_bg_color };
    ui.painter().rect_filled(rect, 9.0, fill);
    ui.painter().galley(egui::pos2(rect.center().x - text.size().x * 0.5, rect.center().y - text.size().y * 0.5), text, ink);
    let _ = id;
    response.on_hover_text(label)
}

#[cfg(test)]
mod tests {
    use super::*;
    use egui_kittest::kittest::Queryable;

    #[test]
    fn phone_tool_groups_only_reference_real_commands() {
        for &(_, group) in GROUPS {
            for id in group { assert!(gridcraft_engine::find_command(id).is_some(), "{id}"); }
        }
    }

    #[test]
    fn phone_pivot_tools_collect_parameters_for_the_selected_report() {
        let mut session = gridcraft_engine::Session::new();
        session.new_workbook();
        session.execute("range.setValues", json!({"range":"A1","values":[["Region","Sales"],["East",10],["West",20]]})).unwrap();
        session.execute("selection.set", json!({"range":"A1:B3"})).unwrap();
        let created = session.execute("insert.pivotTable",json!({})).unwrap();
        session.execute("selection.set",json!({"range":created["anchor"]})).unwrap();
        let mut app = SheetApp::new(session,crate::Services::default());
        sheet_options::open(&mut app,"pivot.filter");
        let filter = app.dialog.take().unwrap();
        assert_eq!(filter.values["fields"],json!(["Region","Sales"]));
        assert_eq!(filter.values["pivot"],created["name"]);
        sheet_options::open(&mut app,"pivot.options");
        let options = app.dialog.take().unwrap();
        assert_eq!(options.values["id"],filter.values["id"]);
        sheet_options::open(&mut app,"pivot.changeSource");
        let source = app.dialog.take().unwrap();
        assert_eq!(source.command,Some("pivot.changeSource"));
        assert_eq!(source.values["pivot"],filter.values["id"]);
        assert!(source.fields.iter().any(|f| matches!(f,crate::dialogs::Field::Ref {key:"source",..})));
        app.run("selection.set",json!({"range":"Z100"})).unwrap();
        sheet_options::open(&mut app,"pivot.options");
        assert!(app.dialog.is_none());
    }

    #[test]
    fn phone_dialog_actions_collect_the_values_their_commands_need() {
        let mut session = gridcraft_engine::Session::new();
        session.new_workbook();
        let mut app = SheetApp::new(session, crate::Services::default());
        for (name, key, value, cmd) in [
            ("mobileTextBox", "text", "Quarterly results", "insert.textBox"),
            ("mobileSymbol", "char", "€", "insert.symbol"),
            ("mobileNewCellStyle", "name", "Emphasis", "home.newCellStyle"),
            ("mobileShape", "kind", "ellipse", "insert.shape"),
        ] {
            let mut dialog = crate::dialogs::Dialog::open(&mut app, name, json!({})).unwrap();
            assert_eq!(dialog.command, Some(cmd));
            dialog.set_value(key, json!(value));
            app.run(cmd, crate::dialogs::build_params(&dialog)).unwrap();
        }
    }

    #[test]
    fn hosted_file_shortcuts_leave_the_open_workbook_in_place() {
        let mut session = gridcraft_engine::Session::new();
        session.new_workbook();
        let mut app = SheetApp::new(session, crate::Services::default());
        app.interaction = Interaction::Edit;
        let current = app.session.active().unwrap().uid;
        for id in ["file.new", "file.open", "file.close", "view.newWindow", "file.saveAs"] {
            assert!(app.run(id, json!({})).is_err(), "{id}");
        }
        assert_eq!(app.session.active().unwrap().uid, current);
        assert_eq!(app.session.documents().len(), 1);
    }

    #[test]
    fn phone_tools_sheets_and_settings_share_the_workbook() {
        let mut session = gridcraft_engine::Session::new();
        session.new_workbook();
        let mut app = SheetApp::new(session, crate::Services::default());
        app.use_prepared_fonts();
        let mut h = egui_kittest::Harness::builder()
            .with_size(egui::vec2(360.0, 640.0))
            .with_context_setup(|ctx| {
                ctx.set_fonts(crate::theme::pinned_font_definitions());
                crate::theme::apply(ctx, false);
            })
            .renderer(egui_kittest::LazyRenderer::Uninitialized { textures_delta: Default::default(), builder: None })
            .build_ui_state(
                |ui, app: &mut SheetApp| {
                    app.logic(ui.ctx());
                    app.ui(ui);
                },
                app,
            );
        h.run_steps(4);
        h.get_by_label("Tools").click();
        h.run_steps(3);
        assert!(h.get_by_label("Bold").rect().min.y > 200.0, "tools leave the document visible above the sheet");
        let search = h.get_by_label("Search").rect();
        assert!(search.max.x < h.get_by_label("Bold").rect().min.x, "categories belong beside the tools");
        h.get_by_label("Search").click();
        h.run_steps(3);
        assert!(h.query_by_label("Bold").is_none(), "an empty search does not show the font category");
        let field = page_id(h.state()).with("tool-search");
        h.ctx.memory_mut(|memory| memory.request_focus(field));
        h.input_mut().events.push(egui::Event::Text("bold".into()));
        h.run_steps(3);
        assert!(h.get_by_label("Bold").rect().min.x > search.max.x, "search results stay in the right pane");
        h.query_all_by_label("Font").find(|node| node.rect().max.x <= search.max.x + 1.0).unwrap().click();
        h.run_steps(3);
        assert!(h.query_by_label("Italic").is_some(), "switching categories ignores the previous query");
        h.get_by_label("Bold").click();
        h.run_steps(3);
        assert!(h.state().session.active().unwrap().is_dirty());
        h.get_by_label("Italic").click();
        h.run_steps(3);
        let style = crate::ribbon::active_style(h.state());
        assert!(style.font.bold && style.font.italic, "consecutive formatting retains the selected range");
        // The sheet has no title row: the nav button that opened it closes it again.
        h.get_by_label("Tools").click();
        h.run_steps(3);
        h.get_by_label("Sheets").click();
        h.run_steps(3);
        let count = h.state().session.active().unwrap().wb.sheets.len();
        h.get_by_label("Insert Sheet").click();
        h.run_steps(3);
        assert_eq!(h.state().session.active().unwrap().wb.sheets.len(), count + 1);
        h.get_by_label("Settings").click();
        h.run_steps(3);
        h.input_mut().events.push(egui::Event::PointerMoved(egui::pos2(180.0, 500.0)));
        h.input_mut().events.push(egui::Event::MouseWheel {
            unit: egui::MouseWheelUnit::Point, delta: egui::vec2(0.0, -200.0), phase: egui::TouchPhase::Move,
            modifiers: egui::Modifiers::NONE, source: egui::MouseWheelSource::Unknown,
        });
        h.run_steps(10);
        h.get_by_label("125%").click();
        h.run_steps(3);
        assert_eq!(h.state().session.active().unwrap().wb.active().unwrap().zoom, 125);
        h.set_size(egui::vec2(1100.0, 700.0));
        h.run_steps(4);
        assert!(h.query_by_label("Name Box").is_some());
    }
}
