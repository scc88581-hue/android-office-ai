//! Android host bridge for the optional AI tools. PdfCraft extracts text and shows the answer.
//! The app calls the endpoint saved in its own settings. This module never sees that key.

use std::cell::RefCell;

use serde_json::json;

struct Panel {
    open: bool,
    command: String,
    instruction: String,
    text: String,
    answer: String,
    error: String,
    busy: bool,
    request: u64,
}

thread_local! {
    static PANEL: RefCell<Panel> = RefCell::new(Panel {
        open: false,
        command: String::new(),
        instruction: String::new(),
        text: String::new(),
        answer: String::new(),
        error: String::new(),
        busy: false,
        request: 0,
    });
}

const MAX_CHARS: usize = 40_000;

pub(crate) fn open(app: &mut crate::PdfCraftApp, command: &str) {
    if !matches!(command, "ai.summary" | "ai.ask" | "ai.translate") {
        return;
    }
    // On the phone the AI page is the host's chat panel: it keeps history and can edit the
    // document. The engine's own modal is desktop-only.
    #[cfg(target_arch = "wasm32")]
    {
        let _ = app;
        crate::android::post_parent(&json!({"type": "pdfcraft:host", "action": "ai.open"}));
        return;
    }
    let text = match document_text(app) {
        Ok(text) => text,
        Err(error) => {
            app.notify(error);
            return;
        }
    };
    PANEL.with(|panel| {
        let mut panel = panel.borrow_mut();
        panel.open = true;
        panel.command = command.to_string();
        panel.instruction = if command == "ai.translate" { crate::i18n::current().code().to_string() } else { String::new() };
        panel.text = text;
        panel.answer.clear();
        panel.error.clear();
        panel.busy = false;
        panel.request = panel.request.saturating_add(1);
    });
    if command == "ai.summary" {
        send();
    }
}

pub(crate) fn finish(request: &str, ok: bool, text: &str) {
    PANEL.with(|panel| {
        let mut panel = panel.borrow_mut();
        if !panel.open || request != panel.request.to_string() {
            return;
        }
        panel.busy = false;
        if ok {
            panel.answer = text.chars().take(MAX_CHARS * 2).collect();
            panel.error.clear();
        } else {
            panel.error = text.chars().take(500).collect();
        }
    });
}

pub(crate) fn show(ctx: &egui::Context) {
    let open = PANEL.with(|panel| panel.borrow().open);
    if !open {
        return;
    }
    let mut send_now = false;
    let mut close = false;
    crate::widgets::show_modal(ctx, "pdfcraft-ai", |ui| {
        ui.set_width(crate::widgets::dialog_width(ui, 520.0));
        PANEL.with(|panel| {
            let mut panel = panel.borrow_mut();
            let title = match panel.command.as_str() {
                "ai.ask" => tl!("Ask about this document"),
                "ai.translate" => tl!("Translate"),
                _ => tl!("Summarize"),
            };
            ui.label(egui::RichText::new(title).strong());
            ui.add_space(8.0);
            if panel.command != "ai.summary" {
                let hint = if panel.command == "ai.translate" { "Target language" } else { "Question" };
                ui.add(egui::TextEdit::multiline(&mut panel.instruction).desired_rows(3).hint_text(tl!(hint)));
                if panel.instruction.chars().count() > 500 {
                    panel.instruction = panel.instruction.chars().take(500).collect();
                }
                ui.add_space(8.0);
            }
            if !panel.error.is_empty() {
                ui.label(egui::RichText::new(&panel.error).color(egui::Color32::from_rgb(0xB0, 0x2A, 0x2A)));
                ui.add_space(8.0);
            }
            if !panel.answer.is_empty() {
                egui::ScrollArea::vertical().max_height(240.0).show(ui, |ui| {
                    ui.label(panel.answer.as_str());
                });
                ui.add_space(8.0);
            }
            ui.horizontal(|ui| {
                let ready = !panel.busy && (panel.command == "ai.summary" || !panel.instruction.trim().is_empty());
                if ui.add_enabled_ui(ready, |ui| crate::widgets::pill_button(ui, tl!("OK"), true)).inner.clicked() {
                    send_now = true;
                }
                if crate::widgets::pill_button(ui, tl!("Close"), false).clicked() {
                    close = true;
                }
            });
        });
    });
    if close {
        PANEL.with(|panel| {
            let mut panel = panel.borrow_mut();
            panel.open = false;
            panel.text.clear();
            panel.answer.clear();
        });
    } else if send_now {
        send();
    }
}

fn send() {
    let payload = PANEL.with(|panel| {
        let mut panel = panel.borrow_mut();
        if panel.text.is_empty() || (panel.command != "ai.summary" && panel.instruction.trim().is_empty()) {
            return None;
        }
        panel.request = panel.request.saturating_add(1);
        panel.busy = true;
        panel.answer.clear();
        panel.error.clear();
        Some((panel.request, panel.command.clone(), panel.text.clone(), panel.instruction.trim().to_string()))
    });
    let Some((request, command, text, instruction)) = payload else { return };
    let value = json!({
        "type": "pdfcraft:ai",
        "id": request.to_string(),
        "command": command,
        "text": text,
        "instruction": instruction,
    });
    crate::android::post_parent(&value);
}

fn document_text(app: &crate::PdfCraftApp) -> Result<String, String> {
    let (_, id) = app.active_ids().ok_or_else(|| tl!("Open a document first").to_string())?;
    let doc = app.session.get(id).ok_or_else(|| tl!("Open a document first").to_string())?;
    if !doc.allows_copying() {
        return Err(crate::copy_refused().to_string());
    }
    let pages = doc.info.pages.len();
    let text = pdfcraft_engine::guard(|| {
        let mut exporter = pdfcraft_engine::export::Exporter::new(doc);
        let mut out = String::new();
        let mut count = 0usize;
        for page in 0..pages {
            let Ok(page_text) = exporter.text(page) else { continue };
            let piece = page_text.trim();
            if piece.is_empty() {
                continue;
            }
            if !out.is_empty() {
                out.push('\n');
                count += 1;
            }
            for ch in piece.chars() {
                if count >= MAX_CHARS {
                    return out;
                }
                out.push(ch);
                count += 1;
            }
        }
        out
    })?;
    if text.trim().is_empty() {
        return Err(tl!("This document has no extractable text").to_string());
    }
    Ok(text)
}
