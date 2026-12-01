# PDFCraft Android patch record

## 2026-11-22 — Chinese edit roundtrip and pending-change review

- Reproduced a shipped-engine failure: Chinese AddText succeeded, but HeaderFooter rejected 中
  with the Western-European-only error. `MarkText` now prepares CJK Type 3 glyphs alongside Thai
  shaping, measures them for alignment, and installs collision-free resources for page marks.
- Mixed Arabic/Thai/Hebrew and Chinese page text now draws the same fallback glyphs that the
  coverage check accepts. Previously the Latin piece was still encoded as WinAnsi (`?`).
- Additional Hans fonts are considered for CJK text, without taking over existing Cyrillic
  replacement faces. Tests requiring an unsupported character now use an unassigned code point,
  not ordinary Japanese/Chinese that the Android font input supports.
- Save reply metadata is parsed independently of JSON key order; `ok` may follow base64. Save,
  copy and pushed export consume temporary files through streams. Small render replies retain
  the byte-array API. The transport still has a bounded base64 accumulator; this is not a claim
  of constant-memory WASM serialization.
- `scripts/tests/pdf-cjk-roundtrip.cjs` generates its own PDF, uses the installed WASM assets at
  phone viewport size, replaces existing Latin with Chinese, adds multiline and mixed text,
  writes a Chinese header, saves, reopens and verifies extracted text. No user document is used.
- Native regressions: `CRAFT_FONTS_DIR=<checkout> cargo test -p pdfcraft-edit --lib`.
  Rebuild with `python native/craft/build-mobile-engine.py pdfcraft --no-opt`; validate the
  installed bundle with `node scripts/tests/pdf-cjk-roundtrip.cjs`.


## 2026-11-20 (keyboard) — the page keeps its size, only the typing box moves

A phone keyboard used to resize the WebView (`windowSoftInputMode="adjustResize"` plus
`Modifier.imePadding()`), so the engine re-fitted the page under the reader's eyes: text reflowed
and re-scaled mid-sentence the moment a box was tapped.

`CraftReader` now keeps the page's height for PDFs only:

- a `DisposableEffect` sets the window to `SOFT_INPUT_ADJUST_NOTHING` while a PDF is open and
  restores the previous mode on leave;
- the reader's `Box` drops `imePadding()` for PDFs (other engines keep it);
- `WindowInsets.ime` is read each frame and sent as
  `command("ime", {"height": cssPx})` — physical pixels over the display density, which is the
  unit egui's points use inside the WebView.

The engine stores that height in `ctx.data` (`android.rs`, action `ime`) and `canvas.rs` gained
`keep_typing_above_the_keyboard`: inside the page `ScrollArea`, when the focused widget is a box on
the page (`edit_text_ui::input_id` or `content_ui::input_id`) and its rect would fall under the
keyboard, the view scrolls just enough to bring it above (12 pt of air). A box already clear of the
keyboard — typing in the top half of a page — moves nothing, and panel fields (search, form
entries) never scroll the pages, since they are not page boxes.

## 2026-11-20 (fonts) — writing Chinese into a PDF needs a face that has it

Inserting or editing text outside WinAnsi failed with "the paragraph's font has no glyph for 可
(U+53EF) and this build has no fallback font for it". The engine was right: `pdfcraft-fonts`
embeds its faces only from `CRAFT_FONTS_DIR`, unset in every build here, so `CRAFT_FONTS` held
nothing but the bundled Inter and every CJK character was refused. Upstream's web payload is no
help either — its allowlist carries only the Japanese faces, and BIZ UDPGothic covers 16 of 29
everyday Simplified characters ("这", "们", "说", "时", "书" all missing).

`build-mobile-engine.py` now prepares the font input before building (`checkout_fonts`):

- `native/craft/fonts/NotoSansCJKsc-Subset.otf` — Noto Sans CJK SC Regular subset to GBK + Big5 +
  kana + CJK punctuation, 21 944 characters, 5.1 MB, OFL-1.1 (see `fonts/ATTRIBUTION.txt` in
  craft-fonts for the upstream credits).
