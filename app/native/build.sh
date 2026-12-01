#!/usr/bin/env bash
# Builds app/src/main/jniLibs/arm64-v8a/libhellajni.so: llama.cpp with ARMv8.2 dotprod kernels,
# statically linked into a single JNI library so it cannot collide with the libllama.so that
# llama-android ships.
#
# The arch line stays at +dotprod. llama.cpp's ARM build emits one instruction-set variant with no
# runtime feature check, so an `+i8mm` library runs `smmla` on a CPU that has only dotprod (a
# Snapdragon 855 / Cortex-A77 generation device) and dies with SIGILL the first time it translates
# anything. dotprod is what every Armv8.2 device this app claims has.
#
# Run from WSL/Linux with the Android NDK available:
#   NDK=/path/to/android-ndk-r27c SRC=~/llm/llama.cpp bash app/native/build.sh
set -euo pipefail

NDK=${NDK:-${ANDROID_NDK_HOME:?Set NDK or ANDROID_NDK_HOME}}
SRC=${SRC:?Set SRC to your llama.cpp checkout}
REPO=${REPO:-$(cd "$(dirname "$0")/../.." && pwd)}
OUT=$REPO/app/src/main/jniLibs/arm64-v8a
BUILD=$SRC/build-static

test -d "$NDK" || { echo "NDK not found: $NDK"; exit 1; }
test -d "$SRC" || { echo "llama.cpp not found: $SRC"; exit 1; }

cmake -S "$SRC" -B "$BUILD" \
  -DCMAKE_BUILD_TYPE=Release \
  -DBUILD_SHARED_LIBS=OFF \
  -DLLAMA_CURL=OFF \
  -DGGML_OPENMP=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_TOOLS=OFF \
  -DLLAMA_BUILD_APP=OFF \
  -DLLAMA_BUILD_SERVER=OFF \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-31 \
  -DGGML_CPU_ARM_ARCH="armv8.2-a+dotprod"
# Keep parallelism low: each ggml CPU unit costs ~1GB of RAM, and this machine has little free memory.
JOBS=${JOBS:-2}
cmake --build "$BUILD" -j"$JOBS"

LIBS=$(find "$BUILD" -name 'libllama.a' -o -name 'libggml.a' -o -name 'libggml-base.a' -o -name 'libggml-cpu.a' | sort)
echo "archives:"; echo "$LIBS"

mkdir -p "$OUT"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang++" \
  --target=aarch64-linux-android31 -O2 -std=c++17 -fPIC -shared -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 \
  -I"$SRC/include" -I"$SRC/ggml/include" \
  "$REPO/app/native/hellajni.cpp" \
  -o "$OUT/libhellajni.so" \
  -Wl,--whole-archive $(echo "$LIBS" | tr '\n' ' ') -Wl,--no-whole-archive \
  -llog -lm -ldl

# Keep the shipped library small: the linked binary carries llama.cpp's debug symbols.
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$OUT/libhellajni.so"

ls -la "$OUT"
