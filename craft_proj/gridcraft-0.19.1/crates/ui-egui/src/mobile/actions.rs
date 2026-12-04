use super::{SheetApp, row};
use crate::dialogs::Dialog;
use egui::Ui;
use serde_json::{Value, json};

fn button(app: &SheetApp, ui: &mut Ui, label: &str) -> bool {
    row(ui, app.ui.language.tr(label), false)
}

pub(super) fn chart(app: &mut SheetApp, cmd: &str) {
    let Some(chart) = app
        .selected_object
        .filter(|o| o.kind.name() == "chart")
        .and_then(|o| app.session.active()?.wb.active()?.charts.iter().find(|c| c.id == o.id))
    else {
        app.message = Some(("Chart Design".into(), app.ui.language.tr("Select a chart first.").into()));
        return;
    };
    let dialog = match cmd {
        "chart.selectData" => "selectData",
        "chart.move" => "mobileChartMove",
        _ => "mobileChart",
    };
    app.open_dialog(dialog, json!({"chart":chart.id,"command":cmd}));
}

pub(super) fn arrange(app: &mut SheetApp, cmd: &str) {
    let Some(o) = app.selected_object else {
        app.message = Some(("Arrange".into(), app.ui.language.tr("Select an object first.").into()));
        return;
    };
    let items = match app.run("arrange.selectionPane", json!({})) {
        Ok(v) => v,
        Err(e) => {
            app.message = Some(("Arrange".into(), e));
            return;
        }
    };
    app.open_dialog("mobileArrange", json!({"command":cmd,"kind":o.kind.name(),"id":o.id,"items":items,"ids":[o.id]}));
}

pub(super) fn filter(app: &mut SheetApp, ui: &Ui) {
    let Some(doc) = app.session.active() else { return };
    let Some(sh) = doc.wb.active() else { return };
    let cell = doc.selection.active;
    let existing = sh.autofilter.as_ref().map(|filter| filter.range);
    let table = sh.table_at(cell).map(|table| table.range);
    if let (Some(table), Some(installed)) = (table, existing)
        && table != installed
    {
        app.message = Some(("Filter".into(), app.ui.language.tr("Clear the existing worksheet filter before filtering another table.").into()));
        return;
    }
    let range = table.or(existing).unwrap_or_else(|| gridcraft_engine::selection::current_region(sh, cell));
    if !range.contains(cell) {
        app.message = Some(("Filter".into(), app.ui.language.tr("Select a cell in the filter range.").into()));
        return;
    }
    app.grid.filter_menu = Some((cell.col, range.start.row, ui.ctx().content_rect().center()));
}

