#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

export PATH="$HOME/.cargo/bin:$PATH"

if ! command -v cargo-ndk >/dev/null 2>&1; then
    echo "cargo-ndk not found. Install with: cargo install cargo-ndk"
    echo "Running cargo check --target aarch64-linux-android instead..."
    cargo check --manifest-path rust/Cargo.toml --target aarch64-linux-android
    exit 0
fi

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
    echo "ANDROID_NDK_HOME is not set. Install Android NDK and export ANDROID_NDK_HOME."
    exit 1
fi

JNI_OUT="$ROOT_DIR/app/src/main/jniLibs"
mkdir -p "$JNI_OUT"

cargo ndk -t arm64-v8a -t x86_64 -o "$JNI_OUT" build --manifest-path rust/Cargo.toml --release --features rustls-tls

if [[ -x "./gradlew" ]]; then
    ./gradlew assembleDebug
else
    gradle assembleDebug
fi

echo "Built APK under: app/build/outputs/apk/debug/"
