# Office Android AI

[English](../README.md) | 简体中文

这是一个面向 Android 手机的文档阅读与编辑项目。它把 PDFCraft、WordCraft、GridCraft 和 DeckCraft 的 Rust 引擎接入 Kotlin / Jetpack Compose 应用，用 WebView 加载各引擎的 WebAssembly 版本。手机上的工具栏、选区、键盘避让和文件保存由引擎与 Android 宿主共同处理。

- **PDF** 支持阅读、批注、表单、页面整理和编辑。扫描 PDF 可以在手机上做全文 OCR，保留页面外观并添加可搜索的文字层，也可以转换成 EPUB 阅读。
- **Office 与电子书** 分别使用 Word、表格、演示文稿引擎和 EPUB 阅读器。支持的编辑操作随格式而异，EPUB 主要用于阅读。
- **AI 辅助** 可围绕当前文档提问、提取信息或总结。用户可在订阅页顶部选择「自配 AI」，填写兼容接口的 HTTPS 地址、模型名称和 API Key，调用费用由接口服务商决定。

## 从源码构建

仓库按源码分发。Gradle 可以单独编译 Android 外壳，但不会生成阅读引擎、前端页面或 JNI 库。要从新克隆的仓库运行对应功能，按以下顺序准备。

### 1. 准备环境

Android 外壳使用 JDK 17 和 Android SDK Platform 36，最低支持 Android 12（API 31），默认 ABI 为 arm64-v8a。Gradle 使用仓库自带的 Wrapper。Web 界面另需 Node.js、npm 和 pnpm。四个引擎的 Cargo 清单要求 Rust 1.95 或以上；另需 Python 3、Git、与各引擎 Cargo.lock 匹配的 wasm-bindgen CLI，以及 WASM 编译目标：

```sh
rustup target add wasm32-unknown-unknown
```

### 2. 生成会话和阅读前端

在各目录安装锁定的依赖并构建。下面的命令从仓库根目录在 Bash 中运行，产物由项目脚本写入 Android assets：

```sh
(cd native/chat-demo && pnpm install --frozen-lockfile && pnpm run build)
for dir in native/reader-engine native/text-editor native/json-viewer browser-translate; do
  (cd "$dir" && npm ci && npm run build) || exit 1
done
```

### 3. 构建文档引擎和 JNI

按各引擎版本恢复上游 assets/fonts 中编译时嵌入的字体。PDF 中文写入还需要在 `craft_proj/.craft-fonts/` 准备含有 `fonts/manifest.txt` 的 craft-fonts 资源树，并在 `native/craft/fonts/` 准备匹配的 CJK 子集。子集的文件名、SHA-256 和许可证见[字体说明](../native/craft/fonts/ATTRIBUTION.md)。共享运行时字体按 `app/src/main/assets/craft/fonts/manifest.json` 准备。

```sh
for engine in pdfcraft wordcraft gridcraft deckcraft; do
  python native/craft/build-mobile-engine.py "$engine" --no-opt || exit 1
done
```

脚本编译、绑定并安装每个引擎的 JS/WASM，按引擎锁定的版本取得翻译资源。`--no-opt` 跳过 wasm-opt。PDFCraft 自带的 Scan & OCR 还依赖单独的 OCR worker；上面的脚本只复制已有 worker。从干净仓库启用此功能时，需按 `craft_proj/pdfcraft-0.21.1/apps/pdfcraft-web/index.html` 的 Trunk worker 配置构建，并将匹配的 worker、加载脚本放入 PDF 引擎的 assets。

Android 原生库放在 `app/src/main/jniLibs/arm64-v8a/`。Linux/WSL 的 MOBI 构建入口是 `native/mobi/build.sh`；设置 `ANDROID_NDK_HOME` 指向 NDK。llama.cpp JNI 入口是 `app/native/build.sh`，还需用 `SRC` 指定 llama.cpp 源码。GenieX worker 见 `native/npu/`。拍照文档校正所用的 `libimgedig.so` 需要另行提供，本仓库只有其 JNI 接口。单独编译 Android 外壳不能验证这些原生功能。

