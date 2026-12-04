//! Same-page mixed selection in Edit a PDF. Source references belong to one document
//! generation; a drag previews geometry and commits one engine edit on release.

use std::collections::HashMap;

use egui::{Color32, Pos2, Rect, Stroke};
use pdfcraft_engine::{Document, Edit, EditableObject, MAX_MOVE_OBJECTS, ObjectKind, ObjectTarget};
use pdfcraft_render::DocInfo;

use crate::canvas::{DocView, PageToolContext, PageXform};
use crate::page_cursor::Layer;
use crate::page_keys::PageKeys;
use crate::page_router::{Hit, ObjectsPart, Owner, PagePress};

const BLUE: Color32 = Color32::from_rgb(0x14, 0x73, 0xE6);

#[derive(Default)]
pub(crate) struct ObjectSelection {
    generation: Option<u64>,
    cache: HashMap<usize, Result<Vec<EditableObject>, String>>,
    page: Option<usize>,
    selected: Vec<EditableObject>,
    gesture: Option<Gesture>,
    /// The run `cycle_beneath` walks, until a press elsewhere picks something else.
    cycle: Option<Cycle>,
    /// Expected geometry after our own edit, for remapping indexes that grouping can change.
    pending: Option<Vec<EditableObject>>,
    pub notice: Option<String>,
    pub hold_editor: bool,
    input_blocked: bool,
    /// A paragraph (page, block) to select once the document is at hand: Esc in the inline
    /// editor asks for it, and the next `prepare` selects it.
    select_paragraph: Option<(usize, usize)>,
}

#[derive(Clone, Copy)]
struct Gesture {
    start: Pos2,
    now: Pos2,
    marquee: bool,
    additive: bool,
}

/// A run of `cycle_beneath`: the area it started from, the objects stacked in it from the top
/// down, and the one it left off at.
struct Cycle {
    page: usize,
    region: [f64; 4],
    stack: Vec<ObjectTarget>,
    at: usize,
}

/// Whether two page-space rects touch ([x0, y0, x1, y1] each).
fn overlaps(a: [f64; 4], b: [f64; 4]) -> bool {
    a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3]
}

impl ObjectSelection {
    /// Clear any object-selection gesture.
    pub(crate) fn cancel_pointer_gesture(&mut self) {
        self.gesture = None;
    }

    pub fn count(&self) -> usize {
        self.selected.len()
    }

    /// The page and references of the objects selected together, if any: what Copy and Cut take.
    pub(crate) fn selection(&self) -> Option<(usize, Vec<ObjectTarget>)> {
        self.page.filter(|_| !self.selected.is_empty()).map(|page| (page, self.selected.iter().map(|o| o.target).collect()))
    }

    /// Step down through the objects stacked under the picked area: where a label sits on a
    /// picture, or a note on text, the first press takes the top object and each call takes the
    /// next one down, through every object the area touches, then back to the top. That is how an
    /// object underneath is edited without moving what covers it.
    ///
    /// The run keeps the area it started with, so a small object reached deep in the stack does
    /// not shrink the list to itself: the next presses still walk the whole area.
    pub(crate) fn cycle_beneath(&mut self, doc: &Document, page: usize) {
        let Ok(objects) = self.inventory(doc, page) else { return };
        if self.selected.is_empty() {
            return;
        }
        // The run goes on while the selection is the object it left off at.
        let resumed = self
            .cycle
            .as_ref()
            .filter(|c| c.page == page && self.selected.len() == 1 && self.selected.first().is_some_and(|o| c.stack.get(c.at) == Some(&o.target)))
            .map(|c| (c.region, c.stack.clone(), c.at));
        let (region, stack, at) = match resumed {
            Some(run) => run,
            None => {
                let region = self.selected.iter().fold([f64::MAX, f64::MAX, f64::MIN, f64::MIN], |r, o| {
                    [r[0].min(o.rect[0]), r[1].min(o.rect[1]), r[2].max(o.rect[2]), r[3].max(o.rect[3])]
                });
                let mut stack: Vec<ObjectTarget> = objects.iter().filter(|o| overlaps(o.rect, region)).map(|o| o.target).collect();
                if stack.len() < 2 {
                    return;
                }
                stack.sort_by_key(|t| (stack_rank(t.kind), std::cmp::Reverse(t.index)));
                let at = stack.iter().position(|t| self.selected.iter().any(|s| s.target == *t)).unwrap_or(0);
                (region, stack, at)
            }
        };
        let next = (at + 1) % stack.len();
        let Some(object) = objects.iter().find(|o| o.target == stack[next]).cloned() else { return };
        self.page = Some(page);
        self.selected = vec![object];
        self.cycle = Some(Cycle { page, region, stack, at: next });
    }

    /// Keep these objects selected after an edit of ours moved them: a move keeps every target,
    /// only the places change, so the next `prepare` finds them by their place rather than
    /// dropping the selection when the engine rounds a coordinate.
    pub(crate) fn reselect(&mut self, doc: &Document, page: usize, targets: &[ObjectTarget]) {
        let Ok(inventory) = doc.editable_objects(page) else { return };
        let mut out = Vec::with_capacity(targets.len());
        for target in targets {
            let Some(object) = inventory.iter().find(|o| o.target == *target) else { return };
            out.push(object.clone());
        }
        if out.is_empty() {
            return;
        }
        self.page = Some(page);
        self.selected = out;
        self.pending = Some(self.selected.clone());
    }

    /// Select what a paste added to `page`, as Acrobat selects pasted objects: the objects of
    /// `after` (the page's inventory with the paste) that `before` (without it) didn't have. They
    /// are taken at the next `prepare`, which sees the new document generation.
    pub(crate) fn select_pasted(&mut self, page: usize, before: &[EditableObject], after: Vec<EditableObject>) {
        let same = |a: &EditableObject, b: &EditableObject| {
            a.target.kind == b.target.kind
                && a.content_type == b.content_type
                && a.text == b.text
                && a.rect.iter().zip(b.rect).all(|(x, y)| (x - y).abs() < 0.01)
        };
        let mut old: Vec<&EditableObject> = before.iter().collect();
        let added: Vec<_> = after
            .into_iter()
            .filter(|o| match old.iter().position(|b| same(b, o)) {
                Some(i) => {
                    old.swap_remove(i);
                    false
                }
                None => true,
            })
            .collect();
        self.clear();
        if !added.is_empty() && added.len() <= MAX_MOVE_OBJECTS {
            self.page = Some(page);
            self.pending = Some(added);
        }
    }

