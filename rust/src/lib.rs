use std::sync::{Mutex, OnceLock};

use jni::objects::{JClass, JShortArray, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNI_TRUE};
use jni::JNIEnv;
use pixelvoice_core::{
    rewrite_text, transcribe_and_refine, AppConfig, AudioBuffer, HostAction, InputTargetInfo,
    OverlayController, OverlayState, RewriteTone, TargetRect, VoiceCommand,
};
use serde::Serialize;

#[derive(Debug, Serialize)]
struct BridgeResponse {
    show_floating_icon: bool,
    state: OverlayState,
    action: String,
    text: Option<String>,
    error: Option<String>,
}

struct AndroidBridge {
    controller: OverlayController,
    buffer: AudioBuffer,
}

impl AndroidBridge {
    fn new(config: AppConfig) -> Self {
        Self {
            controller: OverlayController::new(config),
            buffer: AudioBuffer::new(),
        }
    }

    fn response(&self, action: &str, text: Option<String>, error: Option<String>) -> BridgeResponse {
        BridgeResponse {
            show_floating_icon: self.controller.should_show_floating_icon(),
            state: self.controller.state().clone(),
            action: action.to_string(),
            text,
            error,
        }
    }
}

static BRIDGE: OnceLock<Mutex<AndroidBridge>> = OnceLock::new();

fn bridge() -> &'static Mutex<AndroidBridge> {
    BRIDGE.get_or_init(|| Mutex::new(AndroidBridge::new(AppConfig::default())))
}

fn action_label(action: &HostAction) -> &'static str {
    match action {
        HostAction::HideOverlay => "hide_overlay",
        HostAction::ShowOverlayIdle => "show_overlay",
        HostAction::StartAudioCapture => "start_audio",
        HostAction::StopAudioCaptureAndTranscribe => "stop_and_transcribe",
        HostAction::InjectText { .. } => "inject_text",
        HostAction::UndoLastEdit => "undo",
        HostAction::ClearFocusedField => "clear",
        HostAction::ShowError { .. } => "error",
    }
}

