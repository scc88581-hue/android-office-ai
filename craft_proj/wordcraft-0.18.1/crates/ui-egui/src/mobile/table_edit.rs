use crate::WordApp;
use egui::{Button, Ui};
use serde_json::json;
use wordcraft_doc::{Block, Blocks, Path, Pos, Table, props::VMerge};

fn zoom_key(app: &WordApp, ctx: &egui::Context) -> egui::Id {
    super::tab_key(app.session.document_id(), ctx).with("cell-edit-zoom")
}

pub(super) fn leave(app: &mut WordApp, ctx: &egui::Context) {
    let key = zoom_key(app, ctx);
    if let Some(zoom) = ctx.data_mut(|d| d.remove_temp::<f32>(key))
        && app.session.view.fit.is_empty() && (app.session.view.zoom - zoom).abs() < 0.001
    {
        let _ = app.run("view.zoom", json!({"value":"pageWidth"}));
        app.canvas.scroll_to_caret = true;
    }
}

// Follow physical cells, skipping the invisible continuation rows of vertical merges.
// Navigation ends at the table boundary; the keyboard Tab command would append a row.
fn adjacent(table: &Table, mut row: usize, col: usize, forward: bool) -> Option<(usize, usize)> {
    let mut from = if forward { col + 1 } else { col };
    loop {
        let cells = &table.rows.get(row)?.cells;
        let visible = |i: &usize| cells[*i].props.vmerge != VMerge::Continue && !cells[*i].blocks.is_empty();
        let found = if forward {
            (from..cells.len()).find(visible)
        } else {
            (0..from.min(cells.len())).rev().find(visible)
        };
        if let Some(i) = found { return Some((row, i)); }
        row = if forward { row + 1 } else { row.checked_sub(1)? };
        from = if forward { 0 } else { usize::MAX };
    }
}

// Imported cells may start with another table. Resolve a real paragraph in that cell
// instead of clamping a guessed path, which can land in the preceding cell.
fn first_paragraph(blocks: &Blocks, prefix: &mut Vec<u32>) -> Option<Path> {
    for (block, item) in blocks.iter().enumerate() {
        prefix.push(block as u32);
        match item.as_ref() {
            Block::Para(_) => return Some(Path(prefix.clone())),
            Block::Table(table) => {
                for (r, row) in table.rows.iter().enumerate() {
                    for (c, cell) in row.cells.iter().enumerate().filter(|(_, c)| c.props.vmerge != VMerge::Continue) {
                        prefix.extend([r as u32, c as u32]);
                        if let Some(path) = first_paragraph(&cell.blocks, prefix) { return Some(path); }
                        prefix.truncate(prefix.len() - 2);
                    }
                }
            }
        }
        prefix.pop();
    }
    None
}

