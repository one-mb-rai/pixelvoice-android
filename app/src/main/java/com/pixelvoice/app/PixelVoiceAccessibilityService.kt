package com.pixelvoice.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class PixelVoiceAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var floatingView: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private val isRecording = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var lastFocusedNode: AccessibilityNodeInfo? = null
    private var previousTextSnapshot: String? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val prefs = getSharedPreferences("pixelvoice_prefs", Context.MODE_PRIVATE)
        val configJson = prefs.getString("config_json", "") ?: ""
        RustCore.nativeInit(configJson)
        setupFloatingIcon()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val focusedNode = findFocusedEditableNode(event)
        if (focusedNode != null) {
            lastFocusedNode = focusedNode
            val bounds = Rect()
            focusedNode.getBoundsInScreen(bounds)
            val resp = BridgeResponse.fromJson(
                RustCore.nativeOnFocusChanged(
                    isEditable = true,
                    isPassword = focusedNode.isPassword,
                    appId = focusedNode.packageName?.toString().orEmpty(),
                    hint = focusedNode.hintText?.toString().orEmpty(),
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                )
            )
            applyBridgeResponse(resp)
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
        ) {
            val resp = BridgeResponse.fromJson(
                RustCore.nativeOnFocusChanged(
                    isEditable = false,
                    isPassword = false,
                    appId = event.packageName?.toString().orEmpty(),
                    hint = "",
                    left = 0,
                    top = 0,
                    right = 0,
                    bottom = 0,
                )
            )
            applyBridgeResponse(resp)
        }
    }

    override fun onInterrupt() {
        stopAudioRecording()
    }

    override fun onDestroy() {
        stopAudioRecording()
        floatingView?.let {
            runCatching { windowManager.removeViewImmediate(it) }
        }
        floatingView = null
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun findFocusedEditableNode(event: AccessibilityEvent): AccessibilityNodeInfo? {
        val rootFocus = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (rootFocus != null && rootFocus.isEditable && rootFocus.isEnabled) {
            return rootFocus
        }
        val source = event.source
        if (source != null && source.isEditable && source.isEnabled && source.isFocused) {
            return source
        }
        return null
    }

    private fun setupFloatingIcon() {
        val density = resources.displayMetrics.density
        val sizePx = (56 * density).toInt()

        val icon = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.WHITE)
            setPadding((14 * density).toInt(), (14 * density).toInt(), (14 * density).toInt(), (14 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E85D2A"))
                setStroke((2 * density).toInt(), Color.WHITE)
            }
            elevation = 10 * density
            visibility = View.GONE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - sizePx - (16 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.55f).toInt()
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        icon.setOnTouchListener { _, motionEvent ->
            when (motionEvent.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = motionEvent.rawX
                    initialTouchY = motionEvent.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (motionEvent.rawX - initialTouchX).toInt()
                    val dy = (motionEvent.rawY - initialTouchY).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(icon, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onFloatingMicTapped()
                    }
                    true
                }
                else -> false
            }
        }

        floatingView = icon
        layoutParams = params
        windowManager.addView(icon, params)
    }

    private fun onFloatingMicTapped() {
        val prefs = getSharedPreferences("pixelvoice_prefs", Context.MODE_PRIVATE)
        prefs.getString("config_json", null)?.let { RustCore.nativeUpdateConfig(it) }

        val resp = BridgeResponse.fromJson(RustCore.nativeOnMicTapped())
        applyBridgeResponse(resp)

        when (resp.action) {
            "start_audio" -> startAudioRecording()
            "stop_and_transcribe" -> stopAndTranscribe()
        }
    }

    private fun startAudioRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, "Grant Microphone permission in PixelVoice", Toast.LENGTH_SHORT).show()
            return
        }
        if (isRecording.getAndSet(true)) return

        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(3200)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf,
        )
        audioRecord = recorder
        recorder.startRecording()

        worker.execute {
            val chunk = ShortArray(1024)
            while (isRecording.get()) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read > 0) {
                    val slice = if (read == chunk.size) chunk else chunk.copyOf(read)
                    RustCore.nativePushPcm16(slice)
                }
            }
        }
    }

    private fun stopAndTranscribe() {
        stopAudioRecording()
        worker.execute {
            val resp = BridgeResponse.fromJson(RustCore.nativeFinishAndTranscribe())
            mainHandler.post {
                applyBridgeResponse(resp)
                when (resp.action) {
                    "inject_text" -> resp.text?.let { injectTextIntoFocusedField(it) }
                    "undo" -> undoLastInjection()
                    "clear" -> clearFocusedField()
                    "error" -> Toast.makeText(
                        this,
                        resp.error ?: "Transcription error",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun stopAudioRecording() {
        if (!isRecording.getAndSet(false)) return
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
    }

    private fun applyBridgeResponse(resp: BridgeResponse) {
        val icon = floatingView ?: return
        icon.visibility = if (resp.showFloatingIcon) View.VISIBLE else View.GONE
        val bg = icon.background as? GradientDrawable ?: return
        val colorHex = when (resp.status) {
            "listening" -> "#D32F2F"
            "processing" -> "#FB8C00"
            "error" -> "#880E4F"
            else -> "#E85D2A"
        }
        bg.setColor(Color.parseColor(colorHex))
    }

    private fun injectTextIntoFocusedField(text: String) {
        if (text.isEmpty()) return
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: lastFocusedNode
            ?: return

        val existing = node.text?.toString().orEmpty()
        val hint = node.hintText?.toString().orEmpty()
        val base = if (existing == hint) "" else existing
        previousTextSnapshot = base

        val separator = if (base.isNotEmpty() && !base.endsWith(" ") && !base.endsWith("\n")) " " else ""
        val updated = base + separator + text

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("PixelVoice", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
    }

    private fun undoLastInjection() {
        val snapshot = previousTextSnapshot ?: return
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: lastFocusedNode
            ?: return
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, snapshot)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        previousTextSnapshot = null
    }

    private fun clearFocusedField() {
        val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: lastFocusedNode
            ?: return
        previousTextSnapshot = node.text?.toString().orEmpty()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }
}
