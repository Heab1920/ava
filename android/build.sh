#!/usr/bin/env bash
# Builds AVA from a fresh clone.
#
#   ./build.sh            debug APK
#   ./build.sh release    release APK (needs keystore.properties, see README)
#
# Needs: JDK 17, Android SDK 34 (ANDROID_HOME). For the native library, either
#   - TINYASR_SRC pointing at a TinyASR checkout + Rust with the Android targets + ANDROID_NDK_HOME (NDK 26), or
#   - prebuilt libava_jni.so files in app/src/main/jniLibs/<abi>/ (taken from an AVA release APK).
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
echo "sdk.dir=$ANDROID_HOME" > local.properties

./scripts/fetch-models.sh

if [ -n "${TINYASR_SRC:-}" ]; then
  : "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 26}"
  HOST=$(uname -s | tr 'A-Z' 'a-z')-x86_64
  NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST/bin"
  API=26
  build_target() {
    local triple=$1 abi=$2 clang_prefix=$3
    echo "=== $triple ($abi) ==="
    export CC_${triple//-/_}="$NDK_BIN/${clang_prefix}${API}-clang"
    export AR_${triple//-/_}="$NDK_BIN/llvm-ar"
    export CARGO_TARGET_$(echo "$triple" | tr 'a-z-' 'A-Z_')_LINKER="$NDK_BIN/${clang_prefix}${API}-clang"
    if [ "$triple" = "armv7-linux-androideabi" ]; then export RUSTFLAGS="-C target-feature=+neon"; else unset RUSTFLAGS; fi
    (cd "$TINYASR_SRC" && cargo build --release --features c-api --target "$triple")
    mkdir -p "app/src/main/cpp/libs/$abi"
    cp "$TINYASR_SRC/target/$triple/release/libtinyasr.a" "app/src/main/cpp/libs/$abi/"
  }
  build_target aarch64-linux-android arm64-v8a aarch64-linux-android
  build_target armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi
  build_target x86_64-linux-android x86_64 x86_64-linux-android
elif ! ls app/src/main/jniLibs/*/libava_jni.so >/dev/null 2>&1; then
  echo "No native library: set TINYASR_SRC, or put prebuilt libava_jni.so files in app/src/main/jniLibs/<abi>/" >&2
  exit 1
fi

if [ "${1:-}" = "release" ]; then ./gradlew assembleRelease; ls -lh app/build/outputs/apk/release/
else ./gradlew assembleDebug; ls -lh app/build/outputs/apk/debug/; fi
