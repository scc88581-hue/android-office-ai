use std::cell::Cell;
use std::rc::Rc;

use egui_kittest::Harness;
use egui_kittest::kittest::Queryable;

#[test]
fn preferences_scroll_preserves_disabled_animation() {
    for animated in [false, true] {
        let scroll = Rc::new(Cell::new(false));
        let requested = scroll.clone();
        let mut h = Harness::builder().with_size(egui::vec2(600.0, 400.0)).with_step_dt(1.0 / 60.0).build_ui(move |ui| {
            super::preferences_scroll(ui, 200.0, |ui| {
                ui.add_space(1000.0);
                let target = ui.label("Scroll target");
                if requested.replace(false) {
                    ui.scroll_to_rect(target.rect, Some(egui::Align::BOTTOM));
                }
                ui.add_space(300.0);
            });
        });
        h.ctx.all_styles_mut(|style| {
            style.scroll_animation = if animated { egui::style::ScrollAnimation::default() } else { egui::style::ScrollAnimation::none() };
        });
        h.run_steps(4);
        let before = h.get_by_label("Scroll target").rect().top();
        scroll.set(true);
        h.run_steps(4);
        let early = h.get_by_label("Scroll target").rect().top();
        h.run_steps(20);
        let settled = h.get_by_label("Scroll target").rect().top();
        assert!((before - settled).abs() > 50.0, "the target must scroll: {before} -> {settled}");
        assert_eq!((early - settled).abs() > 1.0, animated, "animated: {animated}, early: {early}, settled: {settled}");
    }
}

/// One real face in every family a dialog draws with. The bundled interface faces are behind a
/// feature the test build leaves off, so without this a label would have no glyph at all.
fn install_test_fonts(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::empty();
    let face = std::sync::Arc::new(egui::FontData::from_static(include_bytes!("../../../../assets/fonts/Inter-Regular.ttf")));
    fonts.font_data.insert("test-face".to_owned(), face);
    for family in [
        egui::FontFamily::Proportional,
        egui::FontFamily::Monospace,
        egui::FontFamily::Name("medium".into()),
        egui::FontFamily::Name("semibold".into()),
    ] {
        fonts.families.insert(family, vec!["test-face".to_owned()]);
    }
    ctx.set_fonts(fonts);
}

/// The card of a phone dialog, drawn with `rows` lines of body text and a two-button footer, at a
/// 360x800 phone screen. Returns the card rect and the two button rects.
fn phone_card(rows: usize) -> (egui::Rect, egui::Rect, egui::Rect) {
    let first_frame = Cell::new(true);
    let mut h = Harness::builder()
        .with_size(egui::vec2(360.0, 800.0))
        .with_step_dt(1.0 / 60.0)
        .with_context_setup(install_test_fonts)
        .build_ui(move |ui| {
            crate::widgets::show_modal_pinned(ui.ctx(), "test-dialog", first_frame.replace(false), |ui, part| {
                if part == crate::widgets::DialogPart::Footer {
                    crate::widgets::action_row(ui, |ui| {
                        let _ = crate::widgets::pill_button(ui, "Cancel", false);
                        let _ = crate::widgets::pill_button(ui, "OK", true);
                    });
                    return true;
                }
                ui.set_width(260.0);
                for i in 0..rows {
                    ui.label(format!("Row number {i}"));
                }
                true
            });
        });
    h.run_steps(12);
    let card = h
        .ctx
        .data(|d| d.get_temp::<egui::Rect>(egui::Id::unique("test-dialog").with("card")))
        .expect("the dialog records the card it drew");
    let cancel = h.get_by_label("Cancel").rect();
    let ok = h.get_by_label("OK").rect();
    (card, cancel, ok)
}

#[test]
fn phone_dialog_card_grows_with_its_contents() {
    let (short, _, _) = phone_card(3);
    let (tall, _, _) = phone_card(40);
    assert!(
        short.height() < tall.height(),
        "a card with fewer rows must be shorter: {} vs {}",
        short.height(),
        tall.height()
    );
    assert!(tall.height() <= 800.0, "the card must stay on the screen: {}", tall.height());
    assert!(short.height() >= 800.0 / 3.0 - 40.0, "a card keeps a floor on its height: {}", short.height());
}

#[test]
fn phone_dialog_keeps_its_buttons_centred_and_inside_the_card() {
    let (card, cancel, ok) = phone_card(6);
    // The row's own extent, not the midpoint of two button centres: the buttons have different
    // widths, so the midpoint of their centres is not the middle of the row.
    let middle = (cancel.left().min(ok.left()) + cancel.right().max(ok.right())) * 0.5;
    assert!(
        (middle - card.center().x).abs() < 2.0,
        "the action row must be centred on the card: row at {middle}, card at {}",
        card.center().x
    );
    assert!(ok.center().x < cancel.center().x, "the first button drawn must end up on the right");
    assert!(
        ok.bottom() <= card.bottom() + 1.0 && ok.top() > card.center().y,
        "the action row must sit under the contents and inside the card: button {ok:?}, card {card:?}"
    );
}
