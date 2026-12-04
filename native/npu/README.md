# Snapdragon NPU experiments

Includes standalone probes and the application's private GenieX worker.
Device scope is SM8950 / arm64-v8a, verified on Xiaomi M610BB / Hexagon V85.
The probe commands do not install an APK, change model files, or restart the app.

## Translation benchmark

`translation-bench.cpp` and `benchmark-translation.py` compare the same Hy-MT2
GGUF through GenieX CPU, GPUOpenCL and HTP0. Build the executable with the same
NDK/compiler/link flags as `geniex-probe.cpp` below, substituting source/output
names with `translation-bench`. Push it into `/data/local/tmp/epub-geniex-probe`,
make it executable, and run:

```powershell
python -X utf8 native/npu/benchmark-translation.py --serial SERIAL
```

Close competing inference workloads before running. The runner uses two fixed
English-to-Chinese inputs (118 and 627 characters), 4096 context, batch/microbatch
64, four host threads, temperature 0, seed 1, and a 768-token limit. It uses the
app's translation system prompt, user-prompt format and stop markers. Every
backend/case loads a fresh model, performs one excluded warmup, then three timed
requests with KV reset; load latency is recorded separately. Backend order is
reversed for the second case, with ten-second gaps and battery/thermal snapshots.
Results and full outputs are written to `outputs/npu-probe/translation-benchmark`.

This is a **standalone engine benchmark**, not app UI latency or the old hellajni
CPU engine. Unlike production NPU defaults, host threads are fixed at four and
sampling is greedy for comparison. Model filesystem/driver caches are not
flushed. This is neither a sustained thermal test nor a power measurement.

## App integration

`geniex-worker.cpp` is a persistent native executable, packaged as
`libgeniex_worker.so` so Android installs it in the executable native library
directory. It is launched with `ProcessBuilder`, **never** loaded via JNI.
The pinned AAR's llama_cpp libraries are SHA-256 verified by Gradle, bundled in
`assets/npu/runtime.zip`, and extracted into the app's private files directory.
Only the child process uses that directory as its library path. The existing
llama-android and hellajni CPU implementations remain untouched.

The worker communicates over bounded binary frames; SDK stdout/stderr is kept
out of the protocol. It retains the loaded model, resets KV state before each
request, applies the model's chat template, and streams UTF-8 token bytes.
Translation retains its current context size, prompt, sampling and stop markers.
Ordinary reasoning retains its current context size, sampling and output budget.
Annotation tasks retain the existing CPU-specific constraints.

`GenieXNpu` uses the existing `ModelResidency` serialization/eviction. Load is
bounded to 45 seconds; generation to 180 seconds. Cancellation kills the child
and propagates without starting CPU. Load/generation failure or timeout closes
the child, disables this engine's NPU attempts until app restart, and retries
the same request with the existing CPU engine. A parent-death signal also kills
the worker if Android terminates the app. No model conversion/download is added.

Rebuild the committed arm64 worker after source changes:

```powershell
python native/npu/prepare-geniex.py
wsl bash /mnt/e/project/epub_app/native/npu/build-worker.sh
```

Then build the APK and run `python -X utf8 native/npu/test-worker.py --serial SERIAL`.
This tests the **actual packaged** worker and runtime with two sequential requests
per model and checks streamed/final output agreement. It still runs as shell:
app-UID linker/DSP permissions and Android lifecycle require installing the APK
and observing `adb logcat -s GenieXNpu OfflineTranslate` during app use.

Use `--system-namespace` for the packaged-worker test to run it from
`/data/local/tests/system/`, which selects the phone's installed-executable
linker configuration. `/data/local/tmp/` selects an unrestricted configuration
and alone cannot detect missing vendor driver namespace links.