- The subset is copied into the checkout and declared in `fonts/manifest.txt` as
  `Craft CJK Subset | Regular | … | Jpan,Hans,Hant,Latn`.
- Two idempotent edits to the engine, reapplied after every fresh craft-fonts checkout:
  `cjk_scripts.rs` lists the family in `WHOLE_CJK_FAMILIES` (the 4 MiB cap for other CJK faces
  exists for Cloudflare's 25 MiB per-file limit and would drop a 5 MB face), and `build.rs` adds
  the family to the wasm allowlist — upstream deliberately ships no Simplified face on the web.
- `CRAFT_FONTS_DIR` is set for the build, and a missing checkout is fatal for pdfcraft: without it
  the APK ships a reader that cannot write Chinese at all.
- `verify_fonts` refuses to finish when the installed wasm has no `Craft CJK Subset` string (the
  face is `include_bytes!` data, so its family name is in the binary).

The label is `Jpan` as well as `Hans`/`Hant` on purpose: `document_faces` collects CJK fallbacks by
the `Jpan` tag, so the subset takes part in the same fallback chain as the Japanese faces without
touching the engine's selection code. It sits after BIZ UDPGothic there, and `fallback_face` moves
on to it whenever BIZ cannot draw a character.

## 2026-11-20 (latest) — editing a scan needs the OCR models beside the page

Editing text on a scanned page makes the engine fetch `models/text-detection.onnx` and
`models/text-recognition.onnx` (about 12 MB), relative to `engine/index.html`. Our packaging
never shipped that directory: `cargo xtask models` fetches it into `assets/models/`, and only
Trunk copies it next to the page, while `build-mobile-engine.py` assembles wasm-bindgen output by
hand. So the fetch was a 404 on every device.

The 404 was not the visible bug. `CraftSession.onReceivedError` treated *any* failed subresource
as fatal, so a missing model became "Could not read the file. Check that it still exists and is
accessible" — a file that opens and renders perfectly, called unreadable the moment the reader
touches Edit. Both halves are fixed:

- `build-mobile-engine.py` gained `ship_models()`: it copies `assets/models/` (or the models
  already installed) into `dist/web/models/`, so a rebuild keeps them and a build without them
  says so instead of silently shipping a reader that cannot read scans.
- The models are now installed in `app/src/main/assets/craft/pdfcraft/engine/models/` with
  `ATTRIBUTION.txt` and a `.LICENCE.txt` each (CC-BY-SA-4.0, ocrs-models by Robert Knight).
- `CraftSession.onReceivedError` fails the session only for the main frame, `/document/` (the
  file itself), `index.html`, `*-web-*` (the engine), `host.js`, `locale.js` and
  `shared-fonts.js`. A model, a font or a snippet that does not arrive is logged as
  `Optional resource failed` and left to the feature that wanted it, which reports its own
  absence.

## 2026-11-20 (later) — the page follows the app, not the book

The first cut of the patch above keyed the page off `ReadingStyle.theme`, the setting the *EPUB*
style panel writes. A document has no such panel, so a reader who had once chosen night paper for
a novel opened a PDF on `#202020` while the app itself was light, with no way to say otherwise.

The paper now comes from `PdfPaper` (`data/prefs/AppAppearance.kt`):

- `FOLLOW_APP` (default) resolves through `AppAppearance`: Light → `ReaderTheme.WHITE`,
  Dark → `ReaderTheme.DARK`, System → the device's night mode.
- `WHITE` / `PAPER` / `DARK` override it for every document.

`CraftReader` builds `pdfStyle = readingStyle.copy(theme = …, brightness = 1f, textColor = THEME)`
— the novel's dimming and ink presets never tint a document — and sends `theme` + `readingColors`
from that style. A moon/sun button in the bar opens the page-theme sheet, so the choice does not
depend on a setting the reader cannot see.

## 2026-11-20 — the reader's theme, not the device's

A PDF is read in the theme the app's reader settings hold, and the engine's own chrome now follows
the same choice instead of the device. Two bridge changes in `crates/ui-egui/src/android.rs`:

- `theme` with `kind: light | dark` calls `set_theme_preference`, pinning the engine's
  Light/Dark theme for the open document. The bottom mode bar, the toolbars, the dialogs and the
  pasteboard behind the pages all read that one setting; leaving it on `System` made them follow
  the phone even when the reader asked for night paper.
- `readingColors` now also sets the app-wide colours (`PdfCraftApp::set_reading_colors`) before
  applying them to the open document, so a document the engine reopens or reloads keeps the
  reader's paper instead of falling back to the engine's own `Off` preference.

The Android side sends both from `CraftReader`'s reader-style effect and draws its own bar, sheets
and dialogs from the same `ReaderColors` pair, so the screen shows one theme from the status bar
down to the page.

## 2026-11-20 — phone dialog size and action row

Every dialog is one shared modal (`crates/ui-egui/src/widgets.rs`): `show_modal` /
`show_modal_sized` for the prompts and the AI panel, and `show_modal_pinned` for the document
dialogs, which draws its contents in a scroll area and its action row (`action_row`) outside it, so
a card taller than a phone screen scrolls while its buttons stay at the bottom edge. All 58
`Dialog` variants, the five prompts and the AI panel get the change from those two places; the
rows themselves were `with_layout(right_to_left)` at each call site and now call
`widgets::action_row`, which keeps the desktop window's bottom-right row and centres it on a
narrow screen (measured in an invisible pass, then drawn on that width).

- `dialog_min_inner_height`: a phone's card is at least a third of the screen tall.
- `dialog_bottom_gap`: the room a card's minimum height leaves goes above the action row, so the
  row sits on the card's bottom edge instead of under the last field.
- The PDF Optimizer and its Space Audit drew their own OK/Cancel rows; those are now the dialog
  footer (`dialogs::dialog_footer`), which is what pins them. The optimizer's "Audit space usage…"
  button moved there with them.

Rebuild and asset replacement are unchanged (see the adjacent README): `cargo build --release
--target wasm32-unknown-unknown -p pdfcraft-web`, `wasm-bindgen --target web`, `wasm-opt -Oz`,
then `python native/craft/install-mobile-engine.py pdfcraft`. The bundle was cut with
`wasm-opt -Oz --strip-debug --strip-producers` from binaryen 132, which reproduces the shipped
47 MB `_bg.wasm`; without it the file is 59 MB.

## 2026-11-18 — mobile suite migration

The active Android PDF build now comes from `craft_proj/pdfcraft-0.21.1`.
Its UI crate contains the Android command bridge, read/edit mode gate,
document binding for save, reading colors and 2-point inter-page gap.
Edit mode uses the compact mobile tools. Android owns file selection,
overwrite checks and copy export. Build and asset replacement instructions
are in the adjacent README. The 0.18.1 notes below describe the older build.

## 2026-11-17 — reading colors bridge

- Upstream source used by the app: PdfCraft 0.18.1, kept under `src-pdfcraft/pdfcraft-0.18.1` for future rebases.
- `ReadingColors` is re-exported by the engine crate so the Android bridge can parse the same color model as the desktop UI.
- The Android/WebView bridge adds the `readingColors` command. It accepts `mode`, `text`, `background`, `only_black`, and `line_art`, then calls `Session::set_reading_colors`.
- After applying colors, the active view calls `invalidate_content()` before repainting. This drops cached rasters for every page, so pages loaded later cannot retain the previous light palette.
- PDF image paints are not recolored by the PdfCraft reading-color renderer. The regression fixture keeps its white thumbnail and blue line while text and page background become dark.
- Kotlin `CraftReader` sends the app's current `ReadingStyle` to the bridge whenever the PDF session opens or the style changes.

## Reapply after an upstream update

1. Re-export `ReadingColors` from the engine crate if the type is no longer public.
2. Reapply the `readingColors` branch in `crates/ui-egui/src/android.rs` and retain `invalidate_content()` before the current page repaint.
3. Rebuild the WebAssembly bundle with Trunk and copy `dist/web` to `app/src/main/assets/craft/pdfcraft/engine`.
4. Run the browser bridge test and the emulator PDF test before creating a release build.

## 2026-11-17 — reader edge and system-navigation handling

- The PDF WebView background now follows the resolved reading background before the color command runs. This covers the canvas/page edge strips in dark mode.
- EPUB reader chrome and fullscreen are tracked separately. A reading-area tap remains the only fullscreen toggle. System back first dismisses visible app chrome while keeping system bars visible, then exits the reader on the next press.
- The EPUB root no longer applies a second safe-drawing inset around the command bar. `Tools123CommandBar` owns the navigation-bar inset and paints its surface through the three-button navigation area.
- PDF/Office reader controls now use the same inset-aware command bar instead of a raw `Row`, preventing three-button navigation controls from covering actions.

## 2026-11-17 — dark inter-page gap

- PdfCraft now paints the scroll viewport before drawing pages with a derived gap color. Dark reading surfaces use a deeper tone (`0.68` gamma multiplier) and light surfaces use a slightly darker tone (`0.93`), so page separation remains visible without a white strip.
- The gap is drawn at canvas level, while the page raster and embedded images keep their own colors.

## 2026-11-17 — compact page separator

- Reduced the continuous-scroll page gap from 14dp to 6dp.
- Dark mode disables the upstream page-edge shadow because it produced a second lighter strip beside the separator. The page gap remains a single derived dark tone.

## 2026-11-17 — narrow separator and no white stale raster

- Reduced the continuous-scroll page gap from 6dp to 3dp.
- The canvas fallback paper color now follows PdfCraft's active light/dark pasteboard instead of defaulting to white while the host reading-color command is arriving.
- Stale rasters are no longer painted during a reading-color refresh. The page surface stays on the current paper color until the new raster is ready, preventing a white flash during page turns and theme changes.

## 2026-11-17 — 2dp separator during scrolling

- In `draw_pages` fill `ui.clip_rect()` in screen coordinates. The `show_viewport` callback supplies a content-relative rectangle whose origin moves as pages scroll.
- Use opaque RGB. For dark paper raise each channel by 16 (paper #202020 gives separator #303030). Disable the outer page stroke and viewport fades on dark paper. Set the layout GAP to 2 logical points.
- Regression check: open Reader-Scroll-60.pdf, scroll forward and backward beyond the first viewport and sample horizontal bands during motion as well as at rest.


## 2026-11-22 — Shared keyboard geometry and transient page thumb

- All four Android Craft readers keep their viewport size while the IME is visible.
  `CraftReader` debounces inset animation; `craft/host.js` pans the engine stage
  only when its native input caret would be obscured. The outer menu button is
  anchored to the reader and hidden under IME, so it cannot float above the other tools.
- Embedded engines skip their standalone `mobile_ime` handler when their iframe
  carries `data-native-ime`. Standalone browser builds keep the existing handler.
  Keep this marker/handler contract when updating any of the four upstream engines.
- PDF added-text and paragraph-editor carets use the actual temporary editor fill
  or reading-paper colour, with a 2-point stroke. Transparent text backgrounds must
  not assume white paper in dark mode.
- The PDF page thumb is activated by scroll-position changes; it expires after
  three idle seconds and stays active while being dragged. Hidden thumbs do not
  retain an invisible touch target.
- Regression: `node scripts/tests/craft-keyboard.cjs` covers all four stage types,
  repeated IME updates, returning to a visible caret and keyboard dismissal.

- Validation for this change: four shared-host keyboard geometry cases; nine Android
  Craft unit tests; real WASM Chinese edit/header/save/reopen; mobile-sized Chrome
  host screenshots show page 2 thumb while scrolling and no thumb after 3.4 seconds
  idle. The real host iframe retains its height on IME updates and restores the menu
  when IME closes. Physical keyboard interaction is left to the user as requested.

### PDF keyboard visibility on Android

While the PDF reader is active, AppNav leaves its canvas at the original height.
CraftReader sends the portion of the WebView covered by the keyboard animation
target to the shared host as opening starts. The host moves an obscured caret
above that boundary without removing the input or resizing the PDF canvas.
The host search and conversation sheet use the same boundary for their bottom edge.

## Android clipboard and password-protected documents

The bundled PDF frame requests Android clipboard operations from CraftSession.
Copy Image publishes a PNG content URI through FileProvider. Original-format copy keeps JPEG or PNG.
Image paste checks the clipboard description when the context menu opens and reads the URI when
the user chooses Paste. Edit-menu text paste is delivered as an egui paste event.

BookImporter retains the encrypted source when page indexing needs a password. The embedded
engine submits the masked Android dialog input to its existing password-validation path before
binding the document. Releasing a password-protected reader discards its engine session.

The PDF page menu passes the pressed page and point to the image picker. The WASM editor
reads the chosen JPEG or PNG asynchronously through the WebView file chooser, then uses the
normal undoable AddImage edit on the original document. Cancelling leaves the page untouched.

On compact screens, the PDF page context menu scrolls and uses touch-sized rows. Add text
starts a draft at the pressed page point. The active-tool bar exposes undo and redo.
The Done button and the Android save bridge commit open text or form input through
the engine before closing the tool or serializing the PDF.

The text selection toolbar stays interactive while touch input temporarily maps Select to Hand
for panning. Narrow viewports arrange the six actions in two rows of touch-sized buttons.

Added text has a separate left-aligned mobile toolbar for accepting, discarding and
resizing the draft. Placement reserves space inside the page at its right edge.
The PDF writer splits overwide unspaced Chinese and Latin runs to fit the text box.
On selectable text, a single-finger hold anchors a glyph and dragging extends the
selection. The engine samples the rendered page for the loupe and displays the
selection actions on lift. Holds on blank space retain the page context menu.

The mobile text selection keeps a draggable handle at each endpoint. A handle
anchors the opposite glyph and preserves the offset between finger and glyph.
A tap on the page dismisses the selection and its toolbar. Entering selection
on a long press requests Android's system text-selection haptic once.

Discarding an added-text draft exits the placement tool. A single page tap hides or restores
the compact toolbar, Android header and host menu button. Finishing a selection
reveals the native Copy action. Reading annotation text uses a separate pane
opposite the tap, and the mobile canvas omits its page-size hint.

The page context menu pairs counterclockwise and clockwise view rotation. Hosted
PDF print commands, including selected areas and PDF form actions, show the
localized Android availability dialog before creating a print draft.

The Edit a PDF group uses the Experimental badge. Compact tool cards show the
badge beneath the title; the UI build adds its translations to the embedded catalogs.

Android PDF interactionMode switches between touch reading (explicit Copy),
text placement/editing and object selection. Close active editors through the
engine before switching. In object mode, paragraphs select their existing
move frame and pictures retain the native resize handles. The engine reports
tool changes back to the Android header, including completion from the canvas.

Android touch selection uses a 450 ms hold. The native toolbar exposes text Copy
and the engine's object Copy/Cut/Paste. Object paste targets the current page,
supports undo, and switches to selection so the pasted object can be positioned.

Edit-mode taps use the normal text editor and also record the page coordinate
for image/object pastes. Pasting text while typing uses the caret or selection.
Mobile annotation previews render in the host overlay. They never reserve space
in the PDF canvas. The engine checks document copy permission on explicit copy.

PDF edit-mode paste resolves Android ClipData on the paste gesture, including
image content URIs and keyboard commitContent grants. The host serves validated
image bytes on a one-use local route and transfers the buffer to the engine.
Text pastes into the current selection; XFDF annotations and editable artwork
use the tapped PDF coordinates. The editor commits any draft before placing
non-text content.
Multi-item Android clips preserve source order. The host transfers all images
before the engine applies a single undoable batch. Each image remains a
separate object. Internal PDF groups keep their original arrangement.

The WASM signing dialog offers P-256 for new identities. Its origin-private
store retains password-encrypted PKCS#12 and public list entries. Signed copies
use the host file-export bridge. Custom stamp creation uses the Android image
picker shared with PDF image insertion, then opens the engine's stamp draft.

The mobile edit and object-selection modes pin the draggable page number. Its
persistent touch target is local to the thumb so the rest of the page edge
remains editable. Reading keeps the three-second scroll timeout. The mobile
signature pad offers Type, Draw and Image and identifies the typed script's
English support. Live measurement labels follow the first vertex and fit
inside the visible page.

## 2026-11-22 — independent backports from official main at 4f23ee1c1

| Commits | Backport |
| --- | --- |
| 785e7e510, 0bb5fcca9 | Reduce repeated form font encoding checks and bound font licence record scanning. |
| b167422b2, b0607f5cd | Share signature validation evidence arrays and reuse PDF link destinations during optimization. |
| 5f8cc76cd | Unwrap additional stream filters when exporting JPEGs, including soft masks. |
| 87d8deace, c2355b0b0, 443979476 | Read and round-trip compound/fractional measurement units, handle rounding and separate axis scales. |
| f435c182d | Lay out thin and dimensionless XFA form lines. The Windows XFA test executable was blocked before launch. This backport has build coverage only. |

The upstream multi-page text selection (e191b0ea6) changes selection endpoints and
copy ordering. The full-screen changes (bd0a21c2d) change page layout and Escape
priority. Neither was imported over the Android selection handles, tap-to-toggle
bars or system Back behavior. Android's clipboard menu and short-screen dialogs
remain separate from upstream desktop UI updates.

The font payload regression tracks the Japanese faces and the additional Android
Chinese subset separately. This preserves the upstream Japanese byte limit.

## Rotated JPEG 2000 scans
Backport 1b86ace58 and 42c0ba867 from PDFCraft main. The JPX decoder bounds
full-resolution dimensions before downsampling. The renderer computes the
decode hint from the transformed image axes, excluding translation, and
keeps offset codestreams and colour-key masks at full resolution.

## Mobile reading-mode text selection across pages
Reading-order runs store a page and glyph for both endpoints. Each text layer
contributes its own inclusive slice in document order. Both handles use their
own page transform and can be dragged while the opposite handle is offscreen.
The touch magnifier follows the moving endpoint. Dragging at a vertical edge
uses the existing selection scroll speed. The explicit Android Copy button
waits for all selected text layers.

Release 1.0.364 (366) on Xiaomi M610BB rendered a rotated JPX scan. Using a
three-page PDF with A111X, B222Y and C333Z, forward and reverse edge drags both
copied the three original lines exactly. Dragging the first handle two glyphs
inward produced 11X followed by the same two untouched lines.

Prepare a form is available under Forms & Signatures. The compact tool sheet lists field
types first. Picking a field dismisses the sheet for placement; Form fields reopens it.
Select moves or resizes fields, Preview fills them, and Done commits active typing and
leaves form preparation. Keep preview and field selection out of the mobile read-only
gesture path; otherwise a checkbox can be created but cannot be checked in Preview.
Form data imports use the document-bound asynchronous file picker.

The page thumb maps track travel to the
vertical scroll range and keeps the original finger-to-thumb offset; in
continuous view a drag can stop anywhere within a page at the current zoom.

## Mobile text style toolbar and document colours

The compact layout draws a non-resizing foreground Area for the contextual style bar for a selected text object or live text editor. Formatting reuses the normal undoable edits. Source underlines carry a private PDF marked-content tag so a later rewrite can replace its own decoration. Added boxes store an optional Underline flag and regenerate the decoration when drawn.

The Android palette asks the renderer to distinguish inherited default text paint from an explicit PDF colour operator, including explicit black. The interpreter keeps the flag in graphics state across save/restore and passes it with solid glyph paints. Images keep the existing image path. Regression coverage includes a themed pixel render and recolouring and removing a selected underline across save/reopen.

On dark Android paper the renderer checks explicit glyph colours against the paper (4.5:1). Low-contrast neutral glyphs use the theme ink; coloured glyphs receive the smallest readable tint. White solid page fills follow the dark paper. These adjustments apply during painting only, before rasterization, and leave image samples and saved PDF operators intact. Keep this change in the vendored Hayro paint path when upgrading PDFCraft.

## Image exports

The page raster and embedded-image commands pass a multi-image flag through the web bridge when their output contains multiple files. Android writes these into the document's Downloads subdirectory, retaining page and image identifiers. The long-image command stacks up to ten selected pages in order and bounds the raster budget before rendering.

### Compact PDF export tiles and tool navigation

The mobile All tools catalogue prepends Export OCR and Export EPUB to Create & Edit. The tiles send allowlisted host actions through the existing frame bridge. Android handles export confirmation, OCR progress and the saved copy. When a subpanel returns to All tools, compact mode restores the same four-column catalogue, including when leaving Edit changes the active quick tool. Keep desktop panel behavior separate when rebasing.

### Visible-page rendering on Android

On WASM, pending visible page rasters take precedence over prefetch. Whole-page backdrops precede zoom tiles and pages nearest the current page render first. The render pool replaces its pending queue each frame. Changing reading colors drops page, thumbnail and tile textures so old paper colors cannot flash. Ordinary edits can still show the previous raster until it is replaced. Reading color changes preserve the text layer and selection.

Compact tool search also matches OCR and EPUB export aliases and omits planned entries from search results.

### Upstream PDF fixes and touch scrolling

* #6389, #7053, #6177, #7180 cover unreadable reachable objects on full save, malformed containers, confirming unchanged text with its original glyph spacing, and invalid redaction rectangles.
* #4561/#4565 handle short image samples. #5352 and #3892 improve CJK fallback and vertical text order. #1883 bounds JPX decode-size hints. #7440 uses the bounded JBIG2 page decoder from craft-libs commit fb3c28138d5faad38df78e0f939f78d892a1c5c3. Preserve the output limits and mask cache target when updating vendored code.
* #7079 informs finger-release inertia only. Sample actual reading-mode pan deltas. New contact stops the glide and clears samples before long press, selection handles or pinch can use the gesture.

### Redaction verification, password recovery, text selection and bookmarks

* #7770 verifies that the interior of applied redactions is also clear in the rendered page, including marks too narrow for the full-page raster. #7699 accounts for NoRotate annotation appearances on rotated pages. Preserve Android's existing rejection of annotations with unreadable bounds. #5061 checks image area before attempting pixel redaction.
* #4661 propagates authentication errors out of final cross-reference recovery and retains the existing alternate-root handling for truncated incremental updates. #7441 preserves password errors in PageRenderer using the same parser opening code as inspect and check_pages.
* #8232 omits glyphs and ActualText paint inside a zero-area clip from extraction. Ordinary invisible OCR text remains selectable. #8022 replaces a malformed outline root when adding a bookmark. These changes do not require new gesture or toolbar bindings.
* Android AI paragraph search keeps edit-block indices and verifies candidate snippets against the corresponding page text layer, so clipped-away text cannot become a search hit. The editor still inspects the original objects.

### Compact tool catalogue and measurement

The phone rail opens measurement directly. Its dialog groups the nine tools, reading,
snapping, scale and saved measurements. Choosing a tool dismisses the dialog for
placement. Export & Convert includes the host OCR and EPUB actions. Comments owns
the stamp entry. Open its palette through select_tool so the expanded catalogue
releases the screen, then return to the page when a stamp is picked.

### Document navigation in the phone tool rail

Attachments, Bookmarks and Tags render the existing document panels beside the phone rail.
Document navigation dismisses the sheet. Selecting a tag keeps its properties visible until
the reader taps its page link. On Android, attaching uses the WebView document picker and
checks the document identity and revision before applying AddAttachment. Extraction preserves
the attachment filename across the export bridge and uses the normal collision-safe Downloads writer.

### Android system printing

The reader menu and embedded Print action hand a permission-checked PDFCraft print snapshot
to Android PrintManager. SourcePage preserves each original page size until the spooler
supplies the target media, printable margins and page ranges. The vector snapshot includes
printable form and annotation appearances and excludes reader themes. The adapter owns a
private temporary file through preview, range changes and final output; onFinish removes it.
