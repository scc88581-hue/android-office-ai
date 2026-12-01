//! Keep a touch editor at its original scale while the soft keyboard covers the page.
fn caret_pan(height: f64, visible_top: f64, visible_height: f64, caret: f64, previous: f64) -> f64 {
    let covered = (height - visible_height).max(0.0);
    let margin = 32.0_f64.min(visible_height / 3.0);
    let bottom = visible_top + visible_height - margin;
    previous.max(caret - bottom).min(caret - visible_top - margin).clamp(0.0, covered)
}

#[cfg(target_arch = "wasm32")]
pub(super) fn install() {
    use eframe::wasm_bindgen::{JsCast, closure::Closure};
    use std::{cell::Cell, rc::Rc};
    use web_sys::{HtmlElement, MutationObserver, MutationObserverInit};

    let Some(window) = web_sys::window() else { return };
    // The Android host owns keyboard geometry for all four engines. Running both
    // viewport panning and host panning makes the caret/page oscillate.
    if window.frame_element().ok().flatten().is_some_and(|el| el.has_attribute("data-native-ime")) { return; }
    let Some(document) = window.document() else { return };
    let Some(stage) = document.get_element_by_id("pdfcraft-stage").and_then(|e| e.dyn_into::<HtmlElement>().ok()) else { return };
    let Some(viewport) = window.visual_viewport() else { return };
    let Some(touch) = window.match_media("(any-pointer: coarse)").ok().flatten() else { return };
    let baseline = Rc::new(Cell::new(None::<(i32, f64)>));
    let pan = Rc::new(Cell::new(0.0));
    let release_timer = Cell::new(None);
    let release = Closure::<dyn FnMut()>::new({
        let stage = stage.clone();
        let baseline = baseline.clone();
        let pan = pan.clone();
        move || {
            baseline.set(None);
            pan.set(0.0);
            let _ = stage.style().remove_property("height");
            let _ = stage.style().remove_property("transform");
        }
    });
    let update = Rc::new({
        let viewport = viewport.clone();
        let stage = stage.clone();
        move || {
            let input = document.active_element().filter(|el| el.tag_name() == "INPUT" && el.parent_element().as_ref() == Some(stage.as_ref()));
            let width = stage.client_width();
            if let Some(timer) = release_timer.take() {
                window.clear_timeout_with_handle(timer);
            }
            if let Some(input) = input.filter(|_| touch.matches()).and_then(|e| e.dyn_into::<HtmlElement>().ok()) {
                let height = match baseline.get() {
                    Some((w, h)) if w == width => h,
                    _ => {
                        let _ = stage.style().remove_property("height");
                        let h = stage.get_bounding_client_rect().height();
                        baseline.set(Some((width, h)));
                        let _ = stage.style().set_property("height", &format!("{h}px"));
                        h
                    }
                };
                let next = caret_pan(height, viewport.offset_top(), viewport.height(), f64::from(input.offset_top()), pan.get());
                if next != pan.replace(next) {
                    let _ = stage.style().set_property("transform", &format!("translateY(-{next}px)"));
                }
            } else if baseline.get().is_some() {
                // Android can briefly expand past the original height while closing the keyboard
                // and restoring its browser toolbar. Wait for viewport events to settle.
                release_timer.set(window.set_timeout_with_callback_and_timeout_and_arguments_0(release.as_ref().unchecked_ref(), 400).ok());
            }
        }
    });
    // eframe positions its native input at the caret after each edit. Observe just its style,
    // including replacement inputs after an IME reset. Our own stage writes are idempotent.
    let changes = Closure::<dyn FnMut()>::new({
        let update = update.clone();
        move || update()
    });
    let options = MutationObserverInit::new();
    options.set_attributes(true);
    options.set_attribute_filter(&js_sys::Array::of1(&"style".into()));
    options.set_subtree(true);
    if let Ok(observer) = MutationObserver::new(changes.as_ref().unchecked_ref())
        && observer.observe_with_options(&stage, &options).is_ok()
    {
        changes.forget();
    }
    let listener = Closure::<dyn FnMut()>::new(move || update());
    for (target, name) in [
        (stage.as_ref() as &web_sys::EventTarget, "focusin"),
        (stage.as_ref(), "focusout"),
        (viewport.as_ref(), "resize"),
        (viewport.as_ref(), "scroll"),
    ] {
        let _ = target.add_event_listener_with_callback(name, listener.as_ref().unchecked_ref());
    }
    listener.forget();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keyboard_only_pans_an_obscured_caret() {
        assert_eq!(caret_pan(649.0, 0.0, 399.0, 470.0, 0.0), 103.0);
        assert_eq!(caret_pan(649.0, 0.0, 399.0, 120.0, 0.0), 0.0);
        assert_eq!(caret_pan(649.0, 100.0, 399.0, 470.0, 0.0), 3.0);
        assert_eq!(caret_pan(649.0, 0.0, 649.0, 470.0, 103.0), 0.0);
    }
}
