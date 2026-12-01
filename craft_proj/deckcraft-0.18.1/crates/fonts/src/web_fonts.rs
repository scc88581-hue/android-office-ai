//! Fonts the web host loads at runtime, so the app can keep one copy of a font file that several
//! engines draw from instead of embedding a copy in every wasm bundle.
//!
//! `assets/craft/shared-fonts.js` fetches the files the shared manifest lists for this engine and
//! hands their bytes to the `craft_add_font` export. Native builds keep embedding craft-fonts as
//! `CRAFT_FONTS`; callers read both lists through the same helpers.

use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};

use crate::CraftFont;

static FACES: Mutex<Vec<&'static CraftFont>> = Mutex::new(Vec::new());
static GENERATION: AtomicU64 = AtomicU64::new(0);

fn faces_lock() -> std::sync::MutexGuard<'static, Vec<&'static CraftFont>> {
    FACES.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// The faces loaded so far, in load order.
pub fn fonts() -> Vec<&'static CraftFont> {
    faces_lock().clone()
}

/// Increments each time a face is added, so the interface can rebuild its font stack once.
pub fn generation() -> u64 {
    GENERATION.load(Ordering::Relaxed)
}

/// Registers one font file the host fetched. `scripts` is comma-separated ISO 15924. Adding the
/// same family and style twice keeps the first file.
pub fn add(family: &str, style: &str, scripts: &str, bytes: Vec<u8>) -> Result<(), String> {
    let family = family.trim();
    let style = style.trim();
    if family.is_empty() || style.is_empty() {
        return Err("a shared font needs a family and a style".into());
    }
    if bytes.is_empty() {
        return Err(format!("the shared {family} font file is empty"));
    }
    let mut faces = faces_lock();
    if faces.iter().any(|f| f.family == family && f.style == style) {
        return Ok(());
    }
    let family: &'static str = Box::leak(family.to_owned().into_boxed_str());
    let style: &'static str = Box::leak(style.to_owned().into_boxed_str());
    let scripts: Vec<&'static str> =
        scripts.split(',').map(str::trim).filter(|s| !s.is_empty()).map(|s| Box::leak(s.to_owned().into_boxed_str()) as &'static str).collect();
    let scripts: &'static [&'static str] = Box::leak(scripts.into_boxed_slice());
    let bytes: &'static [u8] = Box::leak(bytes.into_boxed_slice());
    faces.push(Box::leak(Box::new(CraftFont { family, style, scripts, bytes })));
    GENERATION.fetch_add(1, Ordering::Relaxed);
    Ok(())
}

// Record distinct scalars the document renderer could not draw. Flushed to the
// same-origin host after painting, away from font database locks.
#[cfg(target_arch = "wasm32")]
thread_local! {
    static MISSING: std::cell::RefCell<std::collections::BTreeSet<char>> = const { std::cell::RefCell::new(std::collections::BTreeSet::new()) };
}

#[cfg(target_arch = "wasm32")]
pub fn record_missing(c: char) {
    if !c.is_ascii() && !c.is_control() && !c.is_whitespace() {
        MISSING.with_borrow_mut(|chars| { chars.insert(c); });
    }
}

#[cfg(target_arch = "wasm32")]
pub fn take_missing() -> String {
    MISSING.with_borrow_mut(|chars| std::mem::take(chars).into_iter().collect())
}