    /// Edit text's input is blocked: a dialog, the palette, another window or another tab has it.
    pub(crate) fn input_blocked(&self) -> bool {
        self.input_blocked
    }

    /// The objects selected together are on `page`, or a gesture of theirs runs there: the hover
    /// outlines of what lies under them wait.
    pub(crate) fn holds(&self, page: usize) -> bool {
        self.page == Some(page) && (!self.selected.is_empty() || self.gesture.is_some())
    }

    /// A preview belongs to the active, focused document. Returning from another tab or a
    /// modal must not turn a release that happened elsewhere into a document edit.
    pub fn set_input_blocked(&mut self, blocked: bool) {
        self.input_blocked = blocked;
        if blocked {
            self.gesture = None;
        }
    }

    fn clear(&mut self) {
        self.page = None;
        self.selected.clear();
        self.gesture = None;
        self.cycle = None;
        self.pending = None;
        self.select_paragraph = None;
    }

    /// Select paragraph `block` of `page` as an object at the next `prepare`, as Acrobat does
    /// when Esc leaves a text box: the box is then selected, so Delete removes it, the arrow keys
    /// move it and its frame drags it, without aiming for the frame.
    pub(crate) fn select_paragraph_next(&mut self, page: usize, block: usize) {
        self.select_paragraph = Some((page, block));
    }

    pub(crate) fn select_restyled(&mut self, generation: u64, page: usize, block: usize) {
        self.clear();
        self.cache.clear();
        self.generation = Some(generation);
        self.select_paragraph_next(page, block);
    }

    pub fn prepare(&mut self, doc: &Document, enabled: bool, ctx: &egui::Context, keys: PageKeys) {
        self.hold_editor = false;
        if !enabled {
            self.clear();
            return;
        }
        let generation = doc.edit_generation();
        if self.generation != Some(generation) {
            self.cache.clear();
            self.gesture = None;
            let expected = self.pending.take();
            let remapped = self.page.zip(expected).and_then(|(page, expected)| {
                let inventory = doc.editable_objects(page).ok()?;
                let mut out = Vec::new();
                for old in expected {
                    let mut matches = inventory.iter().filter(|o| {
                        o.target.kind == old.target.kind
                            && o.content_type == old.content_type
                            && o.text == old.text
                            && o.rect.iter().zip(old.rect).all(|(a, b)| (a - b).abs() < 0.01)
                    });
                    let object = matches.next()?;
                    if matches.next().is_some() || out.iter().any(|o: &EditableObject| o.target == object.target) {
                        return None;
                    }
                    out.push(object.clone());
                }
                Some(out)
            });
            if let Some(objects) = remapped {
                self.selected = objects;
            } else {
                self.clear();
            }
            self.generation = Some(generation);
        } else {
            // A refused edit keeps the generation and the original selection.
            self.pending = None;
        }
        if self.page.is_some() && keys.take(ctx, egui::Key::Escape) {
            self.clear();
        }
        // After the Escape check: the Esc that closed the editor must not clear what it selected.
        if let Some((page, block)) = self.select_paragraph.take()
            && let Ok(objects) = self.inventory(doc, page)
            && let Some(object) = objects.into_iter().find(|o| o.target == ObjectTarget { kind: ObjectKind::Text, index: block })
        {
            self.clear();
            self.page = Some(page);
            self.selected.push(object);
        }
    }

    /// The move of the whole selection by `offset` (user space). The selection follows it.
    ///
    /// One picture moves as dragging its frame does: the placement, image and all. Moving it as
    /// content would slide the image inside its box and leave the box where it was.
    fn move_by(&mut self, doc: &Document, page: usize, offset: [f64; 2]) -> Option<Edit> {
        let mut expected = self.selected.clone();
        for object in &mut expected {
            object.rect = [object.rect[0] + offset[0], object.rect[1] + offset[1], object.rect[2] + offset[0], object.rect[3] + offset[1]];
        }
        self.pending = Some(expected);
        if let [only] = self.selected.as_slice()
            && only.target.kind == ObjectKind::Image
            && let Some(image) = doc.page_images(page).get(only.target.index)
        {
            // The new box is the image's own, shifted: an editable object's rect may be the box
            // with its clip or rotation applied, and moving from that one rescaled the picture
            // on every press.
            let r = image.rect;
            let rect = [r[0] + offset[0], r[1] + offset[1], r[2] + offset[0], r[3] + offset[1]];
            return Some(Edit::EditPageImage { page, index: only.target.index, change: pdfcraft_engine::ImageEdit::Move(rect) });
        }
        Some(Edit::MoveObjects { page, objects: self.selected.iter().map(|o| o.target).collect(), offset })
    }

    /// The objects of `page` that can be selected together, as `doc.editable_objects` lists them, or
    /// why they can't be.
    pub(crate) fn inventory(&mut self, doc: &Document, page: usize) -> Result<Vec<EditableObject>, String> {
        if self.cache.len() >= 8 && !self.cache.contains_key(&page) {
            self.cache.clear();
        }
        self.cache.entry(page).or_insert_with(|| doc.editable_objects(page)).clone()
    }
}

fn screen(xf: &PageXform, info: &DocInfo, page: usize, object: &EditableObject) -> Rect {
    xf.user_rect(info, page, object.rect.map(|v| v as f32))
}

/// A menu is open (the page's, or another popup): the objects selected together leave the pointer
/// alone, and a press with Shift or ⌘ is not theirs.
pub(crate) fn menu_open(ui: &egui::Ui, resp: &egui::Response) -> bool {
    resp.context_menu_opened() || egui::Popup::is_any_open(ui.ctx())
}

/// Whether `modifiers` make a press add to the objects selected together, or take from them.
pub(crate) fn adds(modifiers: egui::Modifiers) -> bool {
    modifiers.shift || modifiers.ctrl || modifiers.command
}

fn single(view: &DocView, page: usize) -> Option<ObjectTarget> {
    if let Some((_, index)) = view.content.selected.filter(|(p, _)| *p == page) {
        Some(ObjectTarget { kind: ObjectKind::Added, index })
    } else if let Some(s) = view.image_selection.as_ref().filter(|s| s.page == page) {
        Some(ObjectTarget { kind: ObjectKind::Image, index: s.index })
    } else {
        view.line_editor.as_ref().filter(|e| e.page == page).map(|e| ObjectTarget { kind: ObjectKind::Text, index: e.block })
    }
}

fn leave_single(view: &mut DocView) {
    view.content.selected = None;
    view.image_selection = None;
    view.line_editor = None;
    view.block_drag = None;
}

