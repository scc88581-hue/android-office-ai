//! The embedded slide reader paints a presentation without attaching the editor's hit targets,
//! shortcuts or IME. A single full-size texture bounds memory independently of the slide count.
use crate::locale::tr;
use deckcraft_color::Rgba;
use deckcraft_render::{RenderOpts, render_reading_slide};
use egui::{Color32, Key, Rect, ScrollArea, Sense, TextureHandle, Ui, pos2, vec2};

use crate::{SlideApp, textures};

pub(crate) struct Reader {
    pub(crate) selection: crate::slide_selection::Selection,
    ink: Rgba,
    paper: Rgba,
    texture: Option<((u64, usize, u32, u32), TextureHandle)>,
}

impl Default for Reader {
    fn default() -> Self {
        Self { selection: Default::default(), ink: Rgba::BLACK, paper: Rgba::WHITE, texture: None }
    }
}

impl Reader {
    pub(crate) fn invalidate_texture(&mut self) {
        self.texture = None;
    }

    pub(crate) fn invalidate(&mut self) {
        self.texture = None;
        self.selection = Default::default();
    }

    pub(crate) fn set_colors(&mut self, ink: Rgba, paper: Rgba) {
        if (ink, paper) != (self.ink, self.paper) {
            self.ink = ink;
            self.paper = paper;
            self.texture = None;
        }
    }
}

impl SlideApp {
    pub(crate) fn read_slides(&mut self, ui: &mut Ui) {
        let ctx = ui.ctx().clone();
        let paper = self.reader.paper;
        let ink = self.reader.ink;
        let paper_color = Color32::from_rgb(paper.r, paper.g, paper.b);
        let ink_color = Color32::from_rgb(ink.r, ink.g, ink.b);
        let Some(d) = self.session.active() else { return };
        let (uid, slide, count) = (d.uid, d.selection.slide, d.doc.slides.len());
        self.reader.selection.change_slide((uid, slide));
        let mut next = None;
        let mut present = false;
        egui::Panel::bottom("reader-pages").exact_size(46.0).resizable(false).frame(egui::Frame::NONE.fill(paper_color)).show(ui, |ui| {
            ui.visuals_mut().override_text_color = Some(ink_color);
            ui.horizontal_centered(|ui| {
                // The host's document menu occupies the lower left corner.
                ui.add_space(((ui.available_width() - 224.0) * 0.5).max(56.0));
                if ui.add_enabled(slide > 0, egui::Button::new("◀").frame(false).min_size(vec2(44.0, 44.0))).clicked() {
                    next = Some(false);
                }
                ui.label(format!("{} / {}", if count == 0 { 0 } else { slide + 1 }, count));
                if ui.add_enabled(slide + 1 < count, egui::Button::new("▶").frame(false).min_size(vec2(44.0, 44.0))).clicked() {
                    next = Some(true);
                }
                if count > 0 && ui.add(egui::Button::new(tr("Present")).frame(false).min_size(vec2(44.0, 44.0))).clicked() {
                    present = true;
                }
            });
        });
        egui::CentralPanel::default().frame(egui::Frame::NONE.fill(paper_color)).show(ui, |ui| {
            if count == 0 {
                return;
            }
            let area = ui.available_rect_before_wrap();
            let points = vec2(d.doc.slide_size.width.max(1.0) as f32, d.doc.slide_size.height.max(1.0) as f32);
            let fit = (area.width() / points.x).min(area.height() / points.y);
            let magnify = ctx.input(|input| input.zoom_delta());
            if magnify != 1.0 {
                self.ui.zoom = Some((self.ui.zoom.unwrap_or(1.0) * magnify).clamp(1.0, 4.0));
            }
            let zoom = self.ui.zoom.unwrap_or(1.0).max(0.25);
            let size = points * (fit * zoom);
            let pixels = size * ctx.pixels_per_point();
            let (w, h) = textures::fit_size((pixels.x.round() as u32, pixels.y.round() as u32), textures::max_side(&ctx).min(2304));
            let key = (uid, slide, w, h);
            if self.reader.texture.as_ref().is_none_or(|(k, _)| *k != key) {
                let opts = RenderOpts { scale: f64::from(w) / d.doc.slide_size.width.max(1.0), size: Some((w, h)), ..Default::default() };
                let img = render_reading_slide(&d.doc, slide, &opts, ink, paper);
                let tex = textures::upload_editor(&ctx, "reader-slide", textures::to_color_image(&img, false));
                self.reader.texture = Some((key, tex));
            }
            let mut selecting = false;
            if let Some((_, tex)) = &self.reader.texture {
                let source = if self.reader.selection.dragging() { egui::scroll_area::ScrollSource::NONE } else { Default::default() };
                ScrollArea::both().scroll_source(source).id_salt(("slide-scroll", uid, slide)).show(ui, |ui| {
                    let (extent, _) = ui.allocate_exact_size(area.size().max(size), Sense::hover());
                    let dest = Rect::from_center_size(extent.center(), size);
                    ui.painter().image(tex.id(), dest, Rect::from_min_max(pos2(0., 0.), pos2(1., 1.)), Color32::WHITE);
                    selecting = self.reader.selection.interact(ui, dest, fit * zoom, &d.doc, slide);
                });
            }
            if zoom <= 1.0 {
                let (_, swiped) = crate::mobile::swipe(&ctx, ui.id().with(("reader-swipe", uid)), area, Rect::NOTHING);
                if !selecting {
                    next = next.or(swiped);
                }
            }
            ctx.input(|i| {
                if i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::PageDown) {
                    next = Some(true);
                }
                if i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::PageUp) {
                    next = Some(false);
                }
            });
        });
        if present { self.start_show(slide, false); ctx.request_repaint(); }
        else if let Some(forward) = next {
            let target = if forward { slide.saturating_add(1) } else { slide.saturating_sub(1) };
            if target != slide && target < count {
                let _ = self.session.execute("slide.go", &serde_json::json!({"index":target}));
                ctx.request_repaint();
            }
        }
    }
}
