# Reading engine

The Android ebook path uses **@prose-reader/core 40.0.0 (MIT)**, upstream
https://github.com/mbret/prose-reader (published gitHead
58716cb2fb66f9e1ee9c79f132489c677833ad8f). Exact transitive versions and integrity
hashes are in package-lock.json. RxJS is Apache-2.0; tslib is 0BSD.

Run `npm ci` then `npm run build` here. Commit the generated assets alongside
source changes; Android builds do not download npm packages. The bundle and full
dependency license notices are packaged offline in the APK.

EPUB, DRM-free MOBI/AZW3, TXT, Markdown, JSON and HTML share this engine. Existing
format importers produce local chapter HTML; their separate licenses still apply.
PDF and Office viewers are not migrated.

Prose owns the spine, adjacent document loading/unloading, continuous scroll,
navigation and layout restoration. `adapter.js` connects the native translation,
selection, notes, images and speech services. TOC translation remains native,
including pause/resume priority. `reader.html` supplies paragraph-level product
extensions inside chapter iframes; its legacy chapter stitching is disabled there.

Continuous-flow compatibility for this pinned release:

* EbookEngineSession removes fixed viewport metadata from chapter frames and
  overrides upstream column/height CSS for vertical document flow.
* `continuous-location.js` supplies the missing vertical node coordinate through
  the exposed navigation resolver (upstream locationResolver has a vertical TODO).
  This keeps selectors/CFI restoration in the engine instead of directly fighting
  its scroll position. Reassess this adapter before upgrading the core.
* Startup waits for the target frame's layout before restoring chapter progress.
  Stored progress remains chapter + ratio, snapped to the containing paragraph;
  existing books and translation caches need no migration.

Regression: from repository root run `node scripts/test-prose-adapter.cjs`.
It uses installed Playwright/Chrome, actual shipped template and bundle, and
checks bounded document loading, long chapters, final chapter navigation,
translation modes, speech highlighting, progress restoration and streaming
translation anchoring. Android resource and UI checks are separate.

Automatic translation only requests paragraphs whose first text line is at or
below the viewport's reading position (up to one extra screen below). Scroll
events pause requests and DOM updates until 500 ms of quiet. Late answers above
the viewport stay deferred until revisited; explicit tap translations still run.
The native queue cancels a paragraph when it leaves this window and resumes only
from a fresh report, never the pre-scroll paragraph list.
