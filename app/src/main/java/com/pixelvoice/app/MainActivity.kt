package com.pixelvoice.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        Toast.makeText(
            this,
            if (granted) "Microphone permission granted" else "Microphone permission required",
            Toast.LENGTH_SHORT,
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("pixelvoice_prefs", Context.MODE_PRIVATE)
        val existingJson = prefs.getString("config_json", "{}") ?: "{}"
        val existing = runCatching { JSONObject(existingJson) }.getOrElse { JSONObject() }

        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val title = TextView(this).apply {
            text = "PixelVoice Standalone"
            textSize = 22f
        }
        val subtitle = TextView(this).apply {
            text = "Floating mic appears automatically whenever any text input is focused — no keyboard switch needed."
        }

        val micBtn = Button(this).apply {
            text = "1. Grant Microphone Permission"
            setOnClickListener {
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.RECORD_AUDIO,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    Toast.makeText(this@MainActivity, "Already granted", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val accBtn = Button(this).apply {
            text = "2. Enable Accessibility Floating Service"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val backendSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("gemini", "open_ai_compatible", "mock"),
            )
            val cur = existing.optString("backend", "gemini")
            val idx = listOf("gemini", "open_ai_compatible", "mock").indexOf(cur)
            if (idx >= 0) setSelection(idx)
        }

        val ramblerSwitch = Switch(this).apply {
            text = "Rambler Natural Voice Cleanup"
            isChecked = existing.optString("mode", "rambler") != "verbatim"
        }

        val apiKeyInput = EditText(this).apply {
            hint = "Gemini / OpenAI API Key"
            setText(existing.optString("api_key", ""))
        }

        val saveBtn = Button(this).apply {
            text = "Save Settings"
            setOnClickListener {
                val json = JSONObject().apply {
                    put("backend", backendSpinner.selectedItem.toString())
                    put("mode", if (ramblerSwitch.isChecked) "rambler" else "verbatim")
                    put("api_key", apiKeyInput.text.toString().trim())
                }.toString()
                prefs.edit().putString("config_json", json).apply()
                RustCore.nativeUpdateConfig(json)
                Toast.makeText(this@MainActivity, "Saved to Rust Core", Toast.LENGTH_SHORT).show()
            }
        }

        val testInput = EditText(this).apply {
            hint = "Tap here to test the floating mic icon"
            minLines = 3
        }

        container.addView(title)
        container.addView(subtitle)
        container.addView(micBtn)
        container.addView(accBtn)
        container.addView(backendSpinner)
        container.addView(ramblerSwitch)
        container.addView(apiKeyInput)
        container.addView(saveBtn)
        container.addView(testInput)

        setContentView(ScrollView(this).apply { addView(container) })
    }
}
