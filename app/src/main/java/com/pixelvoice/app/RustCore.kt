package com.pixelvoice.app

import org.json.JSONObject

data class BridgeResponse(
    val showFloatingIcon: Boolean,
    val status: String,
    val action: String,
    val text: String?,
    val error: String?,
) {
    companion object {
        fun fromJson(raw: String): BridgeResponse {
            val obj = JSONObject(raw)
            val stateObj = obj.optJSONObject("state")
            return BridgeResponse(
                showFloatingIcon = obj.optBoolean("show_floating_icon", false),
                status = stateObj?.optString("status", "hidden") ?: "hidden",
                action = obj.optString("action", "hide_overlay"),
                text = if (obj.isNull("text")) null else obj.optString("text"),
                error = if (obj.isNull("error")) null else obj.optString("error"),
            )
        }
    }
}

object RustCore {
    init {
        System.loadLibrary("pixelvoice_android")
    }

    external fun nativeInit(configJson: String): String
    external fun nativeUpdateConfig(configJson: String): String
    external fun nativeOnFocusChanged(
        isEditable: Boolean,
        isPassword: Boolean,
        appId: String,
        hint: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): String

    external fun nativeOnMicTapped(): String
    external fun nativePushPcm16(samples: ShortArray): Float
    external fun nativeFinishAndTranscribe(): String
    external fun nativeRewriteText(text: String, tone: String): String
}
