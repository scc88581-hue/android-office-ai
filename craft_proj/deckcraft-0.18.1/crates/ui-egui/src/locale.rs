//! Localize presentation controls using the Android host's BCP 47 language.
//! The catalog contains UI labels only. Slide content and OOXML command IDs
//! pass through the engine without translation.
use std::cell::RefCell;
use std::collections::HashMap;

thread_local! {
    static LABELS: RefCell<HashMap<&'static str, &'static str>> = RefCell::default();
}

pub fn set_host_language(language: &str) {
    let tag = language.trim().to_ascii_lowercase().replace('_', "-");
    let mut parts = tag.split('-');
    let index = match parts.next().unwrap_or("") {
        "zh" => {
            let subtags: Vec<_> = parts.collect();
            if subtags.contains(&"hant")
                || (!subtags.contains(&"hans") && subtags.iter().any(|t| matches!(*t, "tw" | "hk" | "mo")))
            { 2 } else { 1 }
        }
        "ja" => 3,
        "ko" => 4,
        "vi" => 5,
        "id" | "in" => 6,
        "th" => 7,
        "es" => 8,
        "pt" => 9,
        "fr" => 10,
        "de" => 11,
        _ => 0,
    };
    LABELS.with_borrow_mut(|labels| {
        labels.clear();
        if index == 0 { return; }
        for line in include_str!("../locales/mobile.tsv").lines().skip(1)
            .chain(include_str!("../locales/dialogs.tsv").lines().skip(1)) {
            let mut fields = line.split('\t');
            if let (Some(key), Some(value)) = (fields.next(), fields.nth(index - 1)) {
                if !value.is_empty() { labels.insert(key, value); }
            }
        }
    });
}

pub(crate) fn tr(source: &str) -> &str {
    LABELS.with_borrow(|labels| labels.get(source).copied()).unwrap_or(source)
}

pub(crate) fn format_message(source: &str, args: &[(&str, &str)]) -> String {
    // Values such as document names can themselves contain braces. Substitute only in the template.
    let mut text = tr(source);
    let mut result = String::new();
    while let Some((before, tail)) = text.split_once('{') {
        let Some((key, rest)) = tail.split_once('}') else { break };
        result.push_str(before);
        if let Some((_, value)) = args.iter().find(|(name, _)| *name == key) {
            result.push_str(value);
        } else {
            result.push('{'); result.push_str(key); result.push('}');
        }
        text = rest;
    }
    result.push_str(text);
    result
}
