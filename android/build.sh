#!/bin/sh
# Χτίζει τη μηχανή (ARM64 και υπολογιστής) και το APK. Θέλει ANDROID_HOME και NDK (φάκελος toolchain στο NDK_BIN).
set -e
cd "$(dirname "$0")/.."
A=android/app/src/main
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_BIN/aarch64-linux-android28-clang" \
RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo build -q --release --lib --features android --target aarch64-linux-android --target-dir target/a
cargo build -q --release --lib --features android --target-dir target/host
mkdir -p $A/jniLibs/arm64-v8a $A/assets
cp target/a/aarch64-linux-android/release/libkbengine.so $A/jniLibs/arm64-v8a/
cp web/model.bin $A/assets/
cd android
gradle -q --console=plain "$@"