/// ⌘A in Edit a PDF: every object on the current page selected together, as Acrobat selects
/// them (paragraphs, pictures and added content), instead of the page's text. A page whose
/// objects can't be selected together, or has too many, says so and keeps what was selected.
pub(crate) fn select_all(view: &mut DocView, doc: &Document) {
    let page = view.current;
    match view.objects.inventory(doc, page) {
        Ok(objects) if objects.len() > MAX_MOVE_OBJECTS => view.objects.notice = Some(tl!("Select at most 1000 objects at a time.").into()),
        Ok(objects) => {
            view.objects.clear();
            if !objects.is_empty() {
                leave_single(view);
                view.objects.page = Some(page);
                view.objects.selected = objects;
            }
        }
        Err(_) => view.objects.notice = Some(tl!("This page contains objects that cannot be selected together.").into()),
    }
}

/// What of the objects lies under `p` on `page`: the objects selected together (a drag moves
/// them), or the frame around the paragraph open for typing (`open`: its box on screen), which
/// takes hold of the box as in Acrobat: a click selects it, a drag moves it, its text keeps the
/// caret.
pub(crate) fn hit(view: &DocView, xf: &PageXform, info: &DocInfo, page: usize, open: Option<Rect>, p: Pos2, touch: bool) -> Option<Hit> {
    // Past the page's edge is no object's: the next page lies there.
    if !xf.rect.contains(p) {
        return None;
    }
    let s = &view.objects;
    if touch && s.selected.len() == 1 && s.page == Some(page) && s.selected.iter().filter(|o| o.target.kind == ObjectKind::Text)
        .any(|o| move_grips(screen(xf, info, page, o)).iter().any(|g| g.distance(p) <= crate::phone_pointer::HANDLE_HIT)) {
        return Some(Hit::new(Owner::Objects { part: ObjectsPart::Selection }, Layer::Handle, egui::CursorIcon::Move));
    }
    if s.page == Some(page) && s.selected.iter().any(|o| screen(xf, info, page, o).contains(p))
    {
        return Some(Hit::new(Owner::Objects { part: ObjectsPart::Selection }, Layer::Placed, egui::CursorIcon::Move));
    }
    open.filter(|r| on_frame(r.shrink(2.0), p)).map(|_| Hit::new(Owner::Objects { part: ObjectsPart::Frame }, Layer::Handle, egui::CursorIcon::Move))
}

/// Where a kind sits in the stack at one spot: a lower rank is on top there, as [`object_at`]
/// takes them, and within one kind a later object is.
fn stack_rank(kind: ObjectKind) -> u8 {
    match kind {
        ObjectKind::Added => 0,
        ObjectKind::Text => 1,
        ObjectKind::Image => 2,
    }
}

/// The object under `p` among the page's `objects`: added content over text over pictures, so a
/// page-sized background picture does not hide editable labels or added notes, and within each
/// kind the last, as the single-item tools take it.
fn object_at(xf: &PageXform, info: &DocInfo, page: usize, objects: &[EditableObject], p: Pos2) -> Option<ObjectTarget> {
    [ObjectKind::Added, ObjectKind::Text, ObjectKind::Image]
        .into_iter()
        .find_map(|kind| objects.iter().rev().find(|o| o.target.kind == kind && screen(xf, info, page, o).expand(2.0).contains(p)))
        .map(|o| o.target)
}

/// What a press with Shift or ⌘ at `p` takes on `page` in Edit text, whatever lies there: the
/// object under it among the page's `objects` ([`ObjectSelection::inventory`]), which it adds to
/// the objects selected together or takes out of them, or none, where it starts an area selection
/// that adds to them. Held while text being typed is open, and refused on a page whose objects
/// can't be selected together. `None` off the page and outside the pages' visible area (`clip`).
pub(crate) fn modified_hit(
    view: &DocView,
    xf: &PageXform,
    info: &DocInfo,
    page: usize,
    objects: &Result<Vec<EditableObject>, String>,
    clip: Rect,
    p: Pos2,
) -> Option<Hit> {
    if !xf.rect.contains(p) || !clip.contains(p) {
        return None;
    }
    let part = if view.content.draft.is_some() || view.line_editor.as_ref().is_some_and(|e| e.has_changes()) {
        ObjectsPart::Held
    } else {
        match objects {
            Ok(objects) => ObjectsPart::Toggle(object_at(xf, info, page, objects, p)),
            Err(_) => ObjectsPart::Refused,
        }
    };
    Some(Hit::new(Owner::Objects { part }, Layer::Editor, egui::CursorIcon::Default))
}

/// The objects selected together, on one page, told what the press is to it (`press`). Returns
/// true while they own the interaction: while input is blocked, while a press with Shift or ⌘ is
/// held ([`modified_hit`]), and while objects on this page are selected or a gesture of theirs
/// runs. Ordinary presses on a paragraph, a picture or added content still reach their own tools.
/// A text draft is finished or discarded through its editor.
pub(crate) fn page_input(cx: PageToolContext<'_>, press: PagePress, view: &mut DocView) -> bool {
    let PageToolContext { ui, resp, ptr, page, .. } = cx;
    if view.objects.input_blocked {
        return true;
    }
    if menu_open(ui, resp) {
        return false;
    }
    match press {
        // Text being typed keeps the keyboard, and its editor stays open, until the button is up.
        PagePress::Mine(Owner::Objects { part: ObjectsPart::Held }) => {
            view.objects.hold_editor = true;
            if ptr.pressed().is_some() {
                view.objects.notice = Some(tl!("Finish or discard the text being edited before selecting several objects.").into());
            }
            return true;
        }
        PagePress::Mine(Owner::Objects { part: ObjectsPart::Refused }) => {
            if ptr.pressed().is_some() {
                view.objects.notice = Some(tl!("This page contains objects that cannot be selected together.").into());
            }
            return true;
        }
        _ => {}
    }
    if view.content.draft.is_some() || view.line_editor.as_ref().is_some_and(|e| e.has_changes()) {
        return false;
    }
    // Delete or Backspace removes the selected objects on this page as one edit,
    // like Edit::DeletePages removes pages. The key is consumed even when the pointer
    // is off the page, because canvas keys belong to the selection while it exists.
    if view.objects.page == Some(page)
        && !view.objects.selected.is_empty()
        && view.objects.gesture.is_none()
        && view.pending_edit.is_none()
        && !ui.ctx().egui_wants_keyboard_input()
    {
        let deleted = cx.keys.take(ui.ctx(), egui::Key::Delete) || cx.keys.take(ui.ctx(), egui::Key::Backspace);
        if deleted {
            view.pending_edit = Edit::delete_objects(page, view.objects.selected.iter().map(|o| o.target).collect());
            return true;
        }
    }
    let mut selection = std::mem::take(&mut view.objects);
    let result = input(&mut selection, cx, press, view);
    view.objects = selection;
    result
}

