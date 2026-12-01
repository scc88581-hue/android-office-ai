#!/usr/bin/env bash
# Independent build directory; never replaces the APK's CPU libraries.
set -euo pipefail
SRC=${SRC:?Set SRC to your llama.cpp checkout}
NDK=${NDK:-${ANDROID_NDK_HOME:?Set NDK or ANDROID_NDK_HOME}}
SDK=${SDK:?Set SDK to your Hexagon SDK directory}
BUILD=${BUILD:-${TMPDIR:-/tmp}/build-hexagon-probe}
cmake -S "$SRC" -B "$BUILD" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 \
  -DGGML_HEXAGON=ON -DHEXAGON_SDK_ROOT="$SDK" \
  -DPREBUILT_LIB_DIR=android \
  -DHEXAGON_TOOLS_ROOT="$SDK/tools/HEXAGON_Tools/21.0.04" \
  -DGGML_OPENMP=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod \
  -DLLAMA_CURL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF \
  -DLLAMA_BUILD_EXAMPLES=ON -DLLAMA_BUILD_TOOLS=ON -DLLAMA_BUILD_APP=OFF
cmake --build "$BUILD" --target llama-completion llama-bench htp-v85 -j4
