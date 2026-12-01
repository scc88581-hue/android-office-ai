#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
NDK="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to your Android NDK directory}"
ABI="${1:-arm64-v8a}"
BUILD="${TMPDIR:-/tmp}/epub-mobi-$ABI"
cmake -S "$ROOT/native/mobi" -B "$BUILD" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release
cmake --build "$BUILD" --target mobitool
DEST="$ROOT/app/src/main/jniLibs/$ABI"
mkdir -p "$DEST"
cp "$BUILD/upstream/src/libmobi.so" "$DEST/libmobi.so"
cp "$BUILD/upstream/tools/libmobi_worker.so" "$DEST/libmobi_worker.so"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$DEST/libmobi.so" "$DEST/libmobi_worker.so"
