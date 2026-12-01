//! The shared fonts the web host hands in at startup (`assets/craft/shared-fonts.js`), so all the
//! app's engines draw from one copy of a font file in the APK instead of embedding their own.

use wasm_bindgen::prelude::wasm_bindgen;

/// Registers one font file fetched by the host page. `scripts` is comma-separated ISO 15924.
#[wasm_bindgen]
pub fn craft_add_font(family: &str, style: &str, scripts: &str, bytes: Vec<u8>) -> Result<(), wasm_bindgen::JsValue> {
    deckcraft_fonts::web_fonts::add(family, style, scripts, bytes).map_err(wasm_bindgen::JsValue::from)?;
    crate::font_demand::installed_font();
    Ok(())
}
