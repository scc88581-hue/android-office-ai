//! The expanded All tools view: every tool, filed under Acrobat-style categories. A rail down the
//! left edge names the categories in one short word each; the tools of the chosen category fill the
//! space beside it. Both scroll vertically, so a phone reaches every tool with one thumb. The
//! sidebar's expand button opens the view; Esc or choosing a tool closes it again.

use egui::{Align2, Color32, CornerRadius, Rect, Sense, Stroke, vec2};
use pdfcraft_engine::catalog::{self, Availability, TOOL_CATEGORIES, ToolCategory, ToolGroup};

use crate::theme::{self, Tokens};
use crate::{PdfCraftApp, icons, widgets};

const MOBILE_EXPORTS: [ToolGroup; 2] = [
    ToolGroup { id: "export.ocr", label: "OCR", icon: "scan-text", hue: [47, 125, 157], badge: None, availability: Availability::Ready, sections: &[] },
    ToolGroup { id: "export.epub", label: "EPUB", icon: "book-open", hue: [79, 132, 94], badge: None, availability: Availability::Ready, sections: &[] },
];

const FORM_LIST: ToolGroup = ToolGroup {
    id: "form.list", label: "Form list", icon: "list", hue: [82, 108, 170],
    badge: None, availability: Availability::Ready, sections: &[],
};

const FILL_FORM: ToolGroup = ToolGroup {
    id: "form.fill", label: "Fill form", icon: "pencil", hue: [58, 134, 111],
    badge: None, availability: Availability::Ready, sections: &[],
};

// Page organization, editing, comments, measurement and AI have direct phone entries.
const PHONE_CATEGORIES: &[ToolCategory] = &[
    ToolCategory { label: "Export & Convert", short: "Export & Convert", groups: &["export", "compress"] },
    ToolCategory { label: "Create & Edit", short: "Create", groups: &["create", "combine", "organize", "scan"] },
    ToolCategory { label: "Review & Compare", short: "Review", groups: &["compare"] },
    ToolCategory { label: "Forms & Signatures", short: "Forms", groups: &["form", "form.list", "form.fill", "fill_sign", "certificate"] },
    ToolCategory { label: "Security", short: "Security", groups: &["protect", "redact"] },
    ToolCategory { label: "Standards", short: "Standards", groups: &["accessibility", "standards", "print_production"] },
];

const DOCUMENT_PANELS: &[(&str, crate::RightPanel)] = &[
    ("Attachments", crate::RightPanel::Attachments),
    ("Bookmarks", crate::RightPanel::Bookmarks),
    ("Tags", crate::RightPanel::Tags),
    ("Layers", crate::RightPanel::Layers),
    ("Signatures", crate::RightPanel::Signatures),
];

const TILE: egui::Vec2 = vec2(148.0, 118.0);
/// The category rail's width on a phone: room for one short name, no more.
const COMPACT_RAIL: f32 = 112.0;
/// The category rail's width in a desktop window.
const RAIL: f32 = 168.0;

/// Number of tool tiles in one phone row. Fixed at three: pdfcraft has a complete icon set,
/// so a three-across grid of icon tiles fits a phone without crowding.
fn phone_columns() -> usize { 3 }

/// Width of each tile for `columns` across, with `gap` between neighbours.
fn tile_width(available: f32, columns: usize, gap: f32) -> f32 {
    ((available - gap * (columns.saturating_sub(1)) as f32) / columns as f32).floor().max(1.0)
}

/// Which special rail item the phone selected: `None` means a tool category. Kept in ctx data so
/// it survives panel rebuilds without adding a field to the app state.
fn phone_rail_selected(ui: &egui::Ui) -> Option<&'static str> {
    ui.data(|d| d.get_temp::<Option<&'static str>>(egui::Id::unique("phone-all-tools-rail"))).flatten()
}
fn set_phone_rail_selected(ui: &egui::Ui, value: Option<&'static str>) {
    ui.data_mut(|d| d.insert_temp(egui::Id::unique("phone-all-tools-rail"), value));
}

