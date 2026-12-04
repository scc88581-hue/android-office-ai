//! Touch choices for commands whose empty parameter object cannot describe an edit.
use super::{row, SheetApp};
use crate::dialogs::Dialog;
use egui::Ui;
use serde_json::{json, Value};

pub(crate) fn open(app: &mut SheetApp, cmd: &str) {
    let Some(doc) = app.session.active() else { return };
    let Some(sheet) = doc.wb.active() else { return };
    let Some(command) = gridcraft_engine::find_command(cmd) else { return };
    let mut data = json!({"cmd":cmd,"label":command.label,"range":doc.selection.current().a1()});
    if cmd.starts_with("pivot.") {
        let Some(name) = crate::pivot_pane::active_pivot(app) else {
            app.message = Some(("PivotTable".into(),app.ui.language.tr("Select a PivotTable first.").into()));
            return;
        };
        data["pivot"] = json!(name);
        let Some(pivot) = sheet.pivots.iter().find(|p|p.name==name) else { return };
        data["id"] = json!(pivot.id);
        data["sheetUid"] = json!(sheet.uid.get());
        if cmd == "pivot.changeSource" {
            let params = json!({"pivot":pivot.id, "source":pivot.source, "name":pivot.name});
            app.open_dialog("mobilePivotSource", params);
            return;
        }
        if cmd == "pivot.filter" {
            match gridcraft_engine::pivot::source_columns(&doc.wb, &pivot.source, doc.wb.active_sheet()) {
                Ok((_, _, fields)) => data["fields"] = json!(fields),
                Err(error) => { app.message = Some((app.ui.language.tr(command.label).into(), error)); return; }
            }
        }
    }
    let print = &sheet.print;
    let (width,height) = print.fit_to.unwrap_or((1,0));
    data["fit"] = json!(print.fit_to.is_some());
    data["width"] = json!(width);
    data["height"] = json!(height);
    data["scale"] = json!(print.scale);
    app.open_dialog("mobileSheetOption",data);
}