fn input(s: &mut ObjectSelection, cx: PageToolContext<'_>, press: PagePress, view: &mut DocView) -> bool {
    let PageToolContext { ui, resp, xf, ptr, page, doc, .. } = cx;
    let pointer = ptr.pos;
    let (pressed, down) = (ptr.pressed().is_some(), ptr.primary_down);
    // A press on the page picks afresh: the stack walked by the layers button starts over.
    if pressed {
        s.cycle = None;
    }
    let info = &doc.info;
    if s.page == Some(page)
        && let Some(mut gesture) = s.gesture
    {
        if let Some(p) = pointer {
            gesture.now = p;
        }
        if !down {
            if !gesture.marquee && gesture.start.distance(gesture.now) <= 3.0 && resp.double_clicked() {
                s.clear();
                return false;
            }
            s.gesture = None;
            if gesture.marquee {
                let area = Rect::from_two_pos(gesture.start, gesture.now).intersect(xf.rect);
                if !gesture.additive {
                    s.selected.clear();
                }
                if area.width() > 3.0
                    && area.height() > 3.0
                    && let Ok(objects) = s.inventory(doc, page)
                {
                    let candidates: Vec<_> = objects.into_iter().filter(|o| area.intersects(screen(xf, info, page, o))).collect();
                    let mut selected = s.selected.clone();
                    for object in candidates {
                        if !selected.iter().any(|o| o.target == object.target) {
                            selected.push(object);
                        }
                    }
                    if selected.len() <= MAX_MOVE_OBJECTS {
                        s.selected = selected;
                    } else {
                        s.notice = Some(tl!("Select at most 1000 objects at a time.").into());
                    }
                }
                if s.selected.is_empty() {
                    s.clear();
                }
            } else if gesture.start.distance(gesture.now) > 3.0 && view.pending_edit.is_none() {
                let (a, b) = (xf.screen_to_view(gesture.start), xf.screen_to_view(gesture.now));
                match doc.object_move_offset(page, [f64::from(b.0 - a.0), f64::from(b.1 - a.1)]) {
                    Ok(offset) => view.pending_edit = s.move_by(doc, page, offset),
                    Err(_) => s.notice = Some(tl!("These objects could not be moved. Select them again and try a smaller move.").into()),
                }
            }
        } else {
            s.gesture = Some(gesture);
        }
        view.cursor.claim(Layer::Drag, if gesture.marquee { egui::CursorIcon::Crosshair } else { egui::CursorIcon::Move });
        return true;
    }
    let Some(p) = pointer.filter(|p| xf.rect.contains(*p) && ui.clip_rect().contains(*p) && resp.rect.contains(*p)) else {
        return s.page == Some(page) && !s.selected.is_empty();
    };
    // Nor a press another page holds, on the row of pixels pages share with the gaps hidden: it may
    // have just selected something there.
    if !pressed || press == PagePress::Elsewhere {
        return s.page == Some(page) && !s.selected.is_empty();
    }
    let Ok(objects) = s.inventory(doc, page) else { return false };
    // What the press was on ([`hit`], [`modified_hit`]).
    match press {
        // With Shift or ⌘: the object it was on joins the selection or leaves it, and on none an
        // area selection adds to it.
        PagePress::Mine(Owner::Objects { part: ObjectsPart::Toggle(target) }) => {
            if s.page != Some(page) {
                s.clear();
                s.page = Some(page);
                if let Some(single) = single(view, page)
                    && let Some(object) = objects.iter().find(|o| o.target == single)
                {
                    s.selected.push(object.clone());
                }
            }
            match target.and_then(|t| objects.iter().find(|o| o.target == t)) {
                Some(object) => {
                    if let Some(index) = s.selected.iter().position(|o| o.target == object.target) {
                        s.selected.remove(index);
                    } else if s.selected.len() < MAX_MOVE_OBJECTS {
                        s.selected.push(object.clone());
                    } else {
                        s.notice = Some(tl!("Select at most 1000 objects at a time.").into());
                    }
                }
                None => s.gesture = Some(Gesture { start: p, now: p, marquee: true, additive: true }),
            }
            leave_single(view);
            view.current = page;
            return true;
        }
        // The selection moves.
        PagePress::Mine(Owner::Objects { part: ObjectsPart::Selection }) => {
            s.gesture = Some(Gesture { start: p, now: p, marquee: false, additive: false });
            return true;
        }
        // The frame of the paragraph open for typing selects its box (for the arrow keys) and
        // moves it.
        PagePress::Mine(Owner::Objects { part: ObjectsPart::Frame }) => {
            if let Some(block) = view.line_editor.as_ref().filter(|e| e.page == page && !e.has_changes()).map(|e| e.block)
                && let Some(object) = objects.iter().find(|o| o.target == ObjectTarget { kind: ObjectKind::Text, index: block })
            {
                s.clear();
                s.page = Some(page);
                s.selected.push(object.clone());
                s.gesture = Some(Gesture { start: p, now: p, marquee: false, additive: false });
                leave_single(view);
                view.current = page;
                return true;
            }
        }
        _ => {}
    }
    s.clear();
    // A press on something (a paragraph, its edge reaching past its box #2276, a picture, added
    // content) is its own; only one nobody holds starts an area selection.
    if press != PagePress::Free {
        return false;
    }
    leave_single(view);
    if view.mobile_modes && ui.input(crate::phone_pointer::touch_frame) {
        return false;
    }
    s.page = Some(page);
    s.gesture = Some(Gesture { start: p, now: p, marquee: true, additive: false });
    view.current = page;
    true
}

/// Whether `p` is on the frame drawn around a paragraph open for typing (`r`, screen): just
/// outside the text, where a press would otherwise close the paragraph.
fn on_frame(r: Rect, p: Pos2) -> bool {
    r.expand(2.0 + crate::edit_text_ui::FRAME_REACH).contains(p) && !r.expand(2.0).contains(p)
}

