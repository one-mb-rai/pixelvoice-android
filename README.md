# pixelvoice-android

Standalone **Android** voice dictation app powered by a **Rust** JNI core ([`pixelvoice-core`](https://github.com/one-mb-rai/pixelvoice-core)) and an Android `AccessibilityService` floating overlay.

## Features
- **Zero Keyboard Replacement**: Works alongside any keyboard (Gboard, PixelBoard, Samsung Keyboard, SwiftKey, etc.).
- **Input-Focus Floating Mic**: `PixelVoiceAccessibilityService` observes `TYPE_VIEW_FOCUSED` / `TYPE_WINDOW_STATE_CHANGED` (`isEditable && !isPassword`) and displays a draggable `TYPE_ACCESSIBILITY_OVERLAY` (`FLAG_NOT_FOCUSABLE`) mic button.
- **Rust Audio + Rambler Pipeline**: Streams 16kHz `AudioRecord` PCM16 audio via JNI (`nativePushPcm16`), applies Rambler cleanup / voice commands (`"undo"`, `"clear that"`), and injects text via `ACTION_SET_TEXT` (with `ACTION_PASTE` fallback).

## Building & Installing

### Prerequisites
- Rust toolchain with `aarch64-linux-android` / `x86_64-linux-android` targets
- `cargo-ndk` (`cargo install cargo-ndk`)
- Android SDK (`ANDROID_HOME`) + Android NDK (`ANDROID_NDK_HOME`, auto-detected from `$ANDROID_HOME/ndk/` by `build-android.sh`)
- JDK 21 (uses included Gradle 9.6.0 wrapper `./gradlew` and AGP 9.5.3)

### Build Rust JNI `.so` Libraries + Debug APK
```bash
./build-android.sh
```
The compiled APK is output to `app/build/outputs/apk/debug/app-debug.apk`.

### Install on Device via ADB
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Run Rust JNI Unit Tests & Cross-Check
```bash
cargo test --manifest-path rust/Cargo.toml
cargo check --manifest-path rust/Cargo.toml --target aarch64-linux-android
```

## Related Repositories
- **Core**: [`one-mb-rai/pixelvoice-core`](https://github.com/one-mb-rai/pixelvoice-core)
- **Windows**: [`one-mb-rai/pixelvoice-windows`](https://github.com/one-mb-rai/pixelvoice-windows)
