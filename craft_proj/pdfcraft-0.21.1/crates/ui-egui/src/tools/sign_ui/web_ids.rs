//! WebView-private storage. The only private-key material written here is the password-encrypted PKCS#12.
use super::{Certificate, DigitalIdEntry, entry_for};
use base64::{Engine as _, engine::general_purpose::STANDARD};

const PREFIX: &str = "pdfcraft.digital-id.";
fn storage() -> Result<web_sys::Storage, String> {
    web_sys::window().and_then(|w| w.local_storage().ok().flatten()).ok_or_else(|| "Digital ID storage unavailable".into())
}
fn storage_error(_: wasm_bindgen::JsValue) -> String { "Could not access digital ID storage".into() }

pub(super) fn store(cert: &Certificate, p12: &[u8]) -> Result<String, String> {
    let path = format!("{PREFIX}{}", cert.fingerprint().replace(' ', ""));
    let store = storage()?;
    store.set_item(&path, &STANDARD.encode(p12)).map_err(storage_error)?;
    let metadata = serde_json::to_string(&entry_for(&path, cert)).map_err(|e| e.to_string())?;
    if let Err(e) = store.set_item(&format!("{path}.entry"), &metadata) {
        let _ = store.remove_item(&path);
        return Err(storage_error(e));
    }
    Ok(path)
}

pub(super) fn list() -> Result<Vec<DigitalIdEntry>, String> {
    let store = storage()?;
    let mut ids = Vec::new();
    for i in 0..store.length().map_err(storage_error)? {
        if let Some(k) = store.key(i).map_err(storage_error)?
            && k.starts_with(PREFIX) && k.ends_with(".entry")
            && let Some(value) = store.get_item(&k).map_err(storage_error)?
            && let Ok(id) = serde_json::from_str::<DigitalIdEntry>(&value)
            && k.strip_suffix(".entry") == Some(id.path.as_str()) {
            ids.push(id);
        }
    }
    ids.sort_by(|a,b| a.name.cmp(&b.name).then(a.path.cmp(&b.path)));
    Ok(ids)
}
pub(super) fn load(path: &str) -> Result<Vec<u8>, String> {
    if !path.starts_with(PREFIX) { return Err("Digital ID unavailable".into()); }
    let data = storage()?.get_item(path).map_err(storage_error)?.ok_or("Digital ID unavailable")?;
    STANDARD.decode(data).map_err(|_| "Invalid digital ID".into())
}
pub(super) fn forget(path: &str) -> Result<(), String> {
    storage()?.remove_item(&format!("{path}.entry")).map_err(storage_error)
}