/// Touch actions use the same object edits as the keyboard. Convert one screen
/// point at the current zoom and rotation to page space before moving the group.
///
/// The multi-selection mode itself is the mode menu's: while it is on, every touch press adds to
/// the selection and a drag over empty space draws the rectangle, so there is no toggle here.
pub(crate) fn phone_controls(ui: &mut egui::Ui, view: &mut DocView, doc: &Document) {
    let Some((page, targets)) = phone_targets(view) else { return };
    let can = phone_can_move(view, doc);
    let size = 44.0;
    let t = crate::theme::Tokens::get(ui.ctx());
    let tile = |ui: &mut egui::Ui, icon, label| {
        let bg = ui.painter().add(egui::Shape::Noop);
        let response = crate::icons::button(ui, icon, size, false, label);
        ui.painter().set(bg, egui::Shape::rect_stroke(response.rect.shrink(2.0), 6, Stroke::new(1.0, t.border), egui::StrokeKind::Inside));
        response
    };
    egui::Grid::new("object-pad").spacing(egui::vec2(3.0, 3.0)).show(ui, |ui| {
        for (row, (dx, dy, arrow, tip)) in [
            (0.0, -1.0, "arrow-up", tl!("Move up")),
            (1.0, 0.0, "arrow-right", tl!("Move right")),
            (0.0, 1.0, "arrow-down", tl!("Move down")),
        ].into_iter().enumerate() {
            if row == 1 {
                ui.add_enabled_ui(can, |ui| move_arrow(ui, view, doc, page, &targets, "arrow-left", tl!("Move left"), -1.0, 0.0, size));
                let more = ui.add_enabled_ui(can, |ui| tile(ui, "ellipsis", tl!("More options"))).inner;
                egui::Popup::menu(&more).show(|ui| object_actions(ui, view, doc, page, &targets));
            } else {
                ui.allocate_space(egui::vec2(size, size));
            }
            ui.add_enabled_ui(can, |ui| move_arrow(ui, view, doc, page, &targets, arrow, tip, dx, dy, size));
            if row != 1 { ui.allocate_space(egui::vec2(size, size)); }
            match row {
                0 => if ui.add_enabled_ui(can, |ui| tile(ui, "layers", tl!("Layer options"))).inner.clicked() {
                    select_targets(view, doc, page, &targets);
                    view.objects.cycle_beneath(doc, page);
                },
                1 => if ui.add_enabled_ui(can, |ui| tile(ui, "trash-2", tl!("Delete"))).inner.clicked() {
                    view.pending_edit = Edit::delete_objects(page, targets.clone());
                },
                _ => if tile(ui, "x", tl!("Cancel")).clicked() {
                    view.objects.clear();
                    view.object_menu_at = None;
                    leave_single(view);
                },
            }
            ui.end_row();
        }
    });
}

pub(crate) fn object_actions(ui: &mut egui::Ui, view: &mut DocView, doc: &Document, page: usize, targets: &[ObjectTarget]) {
    let Some(xf) = view.page_xform(page) else { return };
    let Ok(inventory) = view.objects.inventory(doc, page) else { return };
    let Some(bounds) = inventory.iter().filter(|o| targets.contains(&o.target))
        .map(|o| screen(&xf, &doc.info, page, o)).reduce(Rect::union) else { return };
    let button = |ui: &mut egui::Ui, label: &str| ui.add_sized([112.0, 44.0], egui::Button::new(label)).clicked();
    egui::Grid::new("object-align-actions").num_columns(2).show(ui, |ui| {
        for (col, (label, dx, dy)) in [
            (tl!("Align left"), xf.rect.left() - bounds.left(), 0.0),
            (tl!("Align top"), 0.0, xf.rect.top() - bounds.top()),
            (tl!("Center horizontally"), xf.rect.center().x - bounds.center().x, 0.0),
            (tl!("Align middle"), 0.0, xf.rect.center().y - bounds.center().y),
            (tl!("Align right"), xf.rect.right() - bounds.right(), 0.0),
            (tl!("Align bottom"), 0.0, xf.rect.bottom() - bounds.bottom()),
        ].into_iter().enumerate() {
            if button(ui, label) {
                let (a,b) = (xf.screen_to_view(bounds.center()), xf.screen_to_view(bounds.center() + egui::vec2(dx, dy)));
                if dx.abs().max(dy.abs()) > 0.01 && let Ok(offset) = doc.object_move_offset(page, [f64::from(b.0-a.0), f64::from(b.1-a.1)]) {
                    select_targets(view, doc, page, targets);
                    view.pending_edit = view.objects.move_by(doc, page, offset);
                }
                ui.close();
            }
            if col % 2 == 1 { ui.end_row(); }
        }
    });
    let [target] = targets else { return };
    let added_image = || doc.added().iter().filter(|item| item.page == page).nth(target.index).and_then(|item| match &item.content {
        pdfcraft_engine::AddedContent::Image(image) => Some(image),
        _ => None,
    });
    let angle = match target.kind {
        ObjectKind::Image => doc.page_images(page).get(target.index).map(|image| {
            let [a,b,..] = image.matrix;
            (b.atan2(a).to_degrees() - f64::from(doc.info.pages[page].rotation) + 180.0).rem_euclid(360.0) - 180.0
        }),
        ObjectKind::Added => added_image().map(|image| f64::from(image.rotation) * 90.0),
        _ => None,
    };
    let Some(angle) = angle else { return };
    ui.separator();
    let mut turn = None;
    ui.horizontal(|ui| {
        if button(ui, tl!("Rotate Counterclockwise")) { turn = Some(-90.0); }
        if button(ui, tl!("Rotate Clockwise")) { turn = Some(90.0); }
    });
    if angle.abs() > 0.01 && button(ui, tl!("Reset rotation")) { turn = Some(angle); }
    if let Some(degrees) = turn {
        view.pending_edit = if target.kind == ObjectKind::Image {
            Some(Edit::EditPageImage { page, index: target.index, change: pdfcraft_engine::ImageEdit::RotateBy(degrees) })
        } else { added_image().map(|original| {
            let mut image = original.clone();
            let steps = (degrees / 90.0).round() as i32;
            image.rotation = (i32::from(image.rotation) - steps).rem_euclid(4) as u8;
            if steps % 2 != 0 {
                let [l,b,r,t] = image.rect;
                let shift = ((r-l) - (t-b)) / 2.0;
                image.rect = [l+shift,b-shift,r-shift,t+shift];
            }
            Edit::UpdateContent { page, index: target.index, content: pdfcraft_engine::AddedContent::Image(image) }
        }) };
        ui.close();
    }
}

/// The objects a touch action acts on: those picked together, else the one the page holds.
pub(crate) fn phone_targets(view: &DocView) -> Option<(usize, Vec<ObjectTarget>)> {
    view.objects.selection().or_else(|| {
        let page = view.current;
        single(view, page).map(|target| (page, vec![target]))
    })
}