/// Draw the view over the workspace: the categories down the left, the chosen one's tools beside
/// them. Choosing a tile opens that tool's panel.
pub fn show(app: &mut PdfCraftApp, ui: &mut egui::Ui) {
    let t = Tokens::get(ui.ctx());
    // A dialog, prompt or the command palette over the view owns Escape.
    if !app.modal_open() && !app.palette_open && ui.input(|i| i.key_pressed(egui::Key::Escape)) {
        app.all_tools_full = false;
        return;
    }
    let categories = if app.compact.active { PHONE_CATEGORIES } else { TOOL_CATEGORIES };
    let last = categories.len().saturating_sub(1);
    let listed = app.all_tools_category.min(last);
    let mut chosen = None;
    egui::Frame::NONE.fill(t.panel).show(ui, |ui| {
        ui.set_min_size(ui.available_size());
        let margin = if app.compact.active { egui::Margin::same(6) } else { egui::Margin { left: 16, right: 16, top: 12, bottom: 12 } };
        egui::Frame::NONE.inner_margin(margin).show(ui, |ui| {
            ui.set_width(ui.available_width());
            let height = ui.available_height().max(1.0);
            let rail = if app.compact.active { COMPACT_RAIL.min(ui.available_width() * 0.32) } else { RAIL };
            ui.horizontal_top(|ui| {
                ui.spacing_mut().item_spacing.x = 10.0;
                ui.allocate_ui_with_layout(vec2(rail, height), egui::Layout::top_down(egui::Align::Min), |ui| {
                    ui.set_min_size(vec2(rail, height));
                    ui.set_max_width(rail);
                    egui::ScrollArea::vertical().id_salt("all-tools-categories").auto_shrink([false, false]).show(ui, |ui| {
                        // The page grid leads the rail: it is a place in the document rather than a
                        // tool, and the phone's bar no longer carries it.
                        if rail_row(ui, &t, tl!("Pages"), false).clicked() {
                            app.all_tools_full = false;
                            app.run_command("page.organize");
                        }
                        // Edit a PDF and Comments show their options in the pane on the right,
                        // like the categories below — no jump to a separate tool page.
                        let selected = phone_rail_selected(ui);
                        if rail_row(ui, &t, tl!("Edit"), selected == Some("edit")).clicked() {
                            set_phone_rail_selected(ui, Some("edit"));
                        }
                        if rail_row(ui, &t, tl!("Comments"), selected == Some("comment")).clicked() {
                            set_phone_rail_selected(ui, Some("comment"));
                        }
                        if app.compact.active && app.active.is_some() {
                            for &(name, _) in DOCUMENT_PANELS {
                                if rail_row(ui, &t, tl!(name), selected == Some(name)).clicked() {
                                    set_phone_rail_selected(ui, Some(name));
                                }
                            }
                        }
                        ui.add_space(8.0);
                        if app.compact.active && rail_row(ui, &t, tl!("Measure objects"), false).clicked() {
                            chosen = Some("measure");
                        }
                        for (index, category) in categories.iter().enumerate() {
                            if category_row(ui, &t, category, selected.is_none() && index == listed).clicked() {
                                set_phone_rail_selected(ui, None);
                                app.all_tools_category = index;
                            }
                        }
                        if app.compact.active && rail_row(ui, &t, tl!("AI assistant"), false).clicked() {
                            chosen = Some("ai");
                        }
                    });
                });
                let tools_width = ui.available_width().max(1.0);
                ui.allocate_ui_with_layout(vec2(tools_width, height), egui::Layout::top_down(egui::Align::Min), |ui| {
                    ui.set_min_size(vec2(tools_width, height));
                    // A different category starts at its first tool rather than where the last one
                    // was scrolled to.
                    let special = phone_rail_selected(ui);
                    if app.compact.active && app.active.is_some()
                        && let Some(&(_, panel)) = DOCUMENT_PANELS.iter().find(|(name, _)| Some(*name) == special)
                    {
                        super::right::draw_panel(app, ui, panel, true);
                        return;
                    }
                    egui::ScrollArea::vertical().id_salt(("all-tools-of", special, listed)).auto_shrink([false, false]).show(ui, |ui| {
                        // Rail shortcuts: Edit a PDF and Comments keep their options on the right
                        // instead of jumping to a separate tool page.
                        if let Some(id) = special {
                            if let Some(cmd) = tool_options(ui, &t, app, id) {
                                if app.compact.active && matches!(id, "edit" | "comment") {
                                    app.all_tools_full = false;
                                    app.compact.sheet = None;
                                }
                                app.run_command(cmd);
                            }
                            return;
                        }
                        let Some(category) = categories.get(listed) else {
                            return;
                        };
                        let found: Vec<&ToolGroup> = MOBILE_EXPORTS
                            .iter()
                            .filter(|_| app.compact.active && cfg!(target_arch = "wasm32") && category.label == "Export & Convert")
                            .chain(category.groups.iter().filter_map(|id| match *id { "form.fill" => Some(&FILL_FORM), "form.list" => Some(&FORM_LIST), _ => catalog::group(id) }))
                            .collect();
                        if app.compact.active {
                            let gap = 4.0;
                            // Phones show three tool tiles per row; pdfcraft's catalog has a
                            // complete icon for every group, so the icons stay visible.
                            let columns = phone_columns();
                            let width = tile_width(ui.available_width(), columns, gap);
                            for row in found.chunks(columns) {
                                ui.horizontal(|ui| {
                                    ui.spacing_mut().item_spacing.x = gap;
                                    for g in row {
                                        if tile(ui, &t, g, Some(width)).clicked() {
                                            chosen = Some(g.id);
                                        }
                                    }
                                });
                            }
                        } else {
                            ui.horizontal_wrapped(|ui| {
                                ui.spacing_mut().item_spacing = vec2(14.0, 14.0);
                                for g in found {
                                    if tile(ui, &t, g, None).clicked() {
                                        chosen = Some(g.id);
                                    }
                                }
                            });
                        }
                    });
                });
            });
        });
    });
    if let Some(id) = chosen {
        #[cfg(target_arch = "wasm32")]
        if matches!(id, "export.ocr" | "export.epub") {
            crate::android::post_parent(&serde_json::json!({"type":"pdfcraft:host", "action": id}));
            return;
        }
        app.select_tool(id);
    }
}