pub(super) fn bar(app: &mut WordApp, ui: &mut Ui) {
    let focus = &app.session.sel.focus;
    let Some((path, row, col)) = focus.path.cell() else { return };
    let Some(table) = app.session.doc.table(focus.story, &path) else { return };
    let prev = adjacent(table, row, col, false);
    let next = adjacent(table, row, col, true);
    let composing = !app.canvas.ime_preedit.is_empty();
    let fitted = app.session.view.fit == "pageWidth";
    let size_key = super::tab_key(app.session.document_id(), ui.ctx()).with("cell-editor-height");
    let height = ui.ctx().content_rect().height().round() as i32;
    if ui.data(|d| d.get_temp::<i32>(size_key)) != Some(height) {
        app.canvas.scroll_to_caret = true;
        ui.data_mut(|d| d.insert_temp(size_key, height));
    }
    let mut go = None;
    let mut zoom = false;
    egui::Panel::bottom("word-phone-cell-controls").resizable(false).show(ui, |ui| {
        ui.horizontal(|ui| {
            let width = super::column(ui, 3);
            let button = |ui: &mut Ui, label: &str, enabled: bool| {
                ui.add_enabled_ui(enabled, |ui| ui.add_sized([width,44.], Button::new(tl!(label)).wrap())).inner.clicked()
            };
            if button(ui, "Previous cell", !composing && prev.is_some()) { go = prev; }
            zoom = button(ui, if fitted { "Zoom to edit" } else { "Fit page width" }, true);
            if button(ui, "Next cell", !composing && next.is_some()) { go = next; }
        });
    });
    if let Some((r,c)) = go {
        let mut prefix = path.0;
        prefix.extend([r as u32, c as u32]);
        if let Some(path) = first_paragraph(&table.rows[r].cells[c].blocks, &mut prefix) {
            let pos = Pos::new(focus.story, path, 0);
            let _ = app.run("caret.set", json!({"pos":pos}));
        }
    } else if zoom {
        let value = if fitted {
            json!((app.session.view.zoom * 200.).clamp(125.,500.).round())
        } else {
            json!("pageWidth")
        };
        if app.run("view.zoom", json!({"value":value})).is_ok() {
            let key = zoom_key(app, ui.ctx());
            ui.data_mut(|d| {
                if fitted { d.insert_temp(key, app.session.view.zoom); } else { d.remove::<f32>(key); }
            });
        }
    } else {
        return;
    }
    app.canvas.reveal_editing_cell();
    if let Some((id, _)) = app.canvas.widget_id {
        ui.memory_mut(|m| m.request_focus(id));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use egui_kittest::kittest::{NodeT, Queryable};
    use std::sync::Arc;
    use wordcraft_doc::{Document, StoryRef, para_block, Paragraph};

    #[test]
    fn phone_cell_buttons_follow_merges_and_do_not_write_to_the_document() {
        let mut table = Table::new(2, 2, 400.);
        table.rows[0].cells[0].props.vmerge = VMerge::Restart;
        table.rows[1].cells[0].props.vmerge = VMerge::Continue;
        let mut doc = Document::new();
        doc.body = vec![Arc::new(Block::Table(table)), para_block(Paragraph::new())];
        let body = doc.body.clone();
        let mut session = wordcraft_engine::Session::new(doc);
        let start = Pos::new(StoryRef::Body, Path(vec![0,0,0,0]), 0);
        session.run("caret.set", &json!({"pos":start})).unwrap();
        session.run("view.zoom", &json!({"value":"pageWidth"})).unwrap();
        let app = WordApp::new(session, crate::Services {host_save:Some(Box::new(|_,_,_|Ok(()))),..Default::default()});
        let mut h = egui_kittest::Harness::builder().with_size(egui::vec2(320.,640.)).build_ui_state(
            |ui, app| { app.logic(ui.ctx()); app.ui(ui); }, app
        );
        h.run_steps(4);
        assert!(h.get_by_label("Previous cell").accesskit_node().is_disabled());
        assert!(h.get_by_label("Next cell").rect().height() >= 44.);
        h.get_by_label("Zoom to edit").click();
        h.run_steps(3);
        assert!(h.state().session.view.zoom >= 1.25);
        assert_eq!(h.state().session.sel.focus, start);
        h.set_size(egui::vec2(320.,335.)); // Visible viewport while the Android keyboard is open.
        h.run_steps(3);
        assert!(h.get_by_label("Next cell").rect().bottom() <= 335.);
        for expected in [[0,0,1,0], [0,1,1,0]] {
            h.get_by_label("Next cell").click();
            h.run_steps(3);
            assert_eq!(h.state().session.sel.focus.path.0, expected);
        }
        assert!(h.get_by_label("Next cell").accesskit_node().is_disabled());
        h.get_by_label("Previous cell").click();
        h.run_steps(3);
        assert_eq!(h.state().session.sel.focus.path.0, [0,0,1,0]);
        h.get_by_label("Fit page width").click();
        h.run_steps(3);
        assert_eq!(h.state().session.view.fit, "pageWidth");
        h.get_by_label("Zoom to edit").click();
        h.run_steps(25);
        let (caret, height) = crate::canvas::caret_screen(h.state_mut()).unwrap();
        let viewport = h.state().canvas.viewport.unwrap();
        assert!(viewport.contains(caret) && caret.y + height <= viewport.bottom(),
            "zooming on the right-hand cell must leave its caret visible above the keyboard: {caret:?} in {viewport:?}");
        h.state_mut().run("caret.set", json!({"pos":Pos::body(1,0)})).unwrap();
        h.run_steps(3);
        assert!(h.query_by_label("Next cell").is_none());
        assert_eq!(h.state().session.view.fit, "pageWidth");
        assert_eq!(h.state().session.doc.body, body);
        assert!(!h.state().session.dirty);
    }
}