fn phone_can_move(view: &DocView, doc: &Document) -> bool {
    doc.allows_modification() && view.pending_edit.is_none() && view.line_editor.is_none() && view.content.draft.is_none()
}

/// Take the one object a tool holds (a paragraph, a picture, added content) into the selection,
/// so the group actions have it as the objects picked together do.
fn select_targets(view: &mut DocView, doc: &Document, page: usize, targets: &[ObjectTarget]) {
    if !view.objects.selected.is_empty() {
        return;
    }
    if let Ok(objects) = view.objects.inventory(doc, page) {
        view.objects.selected = objects.into_iter().filter(|obj| targets.contains(&obj.target)).collect();
        view.objects.page = Some(page);
    }
}

/// How long a finger rests on an arrow before the bar says how to move an object further.
const HINT_DELAY: f64 = 0.6;

/// Whether the arrow `resp` has been held long enough to say, once, that dragging the object is
/// the quicker way. A tap still steps once; holding does not repeat.
fn hold_hint(ui: &egui::Ui, resp: &egui::Response, id: egui::Id) -> bool {
    if !resp.is_pointer_button_down_on() {
        ui.data_mut(|d| d.remove_temp::<f64>(id));
        ui.data_mut(|d| d.remove_temp::<bool>(id.with("said")));
        return false;
    }
    // A finger held still sends no events, and egui only draws frames for events: without this
    // the wait would never end.
    ui.ctx().request_repaint_after(std::time::Duration::from_millis(50));
    let now = ui.input(|i| i.time);
    let start = ui.data(|d| d.get_temp::<f64>(id)).unwrap_or_else(|| {
        ui.data_mut(|d| d.insert_temp(id, now));
        now
    });
    let said = ui.data(|d| d.get_temp::<bool>(id.with("said")).unwrap_or(false));
    if said || now - start < HINT_DELAY {
        return false;
    }
    ui.data_mut(|d| d.insert_temp(id.with("said"), true));
    true
}

/// One arrow of the phone controls, moving the picked objects `dx`, `dy` screen points. A tap
/// steps once; holding it says (once) that the object itself can be dragged instead.
fn move_arrow(
    ui: &mut egui::Ui,
    view: &mut DocView,
    doc: &Document,
    page: usize,
    targets: &[ObjectTarget],
    icon: &str,
    label: &str,
    dx: f32,
    dy: f32,
    size: f32,
) {
    let resp = crate::icons::button(ui, icon, size, false, label);
    if hold_hint(ui, &resp, resp.id.with(("move-hint", icon))) {
        view.objects.notice = Some(tl!("Drag the selection to move it. Esc clears the selection.").into());
    }
    if !resp.clicked() {
        return;
    }
    let Some(xf) = view.page_xform(page) else { return };
    let centre = xf.rect.center();
    let (a, b) = (xf.screen_to_view(centre), xf.screen_to_view(centre + egui::vec2(dx, dy)));
    let Ok(offset) = doc.object_move_offset(page, [f64::from(b.0 - a.0), f64::from(b.1 - a.1)]) else { return };
    select_targets(view, doc, page, targets);
    if !view.objects.selected.is_empty() {
        view.pending_edit = view.objects.move_by(doc, page, offset);
    }
}

/// The arrow keys move the selected image or objects a point, Shift and an arrow ten points,
/// as in Acrobat. They are taken before the view turns the page with them.
pub(crate) fn nudge_keys(ctx: &egui::Context, keys: PageKeys, view: &mut DocView, doc: &Document) {
    if ctx.egui_wants_keyboard_input() || view.pending_edit.is_some() {
        return;
    }
    let image = view.image_selection.as_ref().filter(|s| !s.dragging()).map(|s| (s.page, s.index));
    let objects = view.objects.page.filter(|_| !view.objects.selected.is_empty() && view.objects.gesture.is_none());
    let Some(page) = objects.or(image.map(|(page, _)| page)) else { return };
    let Some(xf) = view.page_xform(page) else { return };
    use egui::Key;
    let mut step = egui::Vec2::ZERO;
    // Only an arrow pressed alone or with Shift, judged by each press's own modifiers (the
    // frame's can differ when a key is let go in the same frame). Alt+← / Alt+→ go back and
    // forward through the view history (#3632) and Ctrl/⌘+← / → turn the page, both in
    // `canvas::shortcuts`.
    keys.take_presses(ctx, |key, modifiers| {
        if modifiers.alt || modifiers.ctrl || modifiers.command || modifiers.mac_cmd {
            return false;
        }
        let direction = match key {
            Key::ArrowLeft => egui::vec2(-1.0, 0.0),
            Key::ArrowRight => egui::vec2(1.0, 0.0),
            Key::ArrowUp => egui::vec2(0.0, -1.0),
            Key::ArrowDown => egui::vec2(0.0, 1.0),
            _ => return false,
        };
        step += direction * if modifiers.shift { 10.0 } else { 1.0 };
        true
    });
    if step == egui::Vec2::ZERO {
        return;
    }
    // A point on screen, whatever the zoom and the view's rotation: one screen pixel's step in
    // view space, at unit length.
    let c = xf.rect.center();
    let unit = |d: egui::Vec2| {
        let (a, b) = (xf.screen_to_view(c), xf.screen_to_view(c + d));
        let v = egui::vec2(b.0 - a.0, b.1 - a.1);
        if v.length() > 0.0 { v / v.length() } else { egui::Vec2::ZERO }
    };
    let delta = unit(egui::vec2(1.0, 0.0)) * step.x + unit(egui::vec2(0.0, 1.0)) * step.y;
    let Ok(offset) = doc.object_move_offset(page, [f64::from(delta.x), f64::from(delta.y)]) else { return };
    if objects.is_some() {
        view.pending_edit = view.objects.move_by(doc, page, offset);
    } else if let Some((page, index)) = image
        && let Some(r) = doc.page_images(page).get(index).map(|im| im.rect)
    {
        let rect = [r[0] + offset[0], r[1] + offset[1], r[2] + offset[0], r[3] + offset[1]];
        view.pending_edit = Some(Edit::EditPageImage { page, index, change: pdfcraft_engine::ImageEdit::Move(rect) });
    }
}

