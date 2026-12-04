//! Responsive breakpoints use the full reader window. Its iframe may be shorter while the
//! keyboard covers a dialog, but switching widget trees at that point loses the focused field.
pub(crate) fn layout_height(ctx: &egui::Context) -> f32 {
    #[cfg(target_arch = "wasm32")]
    {
        thread_local! {
            static HOST: Option<web_sys::Window> = web_sys::window().and_then(|window| {
                let frame = window.frame_element().ok()??;
                if !frame.has_attribute("data-native-ime") { return None; }
                window.parent().ok().flatten()
            });
        }
        if let Some(height) = HOST.with(|host| {
            let parent = host.as_ref()?;
            // Some Android layouts also shorten the parent WebView while the IME is showing.
            js_sys::Reflect::get(parent.as_ref(), &"craftLayoutHeight".into())
                .ok().and_then(|height| height.as_f64()).filter(|height| height.is_finite() && *height > 0.0)
                .or_else(|| parent.inner_height().ok()?.as_f64())
        }) {
            return height as f32 / ctx.zoom_factor();
        }
    }
    ctx.content_rect().height()
}
