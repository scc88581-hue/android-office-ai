//! Embedded Android command channel. Only the same-origin parent can enqueue requests.
use std::cell::{Cell, RefCell};
use serde_json::{Value, json};
use wasm_bindgen::{JsCast, closure::Closure};
thread_local! {
    static QUEUE: RefCell<Vec<Value>> = const { RefCell::new(Vec::new()) };
    static INSTALLED: Cell<bool> = const { Cell::new(false) };
    static EDITING: Cell<bool> = const { Cell::new(false) };
}
pub fn editing() -> bool { EDITING.with(Cell::get) }
pub fn set_editing(value: bool) { EDITING.with(|v| v.set(value)); }
thread_local! {
    static HOST_DOCUMENT: Cell<Option<u64>> = const { Cell::new(None) };
}
/// Which document the host has open in this frame. A save must name the workbook the user sees, so
/// a request that outlived a document switch is refused rather than saving the new one.
pub(crate) fn bind_document(id: u64) { HOST_DOCUMENT.with(|v| v.set(Some(id))); }
fn check_document(id: u64) -> Result<(), String> {
    if HOST_DOCUMENT.with(Cell::get) == Some(id) { Ok(()) } else { Err("The open document has changed".into()) }
}
pub fn drain(ctx: &egui::Context) -> Vec<Value> {
    INSTALLED.with(|installed| {
        if installed.replace(true) { return; }
        let Some(w) = web_sys::window() else { return };
        let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin()) else { return };
        let ctx = ctx.clone();
        let listener = Closure::<dyn FnMut(web_sys::MessageEvent)>::new(move |e: web_sys::MessageEvent| {
            if e.origin() != origin || !e.source().is_some_and(|s| js_sys::Object::is(&s, &parent)) { return; }
            let Ok(raw) = js_sys::JSON::stringify(&e.data()) else { return };
            let Some(raw) = raw.as_string() else { return };
            let Ok(value) = serde_json::from_str::<Value>(&raw) else { return };
            if value["type"] != "craft:command" { return; }
            QUEUE.with(|q| { if q.borrow().len() < 32 { q.borrow_mut().push(value); } });
            ctx.request_repaint();
        });
        if w.add_event_listener_with_callback("message", listener.as_ref().unchecked_ref()).is_ok() { listener.forget(); }
    });
    QUEUE.with(|q| std::mem::take(&mut *q.borrow_mut()))
}
pub fn reply(request: &Value, result: Result<Value, String>) {
    let value = match result {
        Ok(data) => json!({"type":"craft:reply", "id":request["id"], "ok":true, "data":data}),
        Err(error) => { log::error!("CRAFT_COMMAND_FAILED: {error}"); json!({"type":"craft:reply", "id":request["id"], "ok":false, "error":error}) }
    };
    if let Some(w) = web_sys::window() {
        if let (Ok(Some(parent)), Ok(origin), Ok(message)) = (w.parent(), w.location().origin(), js_sys::JSON::parse(&value.to_string())) {
            let _ = parent.post_message(&message, &origin);
        }
    }
}
pub fn blob(bytes: &[u8]) -> Value {
    use base64::Engine as _;
    json!({"base64":base64::engine::general_purpose::STANDARD.encode(bytes)})
}