/// Delete (or Backspace) removes the selected objects, as in Acrobat: a paragraph selected by its
/// frame, or everything an area selection took, goes at once instead of one typed character at a
/// time.
pub(crate) fn delete_keys(ctx: &egui::Context, keys: PageKeys, view: &mut DocView) {
    if ctx.egui_wants_keyboard_input() || view.pending_edit.is_some() || view.objects.gesture.is_some() {
        return;
    }
    let Some(page) = view.objects.page.filter(|_| !view.objects.selected.is_empty()) else { return };
    use egui::Key;
    if !(keys.take(ctx, Key::Delete) || keys.take(ctx, Key::Backspace)) {
        return;
    }
    // The selection stays until the edit applies: `prepare` clears it when the document changes,
    // and a refused delete (text used as a clipping path) leaves it selected.
    view.pending_edit = Edit::delete_objects(page, view.objects.selected.iter().map(|o| o.target).collect());
}

fn move_grips(rect: Rect) -> [Pos2; 4] {
    [rect.center_top(), rect.right_center(), rect.center_bottom(), rect.left_center()]
}

/// A markup belongs to PDF page coordinates, not to a text object's ID. Match its
/// individual marked runs instead of the bounding box spanning several lines.
fn markup_runs(a: &pdfcraft_render::Annotation) -> Vec<Rect> {
    if a.quads.is_empty() {
        return vec![Rect::from_two_pos(egui::pos2(a.rect[0], a.rect[1]), egui::pos2(a.rect[2], a.rect[3]))];
    }
    a.quads.iter().map(|quad| {
        let mut r = Rect::NOTHING;
        for p in quad.chunks_exact(2) { r.extend_with(egui::pos2(p[0], p[1])); }
        r
    }).collect()
}

fn markup_label(a: &pdfcraft_render::Annotation) -> Option<&'static str> {
    Some(match a.subtype.as_str() {
        "Underline" => tl!("Underline"),
        "Highlight" => tl!("Highlight"),
        "Caret" | "StrikeOut" if a.intent.is_some() => crate::comments::tool_for(a)?.label(),
        "Ink" if a.intent.as_deref() == Some("FreehandHighlight") => crate::comments::tool_for(a)?.label(),
        "StrikeOut" => tl!("Strikethrough"),
        "Squiggly" => tl!("Squiggly underline"),
        _ => return None,
    })
}

#[path = "eraser_styles.rs"]
mod eraser_styles;

pub(crate) fn markup_eraser(ctx: &egui::Context, view: &mut DocView, doc: &Document, allowed: bool) -> Option<Edit> {
    if view.objects.gesture.is_some() || view.objects.count() > 1 || !view.comments.also.is_empty() { return None; }
    let info = &doc.info;
    let picked = if let (Some(page), [object]) = (view.objects.page, view.objects.selected.as_slice()) {
        Some((page, object.target, object.rect, object.content_type))
    } else if view.comments.selected.is_none() && let Some((page, index)) = view.content.selected {
        let target = ObjectTarget { kind: ObjectKind::Added, index };
        view.objects.cache.entry(page).or_insert_with(|| doc.editable_objects(page)).as_ref().ok()
            .and_then(|objects| objects.iter().find(|o| o.target == target)).map(|o| (page, o.target, o.rect, o.content_type))
    } else { None };
    let (page, bounds, runs) = if let Some((page, _, rect, content_type)) = picked {
        let r = rect.map(|v| v as f32);
        let region = Rect::from_two_pos(egui::pos2(r[0],r[1]), egui::pos2(r[2],r[3]));
        // A background image beneath a paragraph does not own its text markup.
        (page, r, if content_type == "text" { vec![region] } else { Vec::new() })
    } else {
        let (page,index) = view.comments.selected?;
        let a = info.annotations.iter().find(|a| a.page == page && a.index == index)?;
        (page, a.rect, if markup_label(a).is_some() { markup_runs(a) } else { Vec::new() })
    };
    let viewport = view.viewport_rect();
    let anchor = view.page_xform(page)?.user_rect(info, page, bounds).intersect(viewport);
    if !anchor.is_positive() || viewport.width() < 80.0 { return None; }
    let target = picked.map(|(_, target, _, _)| target);
    let comment = if target.is_none() { view.comments.selected } else { None };
    let properties = comment.map(|(p,i)| eraser_styles::comment_styles(ctx, view.pane.key, doc, p, i)).unwrap_or_default();
    let styles = target.map(|target| eraser_styles::for_object(ctx, view.pane.key, doc, page, target)).unwrap_or_default();
    let mut items = Vec::new();
    for a in info.annotations.iter().filter(|a| a.page == page && a.parent.is_none()) {
        let Some(label) = markup_label(a) else { continue };
        if markup_runs(a).iter().any(|mark| runs.iter().any(|r| {
            let hit = r.intersect(*mark);
            hit.is_positive() && hit.area() >= 0.65 * r.area().min(mark.area())
        })) {
            items.push((label, a.index));
        }
    }
    let below = anchor.top() - viewport.top() < 52.0;
    let y = if below { anchor.bottom() + 4.0 } else { anchor.top() - 4.0 };
    let mut edit = None;
    egui::Area::new(egui::Id::unique(("markup-eraser",view.pane.key,page)))
        .order(egui::Order::Foreground).movable(false).constrain_to(viewport)
        .pivot(if below { egui::Align2::LEFT_TOP } else { egui::Align2::LEFT_BOTTOM })
        .fixed_pos(egui::pos2(anchor.left(),y)).show(ctx, |ui| {
            egui::Frame::popup(ui.style()).show(ui, |ui| {
                ui.set_max_width((viewport.width()-24.0).max(48.0));
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(egui::vec2(20.0,32.0), egui::Sense::hover());
                    crate::icons::paint(ui,rect,"eraser",17.0,ui.visuals().text_color());
                    if items.is_empty() && styles.is_empty() && properties.is_empty() { ui.label(tl!("No markup")); }
                    else {
                        egui::ScrollArea::horizontal().id_salt("styles").show(ui, |ui| {
                            ui.horizontal(|ui| {
                                for style in styles.iter() {
                                    if ui.add_enabled(crate::android::editing() && doc.allows_modification(),
                                        egui::Button::new(style.label()).min_size(egui::vec2(44.0,36.0))).clicked()
                                        && let Some(target) = target {
                                        edit = style.erase(doc, page, target);
                                    }
                                }
                                for (label, change, unlocked) in &properties {
                                    if ui.add_enabled(allowed && *unlocked, egui::Button::new(label.as_str())
                                        .min_size(egui::vec2(44.0,36.0))).clicked() { edit = Some(change.clone()); }
                                }
                                for (label,index) in &items {
                                    ui.push_id(*index, |ui| {
                                        if ui.add_enabled(allowed && doc.annotation_deletable(page,*index),
                                            egui::Button::new(format!("{} · {} #{}", tl!("Comment"), label, index + 1)).min_size(egui::vec2(44.0,36.0))).clicked() {
                                            edit = Some(Edit::DeleteAnnotation {page,index:*index});
                                        }
                                    });
                                }
                            });
                        });
                    }
                });
            });
        });
    if edit.is_some() && target.is_some() { view.objects.pending = Some(view.objects.selected.clone()); }
    edit
}