fn to_json_jstring<'local>(env: &mut JNIEnv<'local>, resp: &BridgeResponse) -> jstring {
    let serialized = serde_json::to_string(resp).unwrap_or_else(|e| {
        format!(r#"{{"show_floating_icon":false,"action":"error","error":"{e}"}}"#)
    });
    env.new_string(serialized)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn read_jstring(env: &mut JNIEnv<'_>, s: JString<'_>) -> String {
    env.get_string(&s)
        .map(|js| js.to_string_lossy().into_owned())
        .unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeInit<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    config_json: JString<'local>,
) -> jstring {
    let raw = read_jstring(&mut env, config_json);
    let cfg = AppConfig::from_json_or_default(&raw).unwrap_or_default();
    let resp = if let Ok(mut guard) = bridge().lock() {
        let action = guard.controller.update_config(cfg);
        guard.response(action_label(&action), None, None)
    } else {
        BridgeResponse {
            show_floating_icon: false,
            state: OverlayState::Hidden,
            action: "error".into(),
            text: None,
            error: Some("bridge lock poisoned".into()),
        }
    };
    to_json_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeUpdateConfig<'local>(
    env: JNIEnv<'local>,
    class: JClass<'local>,
    config_json: JString<'local>,
) -> jstring {
    Java_com_pixelvoice_app_RustCore_nativeInit(env, class, config_json)
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeOnFocusChanged<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    is_editable: jboolean,
    is_password: jboolean,
    app_id: JString<'local>,
    hint: JString<'local>,
    left: jint,
    top: jint,
    right: jint,
    bottom: jint,
) -> jstring {
    let target = InputTargetInfo {
        is_editable: is_editable == JNI_TRUE,
        is_password: is_password == JNI_TRUE,
        app_id: read_jstring(&mut env, app_id),
        field_hint: read_jstring(&mut env, hint),
        rect: if right > left && bottom > top {
            Some(TargetRect {
                left,
                top,
                right,
                bottom,
            })
        } else {
            None
        },
    };

    let resp = if let Ok(mut guard) = bridge().lock() {
        let action = guard.controller.on_focus_changed(target);
        guard.response(action_label(&action), None, None)
    } else {
        BridgeResponse {
            show_floating_icon: false,
            state: OverlayState::Hidden,
            action: "error".into(),
            text: None,
            error: Some("bridge lock poisoned".into()),
        }
    };
    to_json_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeOnMicTapped<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let resp = if let Ok(mut guard) = bridge().lock() {
        let action = guard.controller.on_mic_tapped();
        if matches!(action, HostAction::StartAudioCapture) {
            guard.buffer.clear();
        }
        guard.response(action_label(&action), None, None)
    } else {
        BridgeResponse {
            show_floating_icon: false,
            state: OverlayState::Hidden,
            action: "error".into(),
            text: None,
            error: Some("bridge lock poisoned".into()),
        }
    };
    to_json_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativePushPcm16<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    samples: JShortArray<'local>,
) -> jfloat {
    let Ok(len) = env.get_array_length(&samples) else {
        return 0.0;
    };
    if len <= 0 {
        return 0.0;
    }
    let mut buf = vec![0i16; len as usize];
    if env.get_short_array_region(&samples, 0, &mut buf).is_err() {
        return 0.0;
    }
    if let Ok(mut guard) = bridge().lock() {
        let (lvl, total) = guard.buffer.push_samples(&buf);
        guard.controller.on_audio_progress(lvl, total);
        lvl
    } else {
        0.0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeFinishAndTranscribe<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let (pcm16, cfg) = if let Ok(guard) = bridge().lock() {
        (guard.buffer.take_samples(), guard.controller.config().clone())
    } else {
        (Vec::new(), AppConfig::default())
    };

    let result = transcribe_and_refine(&pcm16, &cfg);

    let resp = if let Ok(mut guard) = bridge().lock() {
        match result {
            Ok(VoiceCommand::Undo) => {
                guard.controller.on_transcription_finished();
                guard.response("undo", None, None)
            }
            Ok(VoiceCommand::ClearAll) => {
                guard.controller.on_transcription_finished();
                guard.response("clear", None, None)
            }
            Ok(VoiceCommand::Text(text)) => {
                guard.controller.on_transcription_finished();
                guard.response("inject_text", Some(text), None)
            }
            Err(err) => {
                let msg = err.to_string();
                guard.controller.on_transcription_error(&msg);
                guard.response("error", None, Some(msg))
            }
        }
    } else {
        BridgeResponse {
            show_floating_icon: false,
            state: OverlayState::Hidden,
            action: "error".into(),
            text: None,
            error: Some("bridge lock poisoned".into()),
        }
    };
    to_json_jstring(&mut env, &resp)
}

#[no_mangle]
pub extern "system" fn Java_com_pixelvoice_app_RustCore_nativeRewriteText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    text: JString<'local>,
    tone: JString<'local>,
) -> jstring {
    let input = read_jstring(&mut env, text);
    let tone_str = read_jstring(&mut env, tone).to_ascii_lowercase();
    let parsed_tone = match tone_str.as_str() {
        "professional" => RewriteTone::Professional,
        "casual" => RewriteTone::Casual,
        "concise" => RewriteTone::Concise,
        "emotive" => RewriteTone::Emotive,
        _ => RewriteTone::Proofread,
    };

    let cfg = bridge()
        .lock()
        .map(|g| g.controller.config().clone())
        .unwrap_or_default();

    let resp = match rewrite_text(&input, parsed_tone, &cfg) {
        Ok(rewritten) => BridgeResponse {
            show_floating_icon: bridge()
                .lock()
                .map(|g| g.controller.should_show_floating_icon())
                .unwrap_or(false),
            state: bridge()
                .lock()
                .map(|g| g.controller.state().clone())
                .unwrap_or(OverlayState::Hidden),
            action: "inject_text".into(),
            text: Some(rewritten),
            error: None,
        },
        Err(err) => BridgeResponse {
            show_floating_icon: false,
            state: OverlayState::Hidden,
            action: "error".into(),
            text: None,
            error: Some(err.to_string()),
        },
    };
    to_json_jstring(&mut env, &resp)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bridge_lifecycle_shows_and_hides_floating_icon() {
        let mut b = AndroidBridge::new(AppConfig::default());
        let act = b.controller.on_focus_changed(InputTargetInfo {
            is_editable: true,
            is_password: false,
            app_id: "com.whatsapp".into(),
            field_hint: "Message".into(),
            rect: None,
        });
        assert_eq!(action_label(&act), "show_overlay");
        assert!(b.controller.should_show_floating_icon());

        let tap = b.controller.on_mic_tapped();
        assert_eq!(action_label(&tap), "start_audio");
    }
}