The first app test demonstrated CPU fallback after `libOpenCL.so` was inaccessible.
The SDK plugin links its OpenCL backend even for HTP0. The exec worker now obtains
the platform's exported `default` and `sphal` namespaces and links only the two
public phone drivers `libOpenCL.so` and `libcdsprpc.so`. This uses dynamically
resolved platform APIs from `libdl_android.so`, not a stable NDK API; it is scoped
to SM8950, and absence/failure produces an explicit error and CPU fallback.
Driver dependencies remain inside the vendor namespace. Do not add the entire
vendor library directory to `LD_LIBRARY_PATH` (it mixes incompatible system libs).
An APK `uses-native-library` declaration alone does not configure this exec
worker's namespace, because it is not a Java classloader native library.

## Preferred path: official GenieX

Reference implementations:

- [Android demo](https://github.com/qualcomm/ai-hub-apps/tree/release/geniex_chat_android)
- [Android quickstart](https://github.com/qualcomm/GenieX/blob/v0.10.0/docs/en/run/android/quickstart.mdx)
- [Public C API](https://github.com/qualcomm/GenieX/blob/v0.10.0/sdk/include/geniex.h)

The demo uses `LlmWrapper` with `runtime_id="llama_cpp"` for GGUF, an explicit
compute device, the model's chat template, and streaming generation. The probe
uses the equivalent public C API and unmodified libraries extracted from the
official `com.qualcomm.qti:geniex-android:0.10.0` Maven AAR. The demo's checked
release branch still pins 0.3.5; this experiment pins and actually tests 0.10.0.

`qairt` is a different, NPU-only path for chipset-specific AI Hub bundles. Setting
its compute unit to CPU does not implement CPU fallback. The GGUF CPU path or
the existing app CPU implementation must remain available separately.

Prepare from the repository root with Python 3.11+:

```powershell
python native/npu/prepare-geniex.py
```

Cross-compile using Android NDK r27c in WSL (adjust NDK/repository paths):

```bash
NDK=/home/administrator/llm/android-ndk-r27c
REPO=/mnt/e/project/epub_app
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android31-clang++" \
  -O2 -std=c++17 -static-libstdc++ -I"$REPO/outputs/npu-probe" \
  "$REPO/native/npu/geniex-probe.cpp" -L"$REPO/outputs/npu-probe/geniex-libs" \
  -lgeniex -ldl -o "$REPO/outputs/npu-probe/geniex-libs/geniex-probe"
```

Deploy to a **separate temporary directory**, after installing the app's existing models:

```powershell
adb -s SERIAL shell mkdir -p /data/local/tmp/epub-geniex-probe
adb -s SERIAL push outputs/npu-probe/geniex-libs/. /data/local/tmp/epub-geniex-probe/
adb -s SERIAL shell chmod 755 /data/local/tmp/epub-geniex-probe/geniex-probe
python -X utf8 native/npu/test-geniex.py --serial SERIAL
```

The runner compares Hy-MT2 and LFM3 NPU/CPU output and deliberately supplies an
invalid NPU device. After the expected nonzero exit, it launches a fresh CPU
process and checks the output against the CPU baseline. This validates the
**test harness's** process recovery, not production Android service recovery.
Hy's NPU and CPU translations can differ in punctuation; bitwise equality is not
a translation-quality criterion. Each process is capped at 90 seconds.

## Lower-level diagnostics

`probe.cpp` uses ONNX Runtime's QNN plugin with CPU operator fallback explicitly
disabled. `make-smoke-model.py` creates a static Q/DQ Add graph whose result is
known; a successful plugin registration alone is not a passing test.

`build-hexagon-probe.sh` builds a separate llama.cpp completion/benchmark pair
and V85 DSP library. Tested llama.cpp revision:
`ac8e1694d837b11ed0aab944a6a2eee34b9c4d80`. Tested Hexagon SDK release archive:
`hexagon-sdk-v6.7.0.0-amd64-lnx.tar.xz`, SHA-256
`00725fc449916d7b9af2c2a3c6b54d61f3c872d5dbc1d3ca3fd2f839b1d5dc70`.
The archive reports internal SDK version 6.7.0.1 and tools 21.0.04.
Do not overwrite `app/src/main/jniLibs` with these probe artifacts.

Do not replace the private worker with Gradle `pickFirst` for the duplicate
`libllama.so` / `libggml*.so` versions. They are not ABI-interchangeable.
