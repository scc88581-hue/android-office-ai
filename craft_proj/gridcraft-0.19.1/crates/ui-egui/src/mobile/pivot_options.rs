use super::row;
use crate::{dialogs::Dialog, i18n::Language};
use gridcraft_engine::{model::{PivotTable, Workbook}, pivot};
use serde_json::{json, Map, Value};

/// Keep item choices in the dialog until Apply. Building the distinct list is a one-time
/// operation for the selected field, including the date grouping used by the report.
pub(super) fn filter(
    ui: &mut egui::Ui, lang: Language, workbook: &Workbook, pivot: &PivotTable, dialog: &mut Dialog,
) -> Result<Option<Value>, String> {
    let Some(field) = dialog.values.get("field").and_then(Value::as_str).map(str::to_owned) else {
        ui.label(lang.tr("Field"));
        let mut chosen = None;
        for field in dialog.values["fields"].as_array().into_iter().flatten().filter_map(Value::as_str) {
            if row(ui, field, false) { chosen = Some(field.to_owned()); }
        }
        if let Some(field) = chosen {
            let source = pivot::read_source(workbook, &pivot.source, workbook.active_sheet())?;
            let Some(col) = source.col(&field) else { return Ok(None) };
            let group = pivot.rows.iter().chain(&pivot.columns)
                .find(|f| f.source_col.eq_ignore_ascii_case(&field)).map(|f| f.date_group).unwrap_or_default();
            let items = pivot::distinct_labels(workbook, &source, col, group, 100_001);
            if items.len() > 100_000 { return Err(lang.tr("Too many items").into()); }
            let existing = pivot.filters.iter().find(|f| f.source_col.eq_ignore_ascii_case(&field))
                .and_then(|f| f.selected.as_ref());
            let overrides: Map<String, Value> = existing.into_iter().flatten()
                .map(|label| (label.to_ascii_lowercase(), Value::Bool(true))).collect();
            dialog.result = Some(Value::Object(overrides));
            dialog.values.insert("all".into(), json!(existing.is_none()));
            dialog.values.insert("items".into(), json!(items));
            dialog.values.insert("field".into(), json!(field));
        }
        return Ok(None);
    };
    if row(ui, &format!("{} · {}", lang.tr("Field"), field), false) {
        dialog.values.remove("field");
        return Ok(None);
    }
    let mut all = dialog.values["all"].as_bool() == Some(true);
    let overrides = dialog.result.as_mut().and_then(Value::as_object_mut).expect("field selection initialized");
    let mut every = all && overrides.is_empty();
    if ui.checkbox(&mut every, lang.tr("Select All")).changed() {
        all = every;
        overrides.clear();
        dialog.values.insert("all".into(), json!(all));
    }
    let items = dialog.values["items"].as_array().expect("field items initialized");
    egui::ScrollArea::vertical().id_salt("pivot-filter-items").max_height(264.)
        .show_rows(ui, 44., items.len(), |ui, range| {
            for item in &items[range] {
                let Some(label) = item.as_str() else { continue };
                let key = label.to_ascii_lowercase();
                let mut checked = all != overrides.contains_key(&key);
                if ui.add_sized([ui.available_width(),44.],egui::Checkbox::new(&mut checked,label)).changed() {
                    if checked == all { overrides.remove(&key); } else { overrides.insert(key, Value::Bool(true)); }
                }
            }
        });
    if !row(ui, lang.tr("Apply"), false) { return Ok(None); }
    let selected = if overrides.is_empty() && all { Value::Null } else {
        let labels: Vec<_> = items.iter().filter_map(Value::as_str)
            .filter(|label| all != overrides.contains_key(&label.to_ascii_lowercase())).collect();
        if labels.is_empty() { return Err(lang.tr("You must select at least one item.").into()); }
        json!(labels)
    };
    Ok(Some(json!({"pivot":pivot.name,"field":field,"selected":selected})))
}
