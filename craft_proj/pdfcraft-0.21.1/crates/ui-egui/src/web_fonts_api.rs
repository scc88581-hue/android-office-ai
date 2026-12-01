//! The shared fonts the web host hands in at startup (`assets/craft/shared-fonts.js`), so all the
//! app's engines draw from one copy of a font file in the APK instead of embedding their own.
use wasm_bindgen::prelude::wasm_bindgen;

/// Registers one font file fetched by the host page. `scripts` is comma-separated ISO 15924.
#[wasm_bindgen]
pub fn craft_add_font(family: &str, style: &str, scripts: &str, bytes: Vec<u8>) -> Result<(), wasm_bindgen::JsValue> {
    pdfcraft_fonts::web_fonts::add(family, style, scripts, bytes).map_err(wasm_bindgen::JsValue::from)?;
    crate::font_demand::installed_font();
    Ok(())
}

#[wasm_bindgen(inline_js = "export function requestPdfFonts(chars) { window.craftRequestTextFonts?.(chars); }")]
extern "C" {
    #[wasm_bindgen(js_name = requestPdfFonts)]
    pub(crate) fn request_fonts(chars: &str);
}

/// Submit only distinct missing characters. Input text stays in the editor.
pub(crate) fn request_input_fonts(s: &str) {
    let unique: std::collections::BTreeSet<char> = s.chars().filter(|c| !c.is_ascii() && !c.is_control()).collect();
    if unique.is_empty() { return; }
    let mut missing: Vec<_> = unique.into_iter().collect();
    for face in pdfcraft_fonts::document_latin_fonts(false).into_iter().chain(pdfcraft_fonts::CRAFT_FONTS).chain(pdfcraft_fonts::web_fonts::fonts()) {
        pdfcraft_fonts::drop_covered(face.bytes, &mut missing);
        if missing.is_empty() { return; }
    }
    request_fonts(&missing.into_iter().collect::<String>());
}
