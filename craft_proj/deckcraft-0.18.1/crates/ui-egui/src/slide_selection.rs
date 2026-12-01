//! A range in the rendered slide's actual text layout. Indices stay in document order
//! for copying, and the layout supplies the visual runs for rotated or bidirectional text.
use deckcraft_geom::Point;
use deckcraft_model::{Presentation, edit};
use deckcraft_render::PlacedText;
use deckcraft_text::Pos;
use egui::{Color32, Pos2, Rect, Ui, pos2, vec2};

#[derive(Copy, Clone, Eq, PartialEq, Ord, PartialOrd)]
struct Mark {
    shape: usize,
    pos: Pos,
}

#[derive(Default)]
pub(super) struct Selection {
    slide: Option<(u64, usize)>,
    layout: Option<Vec<PlacedText>>,
    range: Option<(Mark, Mark)>,
    pending: Option<(Pos2, f64)>,
    dragging: bool,
}

pub(super) fn notify(can_copy: bool, started: bool, dragging: bool) {
    if let Some(w) = web_sys::window()
        && let (Ok(Some(parent)), Ok(origin)) = (w.parent(), w.location().origin())
        && let Ok(message) = js_sys::JSON::parse(
            &serde_json::json!({
                "type":"craft:readerSelection","canCopy":can_copy,"started":started,"dragging":dragging
            })
            .to_string(),
        )
    {
        let _ = parent.post_message(&message, &origin);
    }
}

impl Selection {
    pub(super) fn dragging(&self) -> bool {
        self.dragging
    }

    pub(super) fn change_slide(&mut self, key: (u64, usize)) {
        if self.slide != Some(key) {
            if self.range.is_some() {
                notify(false, false, false);
            }
            *self = Self { slide: Some(key), ..Default::default() };
        }
    }

    fn bounds(&self) -> Option<(Mark, Mark)> {
        let (a, b) = self.range?;
        (a != b).then_some((a.min(b), a.max(b)))
    }

    fn segments(&self) -> impl Iterator<Item = (&PlacedText, Pos, Pos)> {
        self.bounds().into_iter().flat_map(|(a, b)| {
            self.layout.iter().flatten().enumerate().skip(a.shape).take(b.shape - a.shape + 1).map(move |(i, text)| {
                let end = edit::end(&text.body);
                (text, if i == a.shape { a.pos } else { Pos::default() }, if i == b.shape { b.pos } else { Pos { para: end.0, ch: end.1 } })
            })
        })
    }

    pub(super) fn text(&self) -> String {
        self.segments()
            .map(|(t, a, b)| edit::text_range(&t.body, (a.para, a.ch), (b.para, b.ch)))
            .filter(|s| !s.is_empty())
            .collect::<Vec<_>>()
            .join("\n")
    }

    fn hit(&self, point: Point, limit: f64) -> Option<Mark> {
        let mut best = None;
        let mut distance = limit;
        for (i, t) in self.layout.as_ref()?.iter().enumerate().rev() {
            let p = t.transform.inverse() * point;
            for line in &t.layout.lines {
                if line.start == line.end {
                    continue;
                }
                let Some((left, right)) = line.span(line.start, line.end) else { continue };
                let x = p.x.clamp(left, right);
                let y = p.y.clamp(line.top, line.bottom);
                let d = (t.transform * Point::new(x, y)).distance(point);
                if d < distance {
                    distance = d;
                    best = Some(Mark { shape: i, pos: t.layout.hit(Point::new(x, (line.top + line.bottom) * 0.5)) });
                }
            }
        }
        best
    }

    fn handle(&self, m: Mark, dest: Rect, scale: f32) -> Option<Pos2> {
        let t = self.layout.as_ref()?.get(m.shape)?;
        let (x, _, bottom) = t.layout.caret(m.pos)?;
        let v = t.transform * Point::new(x, bottom);
        Some(dest.min + vec2(v.x as f32 * scale, v.y as f32 * scale + 4.0))
    }

