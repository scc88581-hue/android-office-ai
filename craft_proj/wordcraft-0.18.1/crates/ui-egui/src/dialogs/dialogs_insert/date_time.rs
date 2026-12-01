//! Date & Time insertion dialog (Word-style format and language selection).
use egui::{Stroke, Ui};
use serde::Serialize;
use serde_json::{Value, json};

use super::buttons;
use super::field::DATE_FORMATS;
use crate::WordApp;
use crate::theme::Tokens;

const LANGUAGES: &[(&str, &str)] = &[
    ("en-US", "English (United States)"),
    ("pt-BR", "Português (Brasil)"),
    ("zh-Hans", "简体中文"),
    ("zh-Hant", "繁體中文"),
    ("ja", "日本語"),
    ("ko", "한국어"),
    ("vi", "Tiếng Việt"),
    ("id", "Bahasa Indonesia"),
    ("th", "ไทย"),
    ("es", "Español"),
    ("fr", "Français"),
    ("de", "Deutsch"),
];

fn date_language(tag: &str) -> &'static str {
    let tag = tag.to_ascii_lowercase().replace('_', "-");
    if tag.starts_with("zh") {
        return if tag.split('-').any(|s| matches!(s, "tw" | "hant" | "hk" | "mo")) { "zh-Hant" } else { "zh-Hans" };
    }
    let primary = tag.split('-').next().unwrap_or("");
    LANGUAGES.iter().find(|(code, _)| code.split('-').next() == Some(primary)).map_or("en-US", |v| v.0)
}

/// Predefined Portuguese (Brazil) date and time format pictures.
const PT_DATE_FORMATS: &[&str] = &[
    "dd/MM/yyyy",
    "dddd, d 'de' MMMM 'de' yyyy",
    "d 'de' MMMM 'de' yyyy",
    "dd/MM/yy",
    "yyyy-MM-dd",
    "d-MMM-yy",
    "dd.MM.yyyy",
    "d MMMM yyyy",
    "MMM-yy",
    "dd/MM/yyyy HH:mm",
    "dd/MM/yyyy HH:mm:ss",
    "HH:mm",
    "HH:mm:ss",
];

/// The date preview list consists of document values (not interface strings).
/// The i18n audit recognizes these dynamic values instead of treating month names as UI labels.
#[cfg(test)]
pub(crate) fn date_time_preview_matches(value: &str) -> bool {
    PT_DATE_FORMATS.iter().chain(DATE_FORMATS.iter()).any(|picture| {
        wordcraft_engine::cmd::insert::format_date_in(picture, Some("pt-BR")) == value
            || wordcraft_engine::cmd::insert::format_date_in(picture, Some("en-US")) == value
    })
}