/// Rows that must keep this exact shape and order, before the rest of the section pairs up. One
/// command takes the whole width; two share it. Kept short on purpose: the phone pairs everything
/// else automatically.
fn fixed_rows(group_id: &str) -> &'static [&'static [&'static str]] {
    match group_id {
        // Long names first, then the note and the text box together.
        "comment" => &[
            &["comment.highlight"],
            &["comment.squiggly"],
            &["comment.note", "comment.freetext"],
        ],
        // Edit text & images on a row of its own, then Organize beside Rotate.
        "edit" => &[&["edit.edit_text"], &["page.rotate", "page.organize"]],
        _ => &[],
    }
}

/// A tool group's options in the right pane, two to a row (a long name takes the whole row). Used
/// by the rail's Edit and Comments entries so their options stay inline instead of jumping to a
/// separate tool page. Returns the command of the tapped option, if any.
fn tool_options(ui: &mut egui::Ui, t: &Tokens, app: &PdfCraftApp, group_id: &str) -> Option<&'static str> {
    let g = catalog::group(group_id)?;
    let hue = Color32::from_rgb(g.hue[0], g.hue[1], g.hue[2]);
    let mut run = None;
    for section in g.sections {
        ui.add_space(6.0);
        ui.label(egui::RichText::new(tl!(section.title)).font(theme::semibold(12.0)).color(t.text_faint));

        // Rows the group insists on, then everything left over pairs up.
        let mut rows: Vec<Vec<&catalog::ToolItem>> = Vec::new();
        let mut placed: Vec<&str> = Vec::new();
        for wanted in fixed_rows(group_id) {
            let mut row = Vec::new();
            for command in *wanted {
                if let Some(item) = section.items.iter().find(|i| i.command == *command && catalog::listed(i)) {
                    placed.push(item.command);
                    row.push(item);
                }
            }
            if !row.is_empty() {
                rows.push(row);
            }
        }
        let mut pair: Vec<&catalog::ToolItem> = Vec::new();
        for item in section.items.iter().filter(|i| catalog::listed(i)) {
            if placed.contains(&item.command) {
                continue;
            }
            pair.push(item);
            if pair.len() == 2 {
                rows.push(std::mem::take(&mut pair));
            }
        }
        if !pair.is_empty() {
            rows.push(pair);
        }

        let gap = ui.spacing().item_spacing.x;
        for row in rows {
            let count = row.len() as f32;
            let width = ((ui.available_width() - gap * (count - 1.0)) / count).max(1.0);
            ui.horizontal(|ui| {
                for &item in &row {
                    if let Some(cmd) = option_button(ui, t, app, item, hue, width) {
                        run = Some(cmd);
                    }
                }
            });
            ui.add_space(4.0);
        }
    }
    run
}