pub(crate) fn paint(painter: &egui::Painter, xf: &PageXform, page: usize, info: &DocInfo, selection: &ObjectSelection, phone: bool) {
    if selection.page != Some(page) {
        return;
    }
    let delta = selection.gesture.filter(|g| !g.marquee).map_or(egui::Vec2::ZERO, |g| g.now - g.start);
    let mut union = Rect::NOTHING;
    for object in &selection.selected {
        let rect = screen(xf, info, page, object).translate(delta);
        painter.rect_filled(rect, 0.0, BLUE.gamma_multiply(0.05));
        painter.rect_stroke(rect, 0.0, Stroke::new(1.5, BLUE), egui::StrokeKind::Outside);
        if phone && object.target.kind == ObjectKind::Text {
            for grip in move_grips(rect) {
                painter.circle_filled(grip, crate::phone_pointer::HANDLE_DRAW, BLUE);
            }
        }
        union = union.union(rect);
    }
    if selection.selected.len() > 1 {
        painter.rect_stroke(union.expand(4.0), 0.0, Stroke::new(1.0, BLUE.gamma_multiply(0.7)), egui::StrokeKind::Outside);
    }
    if let Some(g) = selection.gesture.filter(|g| g.marquee) {
        let area = Rect::from_two_pos(g.start, g.now).intersect(xf.rect);
        painter.rect_filled(area, 0.0, BLUE.gamma_multiply(0.08));
        painter.rect_stroke(area, 0.0, Stroke::new(1.0, BLUE), egui::StrokeKind::Outside);
    }
}

/// Keep the UI refusal actionable and translated; headless callers retain the detailed error.
pub(crate) fn move_error(error: &pdfcraft_engine::EditError) -> String {
    let detail = error.to_string();
    match detail.as_str() {
        "vertical text cannot be moved in a group" => tl!("Vertical text cannot be moved with this selection.").into(),
        "text used as a clipping path cannot be moved in a group" => tl!("Text used as a clipping path cannot be moved with this selection.").into(),
        _ => tl!("These objects could not be moved. Select them again and try a smaller move.").into(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn t(kind: ObjectKind, index: usize) -> ObjectTarget {
        ObjectTarget { kind, index }
    }

    /// Several objects are one step, each object once (the engine orders the deletions).
    #[test]
    fn several_objects_delete_in_one_step() {
        let targets = vec![t(ObjectKind::Added, 0), t(ObjectKind::Text, 1), t(ObjectKind::Image, 0), t(ObjectKind::Text, 1)];
        let edit = Edit::delete_objects(0, targets).unwrap();
        let once = [t(ObjectKind::Added, 0), t(ObjectKind::Text, 1), t(ObjectKind::Image, 0)];
        assert!(matches!(&edit, Edit::DeleteObjects { page: 0, objects } if *objects == once), "{edit:?}");
        assert_eq!(edit.label().wording, "Delete content");
    }

    #[test]
    fn one_object_deletes_with_its_own_edit_and_none_with_nothing() {
        assert!(matches!(Edit::delete_objects(2, vec![t(ObjectKind::Image, 4)]), Some(Edit::EditPageImage { page: 2, index: 4, .. })));
        assert!(Edit::delete_objects(0, Vec::new()).is_none());
    }

    /// Selecting content objects on a page and pressing Delete must queue one edit that removes
    /// them: `page_input` selects and moves content objects but never consumes Delete or
    /// Backspace, so pressing Delete currently does nothing (issue #3780).
    #[test]
    fn delete_key_removes_selected_object() {
        use crate::canvas::page_pointer::PagePointer;
        use crate::{PdfCraftApp, canvas::ViewDefaults};
        use pdfcraft_engine::{DocId, ImageEdit};
        use pdfcraft_render::PageInfo;

        let mut app = PdfCraftApp::new();
        let bytes = app.session.create_blank(300.0, 400.0, 1).unwrap();
        app.open_bytes("blank.pdf", None, bytes.as_ref().clone()).unwrap();
        let doc = app.session.get(app.views[0].id).unwrap();

        let info = pdfcraft_render::DocInfo {
            pages: vec![PageInfo { width: 300.0, height: 400.0, label: String::new(), crop: [0.0, 0.0, 300.0, 400.0], rotation: 0 }],
            ..Default::default()
        };
        let mut view = DocView::new(DocId(1), &info, ViewDefaults::default());
        view.objects.page = Some(0);
        view.objects.selected.push(EditableObject {
            target: ObjectTarget { kind: ObjectKind::Image, index: 0 },
            rect: [50.0, 60.0, 100.0, 110.0],
            content_type: "image",
            text: None,
        });

        let ctx = egui::Context::default();
        let xf = PageXform { rect: Rect::from_min_size(Pos2::ZERO, egui::vec2(800.0, 600.0)), rot: 0, pw: 800.0, ph: 600.0 };
        let ptr = PagePointer { pos: None, ..Default::default() };
        let mut output = ctx.run_ui(
            egui::RawInput {
                screen_rect: Some(Rect::from_min_size(Pos2::ZERO, egui::vec2(800.0, 600.0))),
                events: vec![egui::Event::Key {
                    key: egui::Key::Delete,
                    physical_key: None,
                    pressed: true,
                    repeat: false,
                    modifiers: egui::Modifiers::NONE,
                }],
                ..Default::default()
            },
            |ui| {
                let resp = ui.interact(ui.available_rect_before_wrap(), egui::Id::unique("page"), egui::Sense::click());
                page_input(
                    PageToolContext { ui, resp: &resp, xf: &xf, ptr: &ptr, page: 0, doc, info: &info, keys: Default::default() },
                    PagePress::Free,
                    &mut view,
                );
            },
        );
        output.textures_delta.clear();

        assert!(
            matches!(&view.pending_edit, Some(Edit::EditPageImage { page: 0, index: 0, change: ImageEdit::Delete })),
            "pressing Delete with one object selected must queue that object's deletion as one edit"
        );
    }
}
