# pixelvoice-android

Standalone **Android** voice dictation app powered by a **Rust** JNI core ([`pixelvoice-core`](https://github.com/one-mb-rai/pixelvoice-core)) and an Android `AccessibilityService` floating overlay.

## Features
- **Zero Keyboard Replacement**: Works alongside any keyboard (Gboard, Samsung Keyboard, SwiftKey, etc.).
- **Input-Focus Floating Mic**: `PixelVoiceAccessibilityService` observes `TYPE_VIEW_FOCUSED` / `TYPE_WINDOW_STATE_CHANGED` (`isEditable && !isPassword`) and displays a draggable `TYPE_ACCESSIBILITY_OVERLAY` (`FLAG_NOT_FOCUSABLE`) mic button.
- **Rust Audio + Rambler Pipeline**: Streams 16kHz `AudioRecord` PCM16 audio via JNI (`nativePushPcm16`), applies Rambler cleanup / voice commands (`"undo"`, `"clear that"`), and injects text via `ACTION_SET_TEXT` (with `ACTION_PASTE` fallback).

## Building
1. Test & cross-check the Rust JNI bridge:
   ```bash
   cargo test --manifest-path rust/Cargo.toml
   cargo check --manifest-path rust/Cargo.toml --target aarch64-linux-android
   ```
2. Build `.so` libraries + Android APK (requires Android NDK, `cargo-ndk`, and Gradle):
   ```bash
   ./build-android.sh
   ```

## Related Repositories
- **Core**: [`one-mb-rai/pixelvoice-core`](https://github.com/one-mb-rai/pixelvoice-core)
- **Windows**: [`one-mb-rai/pixelvoice-windows`](https://github.com/one-mb-rai/pixelvoice-windows)