    pub(super) fn interact(&mut self, ui: &Ui, dest: Rect, scale: f32, doc: &Presentation, slide: usize) -> bool {
        let (point, pressed, down, time, pinch) =
            ui.input(|i| (i.pointer.interact_pos(), i.pointer.primary_pressed(), i.pointer.primary_down(), i.time, i.multi_touch().is_some()));
        let old_active = self.bounds().is_some();
        let was_dragging = self.dragging;
        let mut used = was_dragging;
        let mut started = false;
        if pinch {
            self.pending = None;
            self.dragging = false;
        } else if let Some(p) = point {
            let local = Point::new(f64::from((p.x - dest.min.x) / scale), f64::from((p.y - dest.min.y) / scale));
            if pressed && ui.clip_rect().contains(p) {
                let handle = self.bounds().and_then(|(a, b)| {
                    [(a, b), (b, a)]
                        .into_iter()
                        .filter_map(|(m, anchor)| {
                            let distance = self.handle(m, dest, scale)?.distance(p);
                            (distance <= 15.0).then_some((distance, anchor, m))
                        })
                        .min_by(|a, b| a.0.total_cmp(&b.0))
                });
                if let Some((_, anchor, m)) = handle {
                    self.range = Some((anchor, m));
                    self.dragging = true;
                } else {
                    self.range = None;
                    if dest.contains(p) {
                        self.pending = Some((p, time));
                        ui.ctx().request_repaint_after(std::time::Duration::from_millis(450));
                    }
                }
            }
            if let Some((origin, since)) = self.pending {
                if !down || origin.distance(p) > 9.0 {
                    self.pending = None;
                } else if time - since >= 0.45 {
                    self.pending = None;
                    self.layout.get_or_insert_with(|| deckcraft_render::place_slide(doc, slide).texts);
                    if let Some(hit) = self.hit(local, 7.0 / f64::from(scale)) {
                        let shape = hit.shape;
                        let (a, b) = edit::word_at(&self.layout.as_ref().unwrap()[shape].body, (hit.pos.para, hit.pos.ch));
                        let mark = |(para, ch)| Mark { shape, pos: Pos { para, ch } };
                        if a != b {
                            self.range = Some((mark(a), mark(b)));
                            self.dragging = true;
                            started = true;
                        }
                    }
                } else {
                    ui.ctx().request_repaint_after(std::time::Duration::from_secs_f64((0.45 - time + since).max(0.001)));
                }
            }
            if self.dragging
                && !started
                && ui.input(|i| i.pointer.delta().length_sq() > 0.0)
                && let Some((anchor, _)) = self.range
                && let Some(m) = self.hit(local, f64::INFINITY)
            {
                self.range = Some((anchor, m));
            }
            used |= self.dragging;
        }
        if !down {
            self.pending = None;
            self.dragging = false;
        }
        let active = self.bounds().is_some();
        if started || active != old_active || self.dragging != was_dragging {
            notify(active, started, self.dragging);
        }
        let highlight = Color32::from_rgba_unmultiplied(82, 153, 246, 96);
        for (t, a, b) in self.segments() {
            for r in t.layout.selection_rects(a, b) {
                let corners = [(r.x0, r.y0), (r.x1, r.y0), (r.x1, r.y1), (r.x0, r.y1)].map(|(x, y)| {
                    let p = t.transform * Point::new(x, y);
                    dest.min + vec2(p.x as f32 * scale, p.y as f32 * scale)
                });
                ui.painter().add(egui::Shape::convex_polygon(corners.to_vec(), highlight, egui::Stroke::NONE));
            }
        }
        if let Some((a, b)) = self.bounds() {
            for m in [a, b] {
                if let Some(p) = self.handle(m, dest, scale) {
                    ui.painter().circle_filled(pos2(p.x, p.y), 4.0, Color32::from_rgb(82, 153, 246));
                }
            }
        }
        used
    }
}
