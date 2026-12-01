use super::lay;
use crate::{Placed, StoryRef};
use wordcraft_doc::props::HeightRule;
use wordcraft_doc::{Block, Document, Paragraph, Path, Table, para_block};

/// When consecutive leading `tblHeader` rows alone exceed the page body height (3 x 230 pt =
/// ~691.5 pt > 648 pt Letter body), Word does not repeat them on continuation pages. Without this
/// guard, repeating the oversized header block pushes every body row off the page bottom and spins
/// one page per body row.
#[test]
fn oversized_table_header_block_does_not_repeat_on_continuation_pages() {
    let mut doc = Document::new();
    let mut t = Table::new(12, 1, 468.0);
    for (ri, row) in t.rows.iter_mut().enumerate() {
        row.props.header = ri < 3;
        row.props.height = Some(if ri < 3 { 230.0 } else { 80.0 });
        row.props.height_rule = HeightRule::AtLeast;
        row.cells[0].blocks = vec![para_block(Paragraph::with_text(&format!("Row {ri}"), Default::default()))];
    }
    doc.insert_block(StoryRef::Body, &Path::top(0), Block::Table(t)).unwrap();

    let laid = lay(&doc);
    assert!(laid.pages.len() <= 4, "oversized header block inflated page count to {}", laid.pages.len());

    // Header row 0 must appear exactly once, never repeated on continuation pages.
    let row0_count = laid.pages.iter().flat_map(|p| &p.items).filter(|it| matches!(it, Placed::Cell { row: 0, cell: 0, .. })).count();
    assert_eq!(row0_count, 1, "oversized header row repeated {row0_count} times");

    // Every body row (3..12) must be placed within its page bounds (never pushed off the bottom).
    for body_row in 3..12 {
        let placed = laid.pages.iter().find_map(|p| {
            p.items.iter().find_map(|it| match it {
                Placed::Cell { row, cell: 0, rect, .. } if *row == body_row => Some((rect.y, rect.bottom(), p.body.bottom())),
                _ => None,
            })
        });
        let (y, bottom, page_bottom) = placed.expect("body row must be placed");
        assert!(y < page_bottom && bottom <= page_bottom + 0.5, "body row {body_row} placed off-page: y={y}..{bottom} vs page_bottom={page_bottom}");
    }
}

/// Normal-sized repeated table header rows (fitting comfortably with body rows below them)
/// continue to repeat on continuation pages.
#[test]
fn fitting_table_header_block_still_repeats_on_continuation_pages() {
    let mut doc = Document::new();
    let mut t = Table::new(12, 1, 468.0);
    for (ri, row) in t.rows.iter_mut().enumerate() {
        row.props.header = ri == 0;
        row.props.height = Some(if ri == 0 { 40.0 } else { 80.0 });
        row.props.height_rule = HeightRule::AtLeast;
        row.cells[0].blocks = vec![para_block(Paragraph::with_text(&format!("Row {ri}"), Default::default()))];
    }
    doc.insert_block(StoryRef::Body, &Path::top(0), Block::Table(t)).unwrap();

    let laid = lay(&doc);
    assert!(laid.pages.len() >= 2, "table should span at least two pages");
    let row0_count = laid.pages.iter().flat_map(|p| &p.items).filter(|it| matches!(it, Placed::Cell { row: 0, cell: 0, .. })).count();
    assert_eq!(row0_count, laid.pages.len(), "fitting header row should repeat on every page");
}
