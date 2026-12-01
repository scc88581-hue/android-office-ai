// Supplemental mobile dialog strings, used when an engine's upstream catalog lacks a label.
// Index by English key once. Borrow the selected column from the embedded TSV.
use std::collections::HashMap;
use std::sync::LazyLock;

static TABLE: LazyLock<HashMap<&'static str, &'static str>> = LazyLock::new(|| {
    super::DIALOG_STRINGS.lines().skip(1).filter_map(|row| row.split_once('\t')).collect()
});

pub(super) fn translated(language: &str, key: &str) -> Option<&'static str> {
    let language = match language { "zh" => "zh-hans", "pt" => "pt-br", other => other };
    let row = TABLE.get(key)?;
    let header = super::DIALOG_STRINGS.lines().next()?;
    let index = header.split('\t').skip(1).position(|tag| tag == language)?;
    row.split('\t').nth(index).filter(|value| !value.is_empty())
}
