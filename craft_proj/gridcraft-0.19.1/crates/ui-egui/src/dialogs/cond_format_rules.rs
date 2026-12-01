use super::{Json, SheetApp, json};

/// The list scrolls inside the dialog: a sheet read from a file can carry thousands of rules, and
/// a list laid out in full made the window as tall as all of them (issue #3321).
const LIST_HEIGHT: f32 = 360.0;

pub(super) fn manage_rules(app: &mut SheetApp, ui: &mut egui::Ui) {
    // Read the rules in place: running `home.manageRules` for them each frame copied and
    // serialised every rule and journaled a step 60 times a second.
    let count = app.session.active().and_then(|d| d.wb.active()).map_or(0, |sh| sh.cond_formats.len());
    if count == 0 {
        ui.label("There are no conditional formatting rules on this sheet.");
        return;
    }
    let mut action: Option<Json> = None;
    let phone = app.interaction.host() || crate::mobile::enabled(ui.ctx());
    let action_height = if phone { 44.0 } else { ui.spacing().interact_size.y };
    let row_height = if phone { action_height + ui.text_style_height(&egui::TextStyle::Body) + ui.spacing().item_spacing.y } else { action_height };
    egui::ScrollArea::new([!phone, true]).max_height(LIST_HEIGHT).auto_shrink([false, true]).show_rows(ui, row_height, count, |ui, rows| {
        let Some(sh) = app.session.active().and_then(|d| d.wb.active()) else { return };
        for i in rows {
            let Some(cf) = sh.cond_formats.get(i) else { break };
            let kind = serde_json::to_value(&cf.rule).ok().and_then(|r| r.as_object().and_then(|o| o.keys().next().cloned())).unwrap_or_default();
            let ranges = cf.ranges.iter().map(|r| r.a1()).collect::<Vec<_>>().join(",");
            let summary = format!("{}. {kind}  applies to {ranges}", i + 1);
            if phone { ui.add(egui::Label::new(&summary).truncate()); }
            ui.horizontal(|ui| {
                if !phone { ui.label(&summary); }
                if ui.add_sized([action_height, action_height], egui::Button::new("▲")).clicked() {
                    action = Some(json!({"moveUp": i}));
                }
                if ui.add_sized([action_height, action_height], egui::Button::new("▼")).clicked() {
                    action = Some(json!({"moveDown": i}));
                }
                if ui.add_sized([if app.interaction.host() { 68.0 } else { 42.0 }, action_height], egui::Button::new(app.ui.language.tr("Delete"))).clicked() {
                    action = Some(json!({"delete": i}));
                }
            });
        }
    });
    if let Some(params) = action {
        app.run_or_alert("home.manageRules", params);
    }
}
