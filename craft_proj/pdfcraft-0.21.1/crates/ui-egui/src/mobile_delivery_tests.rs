// These tests can also run directly with rustc --test, without an Android runtime.
#[path = "mobile_delivery.rs"]
mod delivery;
use delivery::{PendingFile, restored_redactions};

#[test]
fn partial_android_export_keeps_original_pages() {
    let mut pages = vec![1, 2, 3];
    let completion = || pages.retain(|page| *page == 3);
    let mut batch = PendingFile::new(vec!["page 1", "page 2"].into_iter(), completion);
    assert_eq!(batch.next(), Some("page 1"));
    // The first file reached Downloads. The next write fails (e.g. storage full).
    let first = batch.token();
    assert!(batch.acknowledge(first, true));
    assert_eq!(batch.next(), Some("page 2"));
    assert!(!batch.acknowledge(first, true), "duplicate success is stale");
    assert!(batch.acknowledge(batch.token(), false));
    if let Some(mut done) = batch.finish() { done(); }
    assert_eq!(pages, [1, 2, 3]);
}

#[test]
fn complete_android_export_commits_only_after_last_write() {
    let mut batch = PendingFile::new(vec![1, 2].into_iter(), || 42);
    assert_eq!(batch.next(), Some(1));
    assert!(batch.acknowledge(batch.token(), true));
    assert_eq!(batch.next(), Some(2));
    assert!(batch.acknowledge(batch.token(), true));
    assert_eq!(batch.next(), None);
    assert_eq!(batch.finish().unwrap()(), 42);
}

#[test]
fn undo_after_saved_redaction_preserves_original_bytes() {
    let mut original = b"redacted".to_vec();
    let mut write_original = |applied, delivered, undone, branched| {
        if !restored_redactions(applied, delivered, undone, branched) {
            original = b"secret".to_vec();
        }
    };
    write_original(0, 1, 0, false); // Undo the saved redaction.
    write_original(1, 1, 0, true); // Apply a different redaction on the undo branch.
    assert_eq!(original, b"redacted");
    assert!(!restored_redactions(1, 1, 0, false)); // Redo the original saved redaction.
}