pub(crate) fn body(app: &mut SheetApp, ui: &mut Ui, dialog: &mut Dialog) -> bool {
    use gridcraft_engine::model::{Orientation,PivotLayout};
    let Some(doc)=app.session.active() else {return true};
    let Some(sheet)=doc.wb.active() else {return true};
    let lang=app.ui.language;
    let cmd=dialog.values["cmd"].as_str().unwrap_or("").to_owned();
    let print=&sheet.print;
    let mut picked=None;
    let mut choice=|ui: &mut Ui, label: &str, active: bool, params: Value| {
        if row(ui,lang.tr(label),active) { picked=Some(params); }
    };
    match cmd.as_str() {
        "pageLayout.theme" => {
            for (name,_) in gridcraft_engine::cmd::view::themes() {
                choice(ui,name,name==doc.wb.theme.name,json!({"name":name}));
            }
        }
        "pageLayout.orientation" => {
            for (label,id,active) in [("Portrait","portrait",print.orientation==Orientation::Portrait),
                                      ("Landscape","landscape",print.orientation==Orientation::Landscape)] {
                choice(ui,label,active,json!({"orientation":id}));
            }
        }
        "pageLayout.size" => {
            for paper in ["A4","Letter","Legal","A3","A5","A6","Tabloid","Executive","B4","B5","B6",
                          "Japanese Postcard","Japanese Double Postcard","Japanese Envelope #3","Japanese Envelope #4",
                          "Japanese Envelope Kaku #2","Japanese Envelope Kaku #3","B4 (ISO)","B5 (ISO)","B6 (ISO)"] {
                choice(ui,paper,paper==print.paper,json!({"paper":paper}));
            }
        }
        "pageLayout.breaks" => {
            for (label,key) in [("Insert Page Break","insert"),("Remove Page Break","remove"),("Reset All Page Breaks","reset")] {
                choice(ui,label,false,json!({(key):true}));
            }
        }
        "pageLayout.printArea" => {
            let range=&dialog.values["range"];
            ui.label(range.as_str().unwrap_or(""));
            choice(ui,"Set Print Area",false,json!({"range":range}));
            if print.print_area.is_some() { choice(ui,"Clear Print Area",false,json!({"clear":true})); }
        }
        "pageLayout.scaleToFit" => {
            let mut fit=dialog.values["fit"].as_bool().unwrap_or(false);
            ui.horizontal_wrapped(|ui| {
                ui.selectable_value(&mut fit,false,lang.tr("Scale"));
                ui.selectable_value(&mut fit,true,lang.tr("Fit to"));
            });
            dialog.values.insert("fit".into(),json!(fit));
            for (key,label,min,max) in [("scale","Scale (%)",10,400),("width","Pages wide",0,32767),("height","Pages tall",0,32767)] {
                if fit == (key=="scale") {continue;}
                let mut value=dialog.values[key].as_u64().unwrap_or_default();
                ui.horizontal(|ui| {
                    ui.label(lang.tr(label));
                    if ui.add(egui::DragValue::new(&mut value).range(min..=max)).changed() {
                        dialog.values.insert(key.into(),json!(value));
                    }
                });
            }
            let params=if fit {json!({"width":dialog.values["width"],"height":dialog.values["height"]})} else {json!({"scale":dialog.values["scale"]})};
            choice(ui,"Apply",false,params);
        }
        "data.showLevels" => {
            for (is_row,label) in [(true,"Rows"),(false,"Columns")] {
                let n=crate::outline::Axis::of(sheet,is_row).levels;
                if n==0 {continue;}
                ui.label(lang.tr(label));
                ui.horizontal_wrapped(|ui| { for level in 1..=n+1 {
                    if ui.add_sized([44.,44.],egui::Button::new(level.to_string())).clicked() {
                        picked=Some(json!({(if is_row {"rows"} else {"cols"}):level}));
                    }
                }});
            }
        }
        _ => {
            if dialog.values["sheetUid"].as_u64() != Some(sheet.uid.get()) {return true;}
            let Some(p)=sheet.pivots.iter().find(|p| Some(p.name.as_str())==dialog.values["pivot"].as_str() && Some(u64::from(p.id))==dialog.values["id"].as_u64()) else {return true};
            let name = &p.name;
            ui.strong(name);
            match cmd.as_str() {
                "pivot.options" => {
                    ui.label(lang.tr("Enable show details"));
                    for (label, on) in [("On", true), ("Off", false)] {
                        choice(ui, label, p.enable_show_details == on, json!({"pivot":name,"enableShowDetails":on}));
                    }
                }
                "pivot.filter" => {
                    match super::pivot_options::filter(ui,lang,&doc.wb,p,dialog) {
                        Ok(params) => picked = params,
                        Err(error) => app.message = Some((dialog.title.clone(), error)),
                    }
                }
                "pivot.reportLayout" => for (label,id,layout) in [("Compact","compact",PivotLayout::Compact),("Outline","outline",PivotLayout::Outline),("Tabular","tabular",PivotLayout::Tabular)] {
                    choice(ui,label,p.layout==layout,json!({"pivot":name,"layout":id}));
                },
                "pivot.grandTotals" => for (label,id,r,c) in [("Off","off",false,false),("Rows","rows",true,false),("Columns","columns",false,true),("Rows and columns","on",true,true)] {
                    choice(ui,label,(r,c)==(p.grand_totals_rows,p.grand_totals_cols),json!({"pivot":name,"mode":id}));
                },
                "pivot.subtotals" => for (label,id,on,top) in [("None","none",false,false),("Top","top",true,true),("Bottom","bottom",true,false)] {
                    choice(ui,label,on==p.subtotals && (!on || top==p.subtotals_top),json!({"pivot":name,"mode":id}));
                },
                "pivot.style" => for (kind,n) in [("Light",28),("Medium",28),("Dark",28)] {
                    ui.collapsing(lang.tr(kind),|ui| {
                        for i in 1..=n {
                            let style=format!("PivotStyle{kind}{i}");
                            choice(ui,&style,p.style==style,json!({"pivot":name,"style":style}));
                        }
                    });
                },
                _ => return true,
            }
        }
    }
    let Some(params)=picked else {return false};
    match app.run(&cmd,params) {
        Ok(_) => true,
        Err(error) => {app.message=Some((dialog.title.clone(),crate::clean_error(&error)));false}
    }
}
