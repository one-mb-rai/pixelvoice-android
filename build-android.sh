#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

export PATH="$HOME/.cargo/bin:$PATH"

if [[ -z "${ANDROID_HOME:-}" ]] && [[ -d "$HOME/Android/Sdk" ]]; then
    export ANDROID_HOME="$HOME/Android/Sdk"
fi

if [[ -z "${ANDROID_NDK_HOME:-}" ]] && [[ -n "${ANDROID_HOME:-}" ]] && [[ -d "$ANDROID_HOME/ndk" ]]; then
    LATEST_NDK="$(ls -1d "$ANDROID_HOME/ndk/"* 2>/dev/null | sort -V | tail -n 1 || true)"
    if [[ -n "$LATEST_NDK" ]]; then
        export ANDROID_NDK_HOME="$LATEST_NDK"
    fi
fi

if ! command -v cargo-ndk >/dev/null 2>&1; then
    echo "cargo-ndk not found. Install with: cargo install cargo-ndk"
    echo "Running cargo check --target aarch64-linux-android instead..."
    cargo check --manifest-path rust/Cargo.toml --target aarch64-linux-android
    exit 0
fi

if [[ -z "${ANDROID_NDK_HOME:-}" ]] || [[ ! -d "$ANDROID_NDK_HOME" ]]; then
    echo "ANDROID_NDK_HOME is not set or missing. Install Android NDK and export ANDROID_NDK_HOME."
    exit 1
fi

echo "Using ANDROID_NDK_HOME=$ANDROID_NDK_HOME"
JNI_OUT="$ROOT_DIR/app/src/main/jniLibs"
mkdir -p "$JNI_OUT"

(cd "$ROOT_DIR/rust" && cargo ndk -t arm64-v8a -t x86_64 -o "$JNI_OUT" build --release --features rustls-tls)

if [[ -x "./gradlew" ]]; then
    ./gradlew assembleDebug
else
    gradle assembleDebug
fi

echo "Built APK under: app/build/outputs/apk/debug/"
