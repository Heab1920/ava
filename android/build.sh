#!/bin/bash
set -e
export JAVA_HOME=$HOME/workspace/jdk
export ANDROID_HOME=$HOME/workspace/android-sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/26.3.11579264
export RUSTUP_HOME=$HOME/workspace/tinyasr-app/.rustup
export CARGO_HOME=$HOME/workspace/tinyasr-app/.cargo
export PATH=$HOME/workspace/jdk/bin:$HOME/workspace/tinyasr-app/.cargo/bin:$PATH
NDK_BIN=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
API=26
build_target() {
  local triple=$1 abi=$2 clang_prefix=$3
  echo "=== $triple ($abi) ==="
  export CC_${triple//-/_}=$NDK_BIN/${clang_prefix}${API}-clang
  export AR_${triple//-/_}=$NDK_BIN/llvm-ar
  export CARGO_TARGET_$(echo $triple | tr 'a-z-' 'A-Z_')_LINKER=$NDK_BIN/${clang_prefix}${API}-clang
  if [ "$triple" = "armv7-linux-androideabi" ]; then export RUSTFLAGS="-C target-feature=+neon"; else unset RUSTFLAGS; fi
  (cd $HOME/workspace/tinyasr-app/upstream && cargo build --release --features c-api --target $triple)
  mkdir -p $HOME/workspace/ava-android/app/src/main/cpp/libs/$abi
  cp $HOME/workspace/tinyasr-app/upstream/target/$triple/release/libtinyasr.a $HOME/workspace/ava-android/app/src/main/cpp/libs/$abi/
}
build_target aarch64-linux-android arm64-v8a aarch64-linux-android
build_target armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi
build_target x86_64-linux-android x86_64 x86_64-linux-android
cd $HOME/workspace/ava-android
echo "sdk.dir=$ANDROID_HOME" > local.properties
if [ ! -x gradlew ]; then
  $HOME/workspace/gradle-8.7/bin/gradle --no-daemon wrapper --gradle-version 8.7
fi
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx1200m -Dkotlin.compiler.execution.strategy=in-process assembleDebug --stacktrace
cp app/build/outputs/apk/debug/app-debug.apk $HOME/workspace/your_files/AVA-Persian-Voice-to-Text.apk
ls -lh $HOME/workspace/your_files/AVA-Persian-Voice-to-Text.apk
