# Offline text editor

TXT and Markdown use the MIT-licensed CodeMirror 6 editor, bundled locally (no CDN).
Run `npm ci && npm run build` here to reproduce `app/src/main/assets/text-editor`.
The lockfile pins dependencies; the build copies their full notices to `LICENSES.txt`.

Android retains the existing file save/import pipeline. Editing is limited to 8 MiB
source files, uses the reader's encoding detection, and saves UTF-8 through AtomicFile.
Markdown is edited as source with syntax highlighting, undo/redo and search/replace;
the existing reader remains the preview. Unsaved changes require confirmation on exit.

Run `node scripts/test-text-editor.cjs` from the repository root for browser coverage.
The debug-only TextEditorBenchActivity exercises the production screen and save path
with synthetic fixtures on Android; it is excluded from release.

Markdown source editing uses CodeMirror 6; the in-editor styled preview uses markdown-it 15.0.3 (HTML disabled, offline, no external resources). Switching preview preserves the source and undo stack. The existing reading/translation pipeline still uses MarkdownDocumentConverter.
