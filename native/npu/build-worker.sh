#!/usr/bin/env bash
set -euo pipefail
# Run prepare-geniex.py from the repository root first. Uses Android NDK r27c.
REPO="$(cd "$(dirname "$0")/../.." && pwd)"
NDK="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to your Android NDK directory}"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android31-clang++" \
  -O2 -std=c++17 -static-libstdc++ -Wl,-z,max-page-size=16384 \
  -I"$REPO/outputs/npu-probe" "$REPO/native/npu/geniex-worker.cpp" \
  -L"$REPO/outputs/npu-probe/geniex-libs" -lgeniex -ldl \
  -o "$REPO/app/src/main/jniLibs/arm64-v8a/libgeniex_worker.so"