/// State of the Word-like Insert > Date & Time dialog, including an optional validation error.
#[derive(Clone, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DateTimeForm {
    /// Selected Word field picture, not a Rust strftime format.
    pub format: String,
    /// Language of the resulting text or DATE field.
    pub language: String,
    /// Whether to insert a refreshable field rather than fixed text.
    pub update: bool,
    /// Last insertion failure; retain the window so the user can change the choice.
    #[serde(skip)]
    pub error: Option<String>,
    /// Brief status confirmation message (e.g. after setting default preferences).
    #[serde(skip)]
    pub status: Option<&'static str>,
}
fn pictures(language: &str) -> &'static [&'static str] {
    match language {
        "pt-BR" => PT_DATE_FORMATS,
        "zh-Hans" => &["yyyy/M/d", "yyyy年M月d日", "yyyy年M月d日dddd", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "zh-Hant" => &["yyyy/M/d", "yyyy年M月d日", "yyyy年M月d日 dddd", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "ja" => &["yyyy/MM/dd", "yyyy年M月d日", "yyyy年M月d日dddd", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "ko" => &["yyyy. M. d.", "yyyy년 MMMM d일", "yyyy년 MMMM d일 dddd", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "vi" => &["d/M/yyyy", "d MMMM, yyyy", "dddd, d MMMM, yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "id" => &["d/M/yyyy", "d MMMM yyyy", "dddd, dd MMMM yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "th" => &["d/M/yyyy", "d MMMM yyyy", "ddddที่ d MMMM yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "es" => &["d/M/yyyy", "d 'de' MMMM 'de' yyyy", "dddd, d 'de' MMMM 'de' yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "fr" => &["dd/MM/yyyy", "d MMMM yyyy", "dddd d MMMM yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        "de" => &["dd.MM.yyyy", "d. MMMM yyyy", "dddd, d. MMMM yyyy", "yyyy-MM-dd", "d MMM yyyy", "HH:mm", "HH:mm:ss"],
        _ => DATE_FORMATS,
    }
}

impl DateTimeForm {
    /// Restore a saved format/language or choose a sensible default for the UI language.
    pub fn new(app: &WordApp) -> Self {
        let language = date_language(if app.ui.date_time_language.is_empty() {
            crate::i18n::current().code()
        } else { &app.ui.date_time_language }).to_owned();
        let list = pictures(&language);
        let format = if list.contains(&app.ui.date_time_format.as_str()) { app.ui.date_time_format.clone() } else { list[0].to_string() };
        Self { format, language, update: app.ui.date_time_update, error: None, status: None }
    }
    /// Pictures available in the chosen language.
    fn formats(&self) -> &'static [&'static str] {
        pictures(&self.language)
    }
    /// Engine command parameters corresponding to the current controls.
    pub fn params(&self) -> Value {
        json!({"format": self.format, "language": self.language, "update": self.update})
    }
}
/// Draw the interactive format list, language picker and update checkbox; close on successful
/// insertion or Cancel, keeping errors visible rather than silently dismissing the dialog.
pub(super) fn date_time_ui(app: &mut WordApp, ui: &mut Ui, f: &mut DateTimeForm) -> bool {
    let tokens = Tokens::get(ui.ctx());
    ui.set_width(crate::mobile::dialog_width(ui, 520.0));
    crate::mobile::dialog_panes(ui, |ui| {
        ui.vertical(|ui| {
            ui.set_width(crate::mobile::dialog_width(ui, 350.0));
            ui.label(tl!("Date formats:"));
            egui::Frame::new().stroke(Stroke::new(1.0, tokens.border)).inner_margin(2.0).show(ui, |ui| {
                egui::ScrollArea::vertical().id_salt("date_time_formats").max_height(245.0).auto_shrink([false, false]).show(ui, |ui| {
                    for picture in f.formats() {
                        let sample = wordcraft_engine::cmd::insert::format_date_in(picture, Some(&f.language));
                        if ui.selectable_label(f.format == *picture, sample).on_hover_text(*picture).clicked() {
                            f.format = (*picture).to_string();
                        }
                    }
                });
            });
        });
        ui.add_space(12.0);
        ui.vertical(|ui| {
            ui.label(tl!("Language"));
            craft_ui::ComboBox::from_id_salt("date_time_lang")
                .selected_text(LANGUAGES.iter().find(|v| v.0 == f.language).map_or("", |v| v.1))
                .show_ui(ui, |ui| {
                    for &(tag, name) in LANGUAGES {
                        if ui.selectable_label(f.language == tag, name).clicked() {
                            f.language = tag.to_owned();
                            f.format = f.formats()[0].to_owned();
                        }
                    }
                });
        });
    });
    ui.add_space(8.0);
    ui.checkbox(&mut f.update, tl!("Update automatically"));
    ui.add_space(6.0);
    if ui.button(tl!("Set as Default")).clicked() {
        app.ui.date_time_format = f.format.clone();
        app.ui.date_time_language = f.language.clone();
        app.ui.date_time_update = f.update;
        f.status = Some(tl!("Default format saved."));
    }
    if let Some(status) = f.status {
        ui.colored_label(tokens.text_dim, status);
    }
    if let Some(error) = &f.error {
        ui.colored_label(ui.visuals().error_fg_color, error);
    }
    let (ok, cancel) = buttons(ui, "OK", "Cancel", true);
    if ok {
        match app.run("insert.dateTime", f.params()) {
            Ok(_) => return true,
            Err(error) => {
                f.error = Some(error.to_string());
                return false;
            }
        }
    }
    cancel
}