pub(crate) fn show(app: &mut SheetApp, ui: &mut Ui, d: &mut Dialog) -> bool {
    let Some(doc) = app.session.active() else { return true };
    let wb = doc.wb.clone();
    let Some(sh) = wb.active() else { return true };
    if d.values["sheetUid"].as_u64() != Some(sh.uid.get()) {
        return true;
    }
    let cmd = d.values.get("command").and_then(Value::as_str).unwrap_or("").to_owned();
    let mut edit = None;
    match d.name.as_str() {
        "mobileChart" => {
            let Some(chart) = sh.charts.iter().find(|c| Some(u64::from(c.id)) == d.values["chart"].as_u64()) else { return true };
            ui.strong(format!("{} · {}", sh.name, chart.title.clone().unwrap_or_else(|| format!("#{}", chart.id))));
            let mut params = None;
            match cmd.as_str() {
                "chart.changeType" => {
                    for (family, subtype, label) in crate::dialogs::charts::ALL_CHARTS {
                        let selected = chart.kind == gridcraft_engine::cmd::insert::chart_kind(family, subtype);
                        if row(ui, app.ui.language.tr(label), selected) && !selected {
                            params = Some(json!({"type":family, "subtype":subtype}));
                        }
                    }
                }
                "chart.quickLayout" => {
                    for i in 1..=6 {
                        if button(app, ui, &format!("{} {i}", app.ui.language.tr("Layout"))) {
                            params = Some(json!({"layout":i}));
                        }
                    }
                }
                "chart.changeColors" => {
                    for (name, palette) in [("Colorful", "colorful"), ("Monochrome", "monochrome"), ("Accent 1", "accent1")] {
                        if button(app, ui, name) {
                            params = Some(json!({"palette":palette}));
                        }
                    }
                }
                "chart.set" => {
                    for (name, side) in [("Legend: Bottom", "bottom"), ("Legend: Right", "right"), ("Legend: Top", "top"), ("Legend: None", "none")] {
                        if button(app, ui, name) {
                            params = Some(json!({"legend":side}));
                        }
                    }
                }
                "chart.addElement" => {
                    for (label, key, on) in [
                        ("Chart Title", "title", chart.title.as_ref().is_none_or(|s|!s.is_empty())),
                        ("Data Labels","dataLabels",chart.data_labels), ("Data Table","dataTable",chart.data_table.is_some()),
                        ("Gridlines","gridlines",chart.gridlines), ("Axis Titles","axisTitles",chart.x_title.is_some() || chart.y_title.is_some())] {
                        if row(ui,app.ui.language.tr(label),on) {
                            params = Some(json!({"element":key,"on":!on}));
                        }
                    }
                    let lang = app.ui.language;
                    ui.collapsing(lang.tr("Trendline"), |ui| {
                        for (i,series) in chart.series.iter().enumerate() {
                            if series.trendlines.is_empty() && !gridcraft_chart::supports_trendline(gridcraft_chart::series_plot_kind(chart,i)) { continue; }
                            ui.push_id(i, |ui| {
                                ui.strong(series.name.clone().unwrap_or_else(|| format!("{} {}",lang.tr("Series"),i+1)));
                                for (index,line) in series.trendlines.iter().enumerate() {
                                    use gridcraft_engine::model::TrendlineKind::*;
                                    let kind = match line.kind {
                                        Linear => "Linear", Exponential => "Exponential", Logarithmic => "Logarithmic",
                                        Polynomial(_) => "Polynomial", Power => "Trendline|Power", MovingAverage(_) => "Moving Average",
                                    };
                                    let label = line.name.as_deref().unwrap_or_else(|| lang.tr(kind));
                                    if row(ui, &format!("{} · {} ({})",lang.tr("Remove"),label,index+1),false) {
                                        params = Some(json!({"element":"trendline","on":false,"series":i,"trendlineIndex":index}));
                                    }
                                }
                                if gridcraft_chart::supports_trendline(gridcraft_chart::series_plot_kind(chart,i)) &&
                                    row(ui,&format!("{} · {}",lang.tr("Add"),lang.tr("Linear")),false) {
                                    params = Some(json!({"element":"trendline","on":true,"series":i,"type":"linear"}));
                                }
                            });
                        }
                    });
                }
                "chart.formatSelection" => {
                    ui.push_id((sh.uid.get(),chart.id), |ui| {
                        crate::panes::format_chart_by_id(app,ui,chart.id);
                    });
                }
                "chart.switchRowColumn" | "chart.delete" => {
                    if button(app, ui, if cmd == "chart.delete" { "Delete Chart" } else { "Switch Row/Column" }) {
                        params = Some(json!({}));
                    }
                }
                _ => return true,
            }
            if let Some(mut p) = params {
                p["chart"] = json!(chart.id);
                edit = Some((cmd, p));
            }
        }
        "mobileSparkline" => {
            let Some(location)=d.values.get("location").and_then(Value::as_str) else { return true };
            let Some(spark)=sh.sparklines.iter().find(|sp|sp.cell.a1()==location) else { return true };
            ui.strong(format!("{} · {location}", sh.name));
            use gridcraft_engine::model::SparklineKind;
            for (label,value,kind) in [("Line","line",SparklineKind::Line),("Column","column",SparklineKind::Column),("Win/Loss","winLoss",SparklineKind::WinLoss)] {
                if row(ui,app.ui.language.tr(label),spark.kind==kind) && spark.kind!=kind {
                    edit=Some(("insert.sparkline".into(),json!({"action":"changeType","type":value,"location":location})));
                }
            }
            if button(app,ui,"Clear Sparkline") {
                edit=Some(("insert.sparkline".into(),json!({"action":"clear","location":location})));
            }
        }
        "mobileSlicer" => {
            let Some(slicer) = sh.slicers.iter().find(|s| Some(u64::from(s.id)) == d.values["slicer"].as_u64()) else { return true };
            ui.strong(if slicer.caption.is_empty() { &slicer.column } else { &slicer.caption });
            if button(app, ui, "Clear Filter") {
                app.run_or_alert("slicer.clear", json!({"slicer":slicer.id}));
            }
            let mut multi = d.values.get("multi").and_then(Value::as_bool).unwrap_or(false);
            ui.checkbox(&mut multi, app.ui.language.tr("Multi-Select"));
            d.values.insert("multi".into(),json!(multi));
            for (value,on) in gridcraft_engine::cmd::slicer::slicer_items(&wb,wb.active_sheet(),slicer) {
                if row(ui,&value,on) {
                    app.run_or_alert("slicer.toggle",json!({"slicer":slicer.id,"value":value,"multi":multi}));
                }
            }
        }
        "mobileSheet" => {
            ui.strong(&sh.name);
            for (label, dialog) in
                [("Rename", "renameSheet"), ("Move or Copy…", "mobileMoveSheet"), ("Tab Color", "mobileTabColor"), ("Unhide Sheet", "unhideSheet")]
            {
                if button(app, ui, label) {
                    app.open_dialog(dialog, json!({"sheet":wb.active_sheet()}));
                    return true;
                }
            }
            let visible = wb.sheets.iter().filter(|s| s.visibility == gridcraft_engine::model::Visibility::Visible).count();
            ui.add_enabled_ui(visible > 1, |ui| {
                if button(app, ui, "Hide Sheet") {
                    edit = Some(("sheet.hide".into(), json!({"sheet":wb.active_sheet()})));
                }
                if button(app, ui, "Delete Sheet") {
                    app.open_dialog("mobileDeleteSheet", json!({"sheet":wb.active_sheet()}));
                }
            });
            if app.dialog.is_some() {
                return true;
            }
        }
        "mobileMoveSheet" => {
            ui.strong(&sh.name);
            let mut copy = d.values.get("copy").and_then(Value::as_bool).unwrap_or(false);
            ui.checkbox(&mut copy, app.ui.language.tr("Create a copy"));
            d.values.insert("copy".into(), json!(copy));
            ui.label(app.ui.language.tr("Place before"));
            let source = wb.active_sheet();
            for (i, sheet) in wb.sheets.iter().enumerate() {
                if (copy || i != source) && button(app, ui, &sheet.name) {
                    let to = if !copy && i > source { i - 1 } else { i };
                    edit = Some(("sheet.move".into(), json!({"sheet":source,"copy":copy,"to":to})));
                }
            }
            if button(app, ui, "Move to end") {
                edit = Some(("sheet.move".into(), json!({"sheet":source,"copy":copy,"to":wb.sheets.len()})));
            }
        }
        "mobileTabColor" => {
            ui.strong(&sh.name);
            if let Some(color) = color_choice(app, ui) {
                edit = Some(("sheet.tabColor".into(), json!({"sheet":wb.active_sheet(),"color":color})));
            }
        }
        "mobileRules" => {
            let range = doc.selection.current().a1();
            ui.strong(format!("{} · {range}", sh.name));
            if cmd == "home.clearRules" {
                for (name, params) in
                    [("Clear Rules from Selected Cells", json!({"range":range})), ("Clear Rules from Entire Sheet", json!({"sheet":true}))]
                {
                    if button(app, ui, name) {
                        edit = Some((cmd.clone(), params));
                    }
                }
            } else {
                for (name, kind, op) in [("Greater Than…", "cellIs", "greater"), ("Less Than…", "cellIs", "less"), ("Formula", "expression", "")]
                {
                    if button(app, ui, name) {
                        app.open_dialog("cfQuick", json!({"type":kind,"operator":op,"title":name}));
                        return true;
                    }
                }
                for (label, rule) in [
                    ("Duplicate Values", json!({"type":"duplicate"})),
                    ("Data Bar", json!({"type":"dataBar","color":"#4472C4"})),
                    ("Color Scale", json!({"type":"colorScale","colors":["#F8696B","#FFEB84","#63BE7B"]})),
                    ("Icon Set", json!({"type":"iconSet","set":"3Arrows"})),
                ] {
                    if button(app, ui, label) {
                        edit = Some((cmd.clone(), json!({"rule":rule,"range":range})));
                    }
                }
            }
        }
        "mobileArrange" => {
            let kind = d.values["kind"].clone();
            let mut ids = d.values["ids"].as_array().cloned().unwrap_or_default();
            if let Some(items) = d.values["items"].as_array() {
                for item in items.iter().filter(|i| i["kind"] == kind) {
                    let id = &item["id"];
                    let mut picked = ids.contains(id);
                    if ui.checkbox(&mut picked, format!("{} · {}", item["name"].as_str().unwrap_or(""), item["at"].as_str().unwrap_or(""))).changed()
                    {
                        ids.retain(|i| i != id);
                        if picked {
                            ids.push(id.clone());
                        }
                    }
                }
            }
            d.values.insert("ids".into(), json!(ids));
            ui.add_enabled_ui(ids.len() >= 2, |ui| {
                for (name, align) in
                    [("Left", "left"), ("Center", "center"), ("Right", "right"), ("Top", "top"), ("Middle", "middle"), ("Bottom", "bottom")]
                {
                    if button(app, ui, name) {
                        edit = Some(("arrange.align".into(), json!({"ids":ids,"kind":kind,"align":align})));
                    }
                }
            });
        }
        _ => return true,
    }
    if let Some((id, p)) = edit {
        match app.run(&id, p) {
            Ok(_) => return true,
            Err(e) => app.message = Some((d.title.clone(), e)),
        }
    }
    false
}

fn color_choice(app: &SheetApp, ui: &mut Ui) -> Option<&'static str> {
    let mut result = None;
    ui.horizontal_wrapped(|ui| {
        for (label, hex) in [("Blue", "#4472C4"), ("Red", "#C0504D"), ("Green", "#548235"), ("Orange", "#ED7D31"), ("Purple", "#8064A2")] {
            let color = egui::Color32::from_hex(hex).unwrap_or(egui::Color32::GRAY);
            if ui.add_sized([44.0, 44.0], egui::Button::new("●").fill(color)).on_hover_text(app.ui.language.tr(label)).clicked() {
                result = Some(hex);
            }
        }
    });
    if button(app, ui, "Automatic") {
        result = Some("none");
    }
    result
}
