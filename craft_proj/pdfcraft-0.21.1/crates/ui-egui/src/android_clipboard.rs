//! The Android reader handles requests only from the packaged PDF engine frame.
use base64::{Engine as _, engine::general_purpose::STANDARD};

pub fn hosted() -> bool {
    web_sys::window().is_some_and(|w| w.location().hostname().as_deref() == Ok("appassets.androidplatform.net") && w.location().search().unwrap_or_default().contains("host=parent"))
}

pub fn request(action: &str, payload: &str) -> Option<String> {
    if !hosted() { return None; }
    web_sys::window()?.prompt_with_message_and_default(&format!("pdfcraft.clipboard.{action}"), payload).ok().flatten()
}

pub fn write(bytes: &[u8]) -> Result<(), String> {
    if bytes.len() > 16 * 1024 * 1024 { return Err("clipboard image exceeds 16 MiB".into()); }
    let reply = request("writeImage", &STANDARD.encode(bytes)).unwrap_or_default();
    if reply == "ok" { Ok(()) } else { Err("could not write the image to the system clipboard".into()) }
}

pub fn image() -> Option<Vec<u8>> {
    let bytes = STANDARD.decode(request("readImage", "")?).ok()?;
    (!bytes.is_empty()).then_some(bytes)
}
