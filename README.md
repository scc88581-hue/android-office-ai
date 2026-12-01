# Office Android AI

English | [简体中文](docs/README.zh-CN.md)

Office Android AI is a document reading and editing project for Android phones. It integrates the Rust engines of PDFCraft, WordCraft, GridCraft, and DeckCraft into a Kotlin / Jetpack Compose app, loading each engine's WebAssembly build through WebView. Toolbars, text selection, keyboard avoidance, and file saving are handled jointly by the engines and the Android host.

- **PDF** supports reading, annotation, forms, page organization, and editing. Scanned PDFs can be fully OCR'd on the device, preserving the page appearance while adding a searchable text layer, or converted to EPUB for reading.
- **Office documents and e-books** use the Word, spreadsheet, and presentation engines, and the EPUB reader, respectively. Supported editing operations vary by format; EPUB is primarily for reading.
- **AI assistance** can answer questions about the current document, extract information, or summarize it. Users can select "Bring your own AI" at the top of the subscription page and enter an HTTPS endpoint, model name, and API key for a compatible API. Usage costs are determined by the API provider.

## Building from source

This repository is distributed as source code. Gradle can compile the Android shell on its own, but it does not generate the reader engines, frontend pages, or JNI libraries. To run the corresponding features from a fresh clone, prepare the following in order.

### 1. Prepare the environment

The Android shell uses JDK 17 and Android SDK Platform 36, supports a minimum of Android 12 (API 31), and defaults to the arm64-v8a ABI. Gradle uses the bundled wrapper. The web frontends additionally require Node.js, npm, and pnpm. The Cargo manifests of the four engines require Rust 1.95 or newer; you also need Python 3, Git, a wasm-bindgen CLI matching each engine's `Cargo.lock`, and the WASM compilation target:

```sh
rustup target add wasm32-unknown-unknown
```

### 2. Generate the session and reader frontends

Install the locked dependencies and build in each directory. The commands below are run from the repository root in Bash; the project scripts write the artifacts into the Android assets:

```sh
(cd native/chat-demo && pnpm install --frozen-lockfile && pnpm run build)
for dir in native/reader-engine native/text-editor native/json-viewer browser-translate; do
  (cd "$dir" && npm ci && npm run build) || exit 1
done
```

### 3. Build the document engines and JNI

Restore the upstream `assets/fonts` embedded at compile time for each engine version. PDF Chinese text writing additionally requires a craft-fonts resource tree containing `fonts/manifest.txt` under `craft_proj/.craft-fonts/`, and a matching CJK subset under `native/craft/fonts/`. See [Font attribution](native/craft/fonts/ATTRIBUTION.md) for the subset filenames, SHA-256 checksums, and licenses. Prepare the shared runtime fonts according to `app/src/main/assets/craft/fonts/manifest.json`.

```sh
for engine in pdfcraft wordcraft gridcraft deckcraft; do
  python native/craft/build-mobile-engine.py "$engine" --no-opt || exit 1
done
```

The script compiles, binds, and installs the JS/WASM bundle for each engine, and fetches translation resources at the version pinned by that engine. `--no-opt` skips wasm-opt. PDFCraft's built-in Scan & OCR also depends on a separate OCR worker; the script above only copies an existing worker. To enable this feature from a clean repository, build it according to the Trunk worker configuration in `craft_proj/pdfcraft-0.21.1/apps/pdfcraft-web/index.html`, then place the matching worker and loader script into the PDF engine assets.

Android native libraries go under `app/src/main/jniLibs/arm64-v8a/`. The Linux/WSL entry point for the MOBI build is `native/mobi/build.sh`; set `ANDROID_NDK_HOME` to your NDK. The llama.cpp JNI entry point is `app/native/build.sh`, which also requires `SRC` pointing to the llama.cpp source. See `native/npu/` for the GenieX worker. `libimgedig.so`, used for photo document correction, must be supplied separately; this repository only contains its JNI interface. Building the Android shell alone cannot validate these native features.

### 4. Build the Android app

```powershell
.\gradlew.bat :app:assembleDebug
```

On macOS/Linux, use `sh gradlew :app:assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/` by default. Publishers must use their own release signing configuration.

## Which models does OCR use?

**The primary recognition model for both "Document Recognition" and "Local Full-text OCR for PDFs" is the Chinese mobile PP-OCRv4**, inferred with ONNX Runtime on Android, using the character set `doc-ocr/ppocr_keys_v1.txt`. Full-text PDF recognition needs only the detection and recognition weights, about **14.9 MiB** in total. Photo recognition also handles page orientation and paper shape.

| Weight file | Purpose | When used |
| --- | --- | --- |
| ch_PP-OCRv4_det_mobile.onnx | Locate text lines | Photos, PDFs |
| ch_PP-OCRv4_rec_mobile.onnx | Recognize line images as text | Photos, PDFs |
| doc_ori.onnx | Detect the orientation of the whole page | Photo flow |
| ch_ppocr_mobile_v2.0_cls_mobile.onnx | Determine the direction of a text line | Photo flow |
| lcnet100_quad.onnx | Estimate the four corners of the paper for perspective correction | Photos requiring paper correction |
| uvdoc_grid.onnx | Flatten curved documents | Photos requiring paper correction |

PDF pages already have fixed coordinates, and the recognition result retains text-line bounds so the text layer can be aligned with the original page. See the [Document Recognition implementation](app/src/main/java/com/tools123/epubreader/data/ocr/DocumentOcr.kt) and the [PDF full-text OCR entry point](app/src/main/java/com/tools123/epubreader/data/pdf/ChinesePdfOcr.kt).

Two other independent paths should be distinguished when preparing models:

- **PDFCraft engine's built-in Scan & OCR** uses Ocrs' `text-detection.onnx` and `text-recognition.onnx`, about 11.6 MiB combined. See [Model attribution](app/src/main/assets/craft/pdfcraft/engine/models/ATTRIBUTION.txt) for the provenance and CC-BY-SA-4.0 license of these two models.
- **The standalone offline OCR model manager** has a separate download configuration for PP-OCRv6 small detection, recognition, and the accompanying dictionary. The two Android document entry points above call PP-OCRv4 directly. See the [Offline model configuration](app/src/main/java/com/tools123/epubreader/data/offline/OcrModelManager.kt).

**Deploying the model distribution service.** Weights are not committed to Git. The Android document downloader reads file sizes and SHA-256 checksums from the [model manifest](app/src/main/assets/ocr-models.json), fetches raw weight bytes from `<baseUrl>/<sha256>`, and supports HTTP Range resume. After the download passes verification, the weights are stored in the app-private `noBackupFilesDir/ocr-weights/` directory, and later use reads the local cache.

## Private service configuration

Copy the [client configuration example](example-client/model-access.json) to `private-client/model-access.json` and fill in your own model and service URLs. That directory is Git-ignored. The managed AI gateway can be enabled with the Gradle flag `-PmanagedAiDeployment=true`. Bring-your-own-AI keys are entered and encrypted on the device by the user. Optional PDF fonts default to NibFox's public font endpoint.

Client distribution tokens end up in the APK and must not be used to hold upstream model keys. Google Play service accounts, model provider keys, and release signing should be managed separately by the distributor. Before publishing your own build, set your own privacy policy URL and contact email in `LegalCopy.kt`.

## License

The root [LICENSE](LICENSE) applies to this project's own code. Engines, third-party libraries, models, and fonts use their respective licenses; the corresponding LICENSE, NOTICE, and attribution files are retained in the source tree and Android assets.