### 4. 编译 Android 应用

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS/Linux 使用 `sh gradlew :app:assembleDebug`。调试 APK 默认输出到 `app/build/outputs/apk/debug/`。发布者需使用自己的发行签名。

## OCR 使用哪些模型？

**「文档识别」和「PDF 本地全文 OCR」的主识别模型是中文移动版 PP-OCRv4**，由 Android 上的 ONNX Runtime 推理，字符表是 `doc-ocr/ppocr_keys_v1.txt`。PDF 全文识别只需检测和识别两份权重，合计约 **14.9 MiB**。照片识别还会处理方向和纸面形状。

| 权重文件 | 用途 | 何时使用 |
| --- | --- | --- |
| ch_PP-OCRv4_det_mobile.onnx | 检测文字行的位置 | 照片、PDF |
| ch_PP-OCRv4_rec_mobile.onnx | 将行图像识别为文字 | 照片、PDF |
| doc_ori.onnx | 识别整页朝向 | 照片流程 |
| ch_ppocr_mobile_v2.0_cls_mobile.onnx | 判断文字行方向 | 照片流程 |
| lcnet100_quad.onnx | 估计纸张四角，辅助透视校正 | 需要纸面校正的照片 |
| uvdoc_grid.onnx | 曲面文档展平 | 需要纸面校正的照片 |

PDF 页面已具有固定坐标，识别结果保留文字行边界，便于将文字层对齐原页面。可对照[文档识别实现](../app/src/main/java/com/tools123/epubreader/data/ocr/DocumentOcr.kt)和[PDF 全文识别入口](../app/src/main/java/com/tools123/epubreader/data/pdf/ChinesePdfOcr.kt)。

另外有两条独立路径，准备模型时要区分：

- **PDFCraft 引擎内置 Scan & OCR** 使用 Ocrs 的 `text-detection.onnx` 和 `text-recognition.onnx`，合计约 11.6 MiB。这两份模型的来源与 CC-BY-SA-4.0 授权见[模型署名](../app/src/main/assets/craft/pdfcraft/engine/models/ATTRIBUTION.txt)。
- **独立离线 OCR 模型管理器** 另有 PP-OCRv6 small 检测、识别和配套字典的下载配置。前述两个 Android 文档入口直接调用 PP-OCRv4。见[离线模型配置](../app/src/main/java/com/tools123/epubreader/data/offline/OcrModelManager.kt)。

**部署模型分发服务。** 权重不进 Git。Android 文档下载器从[模型清单](../app/src/main/assets/ocr-models.json)读取文件大小与 SHA-256，按 `<baseUrl>/<sha256>` 获取原始权重字节，支持 HTTP Range 断点续传。下载校验通过后存入应用私有的 `noBackupFilesDir/ocr-weights/`，再次使用读取本地缓存。

## 私有服务配置

将[客户端配置示例](../example-client/model-access.json)复制为 `private-client/model-access.json`，填入部署者自己的模型与服务地址。该目录已被 Git 忽略。托管 AI 网关可用 Gradle 参数 `-PmanagedAiDeployment=true` 启用。自配 AI 的用户密钥由用户在设备上输入并加密保存。PDF 可选字体默认使用 NibFox 的公共字体地址。

客户端分发令牌会进入 APK，不能用于保存上游模型密钥。Google Play 服务账号、模型供应商密钥和发行签名应由部署者单独管理。发布自己的版本前，请在 `LegalCopy.kt` 中设置自己的隐私政策网址和联系邮箱。

## 许可证

根目录 [LICENSE](../LICENSE) 适用于本项目自有代码。引擎、第三方库、模型和字体分别使用其随附的许可证，源码树及 Android assets 内保留了相应的 LICENSE、NOTICE 和署名文件。
