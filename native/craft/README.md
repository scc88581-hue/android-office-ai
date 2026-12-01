# Embedded Craft readers

The four Android readers are built from the mobile source trees under `craft_proj`.
The workspace versions and engine paths are listed in `versions.json`. Each
`crates/ui-egui/src/android.rs` implements that engine's commands for the
Android reader. The old prepare scripts describe the previous upstream releases.

## Rebuild a mobile engine

Prefer the wrapper, which does every step below plus the language-pack guard:

    python native/craft/build-mobile-engine.py pdfcraft --wasm-opt "node <binaryen>/bin/wasm-opt"

**Language packs.** `crates/ui-egui/build.rs` embeds the craft-i18n catalogs only when
`CRAFT_I18N_DIR` points at a checkout of `storytold/craft-i18n` at the commit in that engine's
`craft-i18n.rev`; unset, the build succeeds but every `tl!` falls back to English. `locale.js`
and `?lang=` still work, so the APK looks like it lost its translations when the binary never had
them — that is what commit `99f55aff` did to pdfcraft and wordcraft. The wrapper checks the
catalogs out (shallow, into `craft_proj/.craft-i18n`), builds with `CRAFT_I18N_REQUIRED=1` so a
build without them fails, and refuses to install a wasm that no longer contains a translated
string. `gridcraft` and `deckcraft` have no `craft-i18n.rev` and are English only upstream.

By hand: Rust with the wasm32-unknown-unknown target and Trunk. Set CRAFT_FONTS_DIR
to the craft-fonts directory containing fonts/manifest.txt and the licensed
LXGW font. The Android GridCraft build sets GRIDCRAFT_WEB_HANS=0 and registers the shared APK copy of LXGW before starting its renderer. A standalone GridCraft build can use GRIDCRAFT_WEB_HANS=1 to embed the face.
Run these steps for each engine in order.

1. Run `trunk build --release` inside the matching project's
   `apps/<engine>-web` directory. For PDF, retain the OCR worker and its loader.
2. From the Android project root, run
   `python native/craft/install-mobile-engine.py <engine>`, using pdfcraft,
   wordcraft, gridcraft or deckcraft.
3. Build the Android app. For a deliverable APK use
   `python scripts/build-release.py`.

## Runtime

All four mobile engines report missing display or input characters to their local WebView.
The host matches them against the Unicode cmap ranges in `assets/craft/fonts/coverage.json`.
Android retrieves the selected font and its license by filename and verifies their SHA-256
digests before caching. The font server receives filenames only.

To regenerate the coverage index and stage the corresponding public files, run
`python native/craft/build-font-coverage.py --site-dir <empty-directory>` with fontTools installed.
Serve that directory at `https://www.nibfox.com/fonts/`. Publish the fonts and license files
before the catalogs. Older mobile versions read `manifest.json` and filter its 22 original faces
by UI language. The expanded inventory is in `catalog-v2.json`. Ship an updated Android
coverage index alongside changes to font contents or coverage.

- `OfficeReaderGate` dispatches DOCX/XLSX/PPTX/PDF to `CraftReader`; EPUB/text/HTML
  continue through their existing readers. CSV import is unchanged.
- A local HTTPS host transfers the selected document directly to a same-origin
  iframe. The app blocks external WebView requests and provides no file-write API.
- Unfiltered All Files may prewarm PDF, Word, Grid and Deck sequentially. Admission uses Android available memory, low-memory/low-RAM flags and a 64-bit process; reserve max(1 GiB, total RAM / 8, system low-memory threshold * 2), then budget 256 MiB per missing engine. This is a conservative admission estimate, not a per-engine memory measurement.
- Selected categories still prewarm only their engine; a homogeneous Recently Added (last 24 hours) list can prewarm its one engine. Outside the adaptive pool, keep at most one idle session, with a 90-second timeout when no type is selected.
- When the last Activity stops, idle engines are destroyed and the currently open reader is paused and retained, including document position and unsaved edits. On foreground, reevaluate memory for speculative loading; the active reader resumes the same instance. Android may still reclaim the process itself.
- Memory pressure evicts idle sessions and suppresses speculative loading until the next foreground transition. All Files also checks available memory every 15 seconds. No extra engine is initialized while a reader owns a session. Content hashes still prevent stale restores.
- Reader controls come from each craft_proj mobile UI. The Android bar provides back, original-file save and export-copy actions. Word uses Edit/Tools/Settings, Grid uses Sheets/Tools/Settings, Deck uses Slides/All tools/Settings, and PDF uses Pages/Add comments/All tools/Settings.
- The native editing toolbar and its dialogs have been removed. Each document opens with the mobile editor controls enabled. Unsaved edits prompt before leaving. Original-file save retains fingerprint conflict checking and atomic replacement. Image insertion uses Android's file picker through WebChromeClient.
- Document tools use isolated temporary Craft sessions: Word/Grid/Deck PDF exports and PdfCraft merge, encryption/decryption, watermark, signature, page extraction/rotation, Word export, text and image rendering. Signature previews also use PdfCraft. Read-only tool requests reuse the parsed PDF within a batch. PDF-to-Word uses PdfCraft's own DOCX exporter (paragraphs and images); complex PDF layout is not guaranteed to match the original. Android still handles PNG/JPEG composition, ZIP packaging and SAF saving. CJK watermarks are supplied as text rasters; original PDF content remains unchanged/selectable.
- The Android reader is limited to 64 MiB per file. Password-protected documents
  currently fail inline and in logcat rather than showing upstream dialogs.