/// One option in the right pane's list: a 48dp card with its icon and name, dimmed when the
/// command isn't available. Returns whether it was tapped.
pub(super) fn option_button(ui: &mut egui::Ui, t: &Tokens, app: &PdfCraftApp, item: &catalog::ToolItem, hue: Color32, width: f32) -> Option<&'static str> {
    let ready = item.availability == Availability::Ready;
    let enabled = ready
        && pdfcraft_engine::commands::command(item.command).is_some_and(|spec| app.command_enabled(spec));
    let (rect, resp) = ui.allocate_exact_size(vec2(width, 48.0), Sense::click());
    resp.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, enabled, tl!(item.label)));
    let press = theme::Press::track(ui, &resp);
    ui.painter().rect(
        rect,
        CornerRadius::same(8),
        press.fill(t.card, t.hover, t.pressed),
        Stroke::new(1.0, t.divider),
        egui::StrokeKind::Inside,
    );
    let body = rect.translate(press.offset());
    let ink = if enabled { t.text } else { t.text_muted };
    let icon_hue = if enabled { hue } else { t.text_faint };
    icons::paint(
        ui,
        Rect::from_min_size(body.left_center() + vec2(12.0, -11.0), vec2(22.0, 22.0)),
        item.icon,
        20.0,
        icon_hue,
    );
    // A 48-point card has room for two lines.
    let mut job = egui::text::LayoutJob::single_section(
        tl!(item.label).to_owned(),
        egui::TextFormat { font_id: theme::medium(14.0), color: ink, ..Default::default() },
    );
    job.wrap.max_width = (width - 46.0 - 8.0).max(1.0);
    job.wrap.max_rows = 2;
    job.wrap.break_anywhere = false;
    let galley = ui.painter().layout_job(job);
    ui.painter().galley(
        egui::pos2(body.left_center().x + 46.0, body.center().y - galley.size().y / 2.0),
        galley,
        ink,
    );
    if !item.actions.is_empty() {
        return super::edit::actions_menu(app, ui, &resp, item, rect.right_center() - vec2(8.0, 0.0), ink);
    }
    (enabled && theme::hand(resp).clicked()).then_some(item.command)
}

/// One name in the rail: a button as tall as a finger needs, wrapped so a longer translation still
/// fits, filled when it is the category whose tools show.
fn rail_row(ui: &mut egui::Ui, t: &Tokens, label: &str, selected: bool) -> egui::Response {
    let color = if selected { t.accent_text } else { t.text };
    let text = egui::RichText::new(label).font(theme::medium(13.0)).color(color);
    let width = ui.available_width().max(1.0);
    ui.add_sized([width, 40.0], egui::Button::new(text).wrap().selected(selected))
}

/// A tool category in the rail, under its short name; its full name shows on hover.
fn category_row(ui: &mut egui::Ui, t: &Tokens, category: &ToolCategory, selected: bool) -> egui::Response {
    rail_row(ui, t, tl!(category.short), selected).on_hover_text(tl!(category.label))
}

