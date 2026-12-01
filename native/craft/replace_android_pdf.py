from pathlib import Path
root = Path('native/craft/src-pdfcraft/pdfcraft-0.18.1')
bridge = root / 'crates/ui-egui/src/android.rs'
canonical = Path('native/craft/android-pdf.rs').read_text(encoding='utf-8')
text = bridge.read_text(encoding='utf-8')
marker = '\nthread_local! {'
start = text.index(marker, text.index('pub fn blob'))
bridge.write_text(text[:start] + '\n' + canonical, encoding='utf-8')