- The WebGL adapter requests texture dimensions within the device's actual limit
  (the Android emulator exposes 4096, below upstream's default request of 8192).
- The unused LibreOffice viewer module, runtime and build scripts have been removed. Older Android PDF helpers remain for library indexing/other existing callers; neither the main Craft reader nor document-tool execution/signature preview uses them.
- These upstream releases can still have document fidelity/format limitations;
  synthetic fixture results do not guarantee all Microsoft Office/PDF features.

## Verification

The mobile source UI handles editing and navigation. The command bridge remains for document transfer, state, tool execution and export. Older native-control test scripts below document the earlier integration and must be distinguished from mobile UI interaction tests.

scripts/test-craft-reader.cjs` checks browser boot and in-place A/B transfers.
`scripts/test-craft-switch-android.cjs` checks the actual Android Compose/WebView
cache, full-resolution canvas, A/B/A contents, and exactly one active document
per engine. It uses the debug-only `CraftBenchActivity`; release has no test entry.
ADB screenshots, not CDP screenshots, capture Android hardware-composited canvases.
Fixture inputs and test output are under ignored `native/craft/build/`.

`scripts/test-craft-native-controls.cjs` verifies bridge command dispatch, read-mode mutation refusal before/after editing, exports and PDF tools in Chromium. `scripts/test-craft-controls-android.py` drives the actual native buttons and asserts an active engine survives Home/resume without create/destroy/revalidation. The debug-only `CraftToolsBenchActivity` runs the production conversion methods through the Android message bridge and validates their results. It is absent from release builds.

Word Android insertion mode is applied by `prepare-word-insertion.py` (also invoked at the end of `prepare-android-controls.py`). It disables desktop multi-click/range gestures only in insertion mode; explicit selection mode preserves the upstream behavior. Native Save validates and atomically replaces the current document, with a source fingerprint conflict check. Export remains a separate SAF copy operation. Legacy imported documents without source-path metadata save their app-owned copy.

Word touch pinch rendering is applied by the idempotent `prepare-word-pinch.py`
(also invoked by `prepare-android-controls.py`). `word-pinch-raster.rs` retains the
previous raster scale while egui reports multiple touch contacts, keeping page and
tile cache keys stable while geometry follows the fingers. Release/cancel restores
the requested device-pixel scale immediately; normal zoom buttons, page content
invalidation and editing remain on the existing paths. Newly exposed uncached pages
can still require rendering, and the final sharp raster can still block a frame.
This does not add another WebView, page snapshot cache, or lower resting resolution.

`node scripts/test-word-pinch-android.cjs LABEL` injects 48 two-finger moves per
round through CDP into the emulator's actual WebView. `PINCH_EDIT=1`,
`PINCH_REVERSE=1` and `PINCH_CANCEL=1` exercise editing, shrinking and cancellation.
Results/screenshots and before/after DOCX exports go to `native/craft/build/`.
Compare exported ZIP entries to check content preservation. The test samples rAF
intervals, not presented GPU frames; CDP round-trip time is part of gesture duration.
On emulator-5554 with Craft-A.docx (three rounds, 2026-11-05), P95 intervals changed
from 98–108 ms to 32–40 ms, and intervals over 50 ms from 39–46 to 1–3 per round.
Initial/final stalls remain; these synthetic numbers are not phone FPS guarantees.

`prepare-mobile-pinch.py SOURCE pdf|deck|grid` applies the other mobile pinch
overlays (also called by the corresponding Android controls overlay):
- PDF holds replacement rasters for every already-visible page while two fingers
  are down, including pages not classified as slow. Release/cancel removes the
  wheel debounce so final sharp renders can start immediately. Blank pages still
  receive their first raster.
- Deck's reading canvas now accepts pinch ratios, anchors the scroll position at
  the gesture centre, and holds thumbnail raster width during the gesture. Its
  editing canvas similarly holds raster dimensions while screen geometry changes.
- Grid uses a fractional touch zoom accumulator and immediate integer percentage
  updates instead of wheel notches and their animated glide. Wheel behavior is
  unchanged; normal vector cell painting remains sharp.

Build Grid with `READER_CJK_FONT` pointing at the pinned open font
`CRAFT_FONTS_DIR/fonts/lxgw-wenkai-lite/LXGWWenKaiLite-Regular.ttf`.
Pass the separate Grid source checkout as the optional second source argument to
`package-assets.py` to package all four rebuilt engines.
`PINCH_EXT=pdf|pptx|xlsx node scripts/test-craft-pinch-android.cjs LABEL` runs the
same emulator gesture test; edit/reverse/cancel switches match the Word test.
`verify-pinch-document.py` compares PDF bytes or every OOXML part, excluding only
spreadsheet view settings which legitimately store zoom and selection.

Emulator results (Craft-A fixtures, 2026-11-05): PDF P95 rAF intervals changed
from 79–86 ms to 30–54 ms. Grid now ends the 2.33x/0.43x distance gestures at
233%/43% (previous wheel logic overshot the enlargement to 400%); its final
enlargement test had P95 25–36 ms. These Grid runs cover different final zooms,
so their raw timings are not a controlled raster-performance comparison. Deck
reading previously ignored pinch entirely, so its old frame timings are not a
meaningful performance baseline. Reading enlargement and editing shrink/cancel
were exercised for all three engines; exported document contents remained equal.
Deck suppresses object-pointer actions through a pinch and the remaining touch
release so zoom cannot drag shapes. Resting screenshots were inspected, and all
four engines passed native-command/read-edit/save-export browser regression.

### Word read-only touch selection

The reader command allowlist must include `caret.set`: hit testing uses it to move the anchor before selecting a word and to extend a drag. Blocking it left the selection at the previous caret even though `select.word` was allowed. The idempotent `prepare-word-insertion.py` overlay now allows this selection-only command; mutation commands remain blocked.

The mobile interaction is now applied by `prepare-mobile-selection.py` after the
insertion/pinch overlays. A stationary 450 ms press selects a word in reading
mode. Two 48-point hit targets surround the visible endpoint handles. A handle
drag captures the opposite document position once, including when crossing it;
hit testing follows the current layout/zoom. Movement cancels pending long press,
multi-touch cancels selection dragging, and dragging outside handles pans the
reading canvas. Selection-only operations do not change document content.
The native toolbar follows the engine's long-press selection notification.

Regression: `node scripts/test-word-mobile-selection.cjs` generates a synthetic
DOCX and drives real touch events through the packaged WASM in Chromium. It checks
long press, right-then-left extension, cross-line and crossed endpoints, zoom,
touch cancellation, visible handles and unchanged exported bytes. Requires
Python `python-docx` and the existing Playwright/Chrome setup. The older
`test-word-selection-android.cjs` describes the superseded desktop drag gesture;
it is not verification of the new mobile interaction. Physical-device gesture
verification is still required when ADB is connected.

## Mobile UI replacement verification — 2026-11-18

Release 1.0.241 (243) uses the four craft_proj mobile interfaces directly.
Removed CraftEditingTools.kt and the former Compose reading/editing menus.
Removed the Android-only bare-canvas UI branches in the four mobile sources.
The host retains back, conflict-checked original save, export-copy, document
identity and reading-position persistence. WebChromeClient forwards image
selection to Android and cancels pending callbacks when the reader is disposed.

Verified on the visible API 35 emulator:
- DOCX mobile Edit input saved to word/document.xml.
- XLSX mobile formula-bar input saved to the workbook.
- PPTX mobile Duplicate action saved a fourth slide.
- PDF mobile sticky-note input saved an annotation containing the entered text.
- Release APK opened all four files from the normal Folders entry point.
- Release DOCX Pictures action opened Android's photo picker, inserted an image
  and saved an additional word/media entry in the original file.
- CraftMemoryPolicyTest, OfficeDocumentCheckTest and OfficeRoundTripTest passed
  all 10 cases. APK contains one engine WASM for each suite plus the PDF OCR worker.

ADB exposed only emulator-5554 during this verification. Physical-device checks
and exhaustive validation of upstream editing commands remain outside these results.

## Compact Office controls — 2026-11-18

WordCraft, GridCraft and DeckCraft mobile.rs now use compact bottom navigation
and resizable bottom sheets. The document remains visible above Tools, Settings,
Sheets or Slides. Each sheet has a close action, independent scrolling, rounded
corners and theme-aware colors. Tool actions use two-column icon-and-label buttons with 54-point touch targets.
DeckCraft's slide navigation and presentation actions also live at the bottom.
The source patches are in each mobile.rs so later upstream upgrades can reapply
these layout changes without changing document command or save semantics.

Compact control verification includes the Word phone tools/settings test, the
Grid workbook tools/sheets/settings test, and Deck's bottom-navigation bounds
and sheet-close test plus its swipe-direction test (4 passing tests).
Deck notices now wrap to the phone width above its bottom controls, and each
panel keeps its own scroll position. Light and dark mobile sheets were inspected
on the emulator; release installation preserves application data.

The compact button refinement reuses each engine's existing icon artwork, groups
Deck tools by Slides/Insert/Text/Arrange/Editing, and puts Word/Grid theme choices
in horizontal rows. Tool names remain accessible button labels and wrap within
their column. Close controls have a larger glyph inside the existing touch target.

## WordCraft mobile range selection — 2026-11-18

The interaction lives in craft_proj/wordcraft-0.18.1/crates/ui-egui/src/canvas/
mobile_selection.rs. Long press selects a word after 450 ms. Continuing the same
finger drag extends the range. Each 48-point handle hit target anchors the other
document position throughout a drag, including crossed endpoints. Coordinates
come from the engine's caret layout and page scale. Existing edge scrolling is
reused. Normal swipes retain document scrolling, and canceled or multi-touch
input releases gesture ownership. Gesture state is isolated by document and
viewport and cleared when leaving the mobile layout.

The phone uses its bottom tools for formatting. Opening that sheet disables
background pointer/focus handling without replacing the engine selection.
Formatting actions keep the sheet open for consecutive bold/italic operations.
The desktop floating mini-toolbar is suppressed for phone touch input.
Android continues to own document loading, saving and its outer navigation.

Run node scripts/test-word-phone-selection.cjs after building the WordCraft web
project. The test serves the source tree's dist/web directly, before assets are
installed into Android. Real touch events cover long press, both handles,
cross-line/crossed-endpoint ranges, hold-and-drag, ordinary scrolling,
cancellation, multi-touch, zoom, viewport resizing, tool retention and formatting.
The exported DOCX is checked for unchanged text and bold/italic only on selected
characters, and is opened again. The existing native mobile UI test also passes.

Emulator verification (APK 1.0.246, versionCode 248): opened the synthetic DOCX
through the normal file list, long-pressed BRAVO, dragged both handles to select
ALPHA BRAVO CHARLIE and DELTA ECHO across paragraphs, then applied bold and italic
from the bottom tools without losing selection. Saved back to the original file;
python-docx verified unchanged paragraph text and formatting only on the selected
characters. Returned to the file list and reopened the saved document successfully.
No obsolete project APKs were present in the emulator Download directory.

## Conversation Word tools — 2026-11-18

Word generation and editing use the same WordCraft engine as the reader, in a
separate temporary `CraftTools` session. Engine operations live in
`craft_proj/wordcraft-0.18.1/crates/engine/src/document_tools.rs`; Android's
same-origin host bridge exposes only `aiDocument` and `aiExport` for this flow.
The model cannot execute arbitrary engine commands, access paths, or overwrite
an attachment. Body paragraphs and table cells are read in bounded pages with
engine path IDs. Replacements require matching original text. Each mutation
restores the document on error. Embedded-object paragraphs cannot be replaced.

`net/WordChat.kt` uses the existing OpenAI/Anthropic configuration and tool-call
transport. It supports paragraph generation, headings, bold/italic, paragraph or
table-cell replacement, and table insertion. A task is limited to 24 steps and
8 minutes, is cancellable, and exports only after reading back a changed draft.
Providers without function calling retain ordinary chat. Browser automation and
provider web search continue using their separate tool flows.

`ChatWordFiles` stores uniquely named durable DOCX copies and session metadata
under the private `chat-word-files` directory. The web conversation stores an
opaque result ID in its message, renders a file card, and can reference the last
result for a follow-up edit in the same conversation. Opening a card uses the
existing importer and WordCraft reader; no external app is required. A new
attachment replaces the prior working-document context.

Regression commands: native `cargo test -p wordcraft-engine --lib
 document_tools::tests`, browser `node scripts/test-word-ai.cjs`, and chat
`npm run type` / `npm run build`. Browser export checks include unchanged source,
unchanged unrelated paragraphs, correct heading/bold formatting and real table
cells in the exported DOCX.

Live emulator acceptance used the existing Qwen-compatible endpoint with qwen-plus.
Generated a Word document with heading/body/table, opened its conversation card,
then changed a paragraph and table cell in a new copy. DOCX inspection confirmed
correct bold formatting and a byte-identical original. A separate uploaded DOCX
kept its title, italic appendix, table and image bytes after a targeted edit.
Stopping an active task produced no output file and destroyed the temporary engine.
Cards reopened after a process restart. Ordinary questions about the latest copy
returned a streamed answer without editing. Routing now classifies only the latest
user request before exposing mutation tools, so canceled historical requests are
not treated as pending work. Final installed emulator release: 1.0.250 (252).
