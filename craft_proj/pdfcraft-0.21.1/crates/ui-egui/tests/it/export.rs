//! Export a PDF ▸ Image and Text from the real shell (egui_kittest).

use egui_kittest::Harness;
use egui_kittest::kittest::Queryable;
use pdfcraft_ui_egui::PdfCraftApp;

const FIXTURE: &[u8] = b"%PDF-1.7
1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj
2 0 obj << /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /MediaBox [0 0 200 100] >> endobj
3 0 obj << /Type /Page /Parent 2 0 R >> endobj
4 0 obj << /Type /Page /Parent 2 0 R >> endobj
trailer << /Root 1 0 R >>
%%EOF";

fn harness(kind: &str) -> (std::path::PathBuf, Harness<'static, PdfCraftApp>) {
    let dir = std::env::temp_dir().join(format!("pdfcraft-export-ui-{}-{kind}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let d = dir.clone();
    let mut h = Harness::builder().with_size(egui::vec2(1400.0, 900.0)).build_eframe(move |_cc| {
        let mut app = PdfCraftApp::new();
        app.set_option("language", "en").unwrap();
        app.open_bytes("doc.pdf", None, FIXTURE.to_vec()).unwrap();
        app.export_dir_override = Some(d.to_string_lossy().into_owned());
        app
    });
    h.run_steps(4);
    (dir, h)
}

#[test]
fn export_dialogs_write_pages() {
    let (dir, mut h) = harness("pages");
    assert!(h.state_mut().execute("export.image"));
    h.run_steps(2);
    h.get_by_label("Export pages as images");
    h.get_by_label("Export").click();
    h.run_steps(4);
    assert!(dir.join("doc_page_1.png").exists() && dir.join("doc_page_2.png").exists());
    h.get_by_label_contains("Exported 2 images");
}

#[test]
fn export_dialogs_write_text() {
    let (dir, mut h) = harness("text");
    assert!(h.state_mut().execute("export.text"));
    h.run_steps(2);
    h.get_by_label("Export").click();
    h.run_steps(4);
    assert!(dir.join("doc.txt").exists());
}

#[test]
fn export_dialogs_write_embedded() {
    let (_dir, mut h) = harness("embedded");
    // Export all images: this document has none, and says so.
    assert!(h.state_mut().execute("export.all_images"));
    h.run_steps(2);
    h.get_by_label("Extract embedded images");
    h.get_by_label("Export").click();
    h.run_steps(4);
    h.get_by_label_contains("Exported 0 images");
}

#[test]
fn export_dialogs_write_long_image() {
    let (dir, mut h) = harness("long_image");
    assert!(h.state_mut().execute("export.long_image"));
    h.run_steps(10);
    h.get_by_label("Export long image");
    h.get_by_label("Export").click();
    h.run_steps(4);
    assert!(dir.join("doc.png").is_file(), "toast={:?} dialog={:?}", h.state().toast, h.state().dialog);
    let png = std::fs::read(dir.join("doc.png")).unwrap();
    assert_eq!(&png[16..24], &[0, 0, 2, 88, 0, 0, 2, 88]); // 600 x (300 + 300)
}