/// One tool's tile: its icon and name, then whether it works today (a planned tool is greyed out
/// with its milestone). A name or note cut short shows in full on hover.
fn tile(ui: &mut egui::Ui, t: &Tokens, g: &ToolGroup, compact_width: Option<f32>) -> egui::Response {
    let label = if matches!(g.id, "export.ocr" | "export.epub") { format!("{} {}", tl!("Export"), g.label) } else if compact_width.is_some() && g.id == "form" { tl!("Design form").to_owned() } else { tl!(g.label).to_owned() };
    let compact = compact_width.is_some();
    let size = compact_width.map_or(TILE, |w| vec2(w, 76.0));
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    resp.widget_info(|| egui::WidgetInfo::labeled(egui::Role::Button, true, label.as_str()));
    let press = theme::Press::track(ui, &resp);
    crate::home::card_lift(ui, t, rect, press);
    ui.painter().rect(rect, CornerRadius::same(10), press.fill(t.card, t.hover, t.pressed), Stroke::new(1.0, t.divider), egui::StrokeKind::Inside);
    let body = rect.translate(press.offset());
    let ready = g.availability == Availability::Ready;
    let hue = Color32::from_rgb(g.hue[0], g.hue[1], g.hue[2]);
    let (icon_size, icon_gap, padding) = if compact { (20.0, 4.0, 6.0) } else { (30.0, 10.0, 16.0) };
    let text_width = (body.width() - padding).max(1.0);
    let mut job = egui::text::LayoutJob::simple(label.clone(), theme::medium(13.0), if ready { t.text } else { t.text_muted }, text_width);
    job.halign = egui::Align::Center;
    job.wrap.max_rows = 2;
    let title = ui.fonts_mut(|f| f.layout_job(job));
    let mut elided = title.elided;
    let title_h = title.size().y;
    // Whether the tool works today, or the badge its own tools wear.
    let note = match g.availability {
        Availability::Ready if compact => g.badge.map(|b| tl!(b).to_owned()).unwrap_or_default(),
        Availability::Ready => String::new(),
        Availability::Planned(m) => format!("{} · {m}", tl!("Planned")),
        Availability::Provider => g.badge.map(|b| tl!(b).to_owned()).unwrap_or_default(),
    };
    let note_galley = (!note.is_empty()).then(|| {
        let mut job = egui::text::LayoutJob::simple_singleline(note.clone(), theme::regular(11.0), t.text_faint);
        job.halign = egui::Align::Center;
        job.wrap = egui::text::TextWrapping { max_width: text_width, max_rows: 1, break_anywhere: true, ..Default::default() };
        ui.fonts_mut(|f| f.layout_job(job))
    });
    let note_h = note_galley.as_ref().map_or(0.0, |g| g.size().y + 1.0);
    let top = body.center_top() + vec2(0.0, (body.height() - icon_size - icon_gap - title_h - note_h) / 2.0);
    icons::paint(ui, Rect::from_center_size(top + vec2(0.0, icon_size / 2.0), egui::Vec2::splat(icon_size)), g.icon, icon_size, hue);
    let title_pos = top + vec2(0.0, icon_size + icon_gap);
    ui.painter().galley(title_pos, title, t.text);
    if let Some(galley) = note_galley {
        elided |= galley.elided;
        ui.painter().galley(title_pos + vec2(0.0, title_h + 1.0), galley, t.text_faint);
    }
    if let Some(b) = g.badge.filter(|_| !compact && g.availability == Availability::Ready) {
        let font = theme::semibold(9.5);
        let w = widgets::text_width(ui, tl!(b), &font);
        let r = Rect::from_min_size(body.right_top() + vec2(-w - 18.0, 8.0), vec2(w + 10.0, 16.0));
        ui.painter().rect_filled(r, CornerRadius::same(4), t.badge_new);
        ui.painter().text(r.center(), Align2::CENTER_CENTER, tl!(b), font, Color32::WHITE);
    }
    let note = if note.is_empty() { label } else { format!("{label}\n{note}") };
    let resp = if elided { resp.on_hover_text(note) } else { resp };
    theme::hand(resp)
}


#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn phone_shows_three_tool_tiles_per_row() {
        assert_eq!(phone_columns(), 3);
        // Even on a narrow 320dp phone three tiles plus two gaps fit, with a usable tile width.
        let w = tile_width(320.0, phone_columns(), 4.0);
        assert!(w >= 88.0, "three-across tiles should stay finger-sized, got {w}");
        assert!(w * 3.0 + 4.0 * 2.0 <= 320.0, "three tiles plus gaps must fit the phone width");
    }

    #[test]
    fn phone_column_count_is_independent_of_width() {
        // The old code derived the count from width (clamp 2..5). The phone layout is now fixed.
        for width in [280.0, 320.0, 390.0, 480.0, 700.0] {
            assert_eq!(phone_columns(), 3, "width {width} must not change the phone column count");
        }
    }
}
