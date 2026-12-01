//! Android host integration for glyphs actually needed in a painted frame.

use std::cell::{OnceCell, RefCell};
use std::collections::HashMap;
use std::sync::{Arc, Weak};

use egui::epaint::{Galley, Shape};
use wasm_bindgen::JsCast;

thread_local! {
    static CONTEXT: OnceCell<egui::Context> = const { OnceCell::new() };
    static CHECKED: RefCell<HashMap<usize, Weak<Galley>>> = RefCell::new(HashMap::new());
}

pub(crate) fn installed_font() {
    CONTEXT.with(|slot| {
        if let Some(ctx) = slot.get() { ctx.request_repaint(); }
    });
}

pub(crate) fn attach(ctx: &egui::Context) {
    CONTEXT.with(|slot| {
        if slot.get().is_some() { return; }
        let _ = slot.set(ctx.clone());
        ctx.on_end_pass("android-missing-glyphs", Arc::new(|ui| inspect_frame(ui.ctx())));
    });
}

// Only new layouts need a coverage probe. Weak references never retain cell text,
// and comparing the pointer after upgrading also handles allocator address reuse.
fn collect(shape: &Shape, jobs: &mut Vec<Arc<Galley>>, checked: &mut HashMap<usize, Weak<Galley>>) {
    match shape {
        Shape::Text(t) => {
            let key = Arc::as_ptr(&t.galley) as usize;
            if checked.get(&key).and_then(Weak::upgrade).is_some_and(|g| Arc::ptr_eq(&g, &t.galley)) { return; }
            checked.insert(key, Arc::downgrade(&t.galley));
            if !t.galley.job.text.is_ascii() { jobs.push(t.galley.clone()); }
        }
        Shape::Vec(children) => for child in children { collect(child, jobs, checked); },
        _ => {}
    }
}

fn inspect_frame(ctx: &egui::Context) {
    let Some(window) = web_sys::window() else { return };
    let Some(handler) = js_sys::Reflect::get(&window, &"craftRequestTextFonts".into()).ok()
        .and_then(|f| f.dyn_into::<js_sys::Function>().ok()) else { return };
    let layers: Vec<_> = ctx.memory(|m| m.layer_ids().collect());
    let mut jobs = Vec::new();
    CHECKED.with_borrow_mut(|checked| {
        if checked.len() >= 2048 {
            checked.retain(|_, weak| weak.strong_count() > 0);
            if checked.len() >= 2048 { checked.clear(); }
        }
        ctx.graphics(|g| {
            for layer in layers {
                if let Some(list) = g.get(layer) {
                    for item in list.all_entries() { collect(&item.shape, &mut jobs, checked); }
                }
            }
        });
    });
    let mut missing = String::new();
    if !jobs.is_empty() {
        let mut codes = std::collections::BTreeSet::new();
        ctx.fonts_mut(|fonts| {
            for galley in &jobs {
                for section in &galley.job.sections {
                    if let Some(text) = galley.job.text.get(section.byte_range.start.0..section.byte_range.end.0) {
                        codes.extend(text.chars().filter(|&ch| !ch.is_ascii() && !ch.is_whitespace() && !fonts.has_glyph(&section.format.font_id, ch)));
                    }
                }
            }
        });
        missing.extend(codes);
    }
    if !missing.is_empty() { let _ = handler.call1(&window, &missing.into()); }
}
