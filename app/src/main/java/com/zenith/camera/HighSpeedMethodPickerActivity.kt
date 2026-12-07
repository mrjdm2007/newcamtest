package com.zenith.camera

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class HighSpeedMethodPickerActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(0xFF0C0C0F.toInt())
        }
        root.addView(TextView(this).apply {
            text = "1080p · 120 FPS METHOD LAB"
            textSize = 18f; setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "15 NEW DIRECT-ENCODER EXPERIMENTS. The previous eight Camera1/Camera2/CameraX + MediaRecorder methods are retired and are not selectable here. These tests use a direct MediaCodec input surface instead. The camera sensor still uses Android's public Camera2 stream, so encoder settings cannot force a sensor rate the HAL does not deliver."
            textSize = 12f; setTextColor(0xFFAAAAAA.toInt()); setPadding(0, dp(8), 0, dp(10))
        })
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val methods = listOf(
            "AVC hardware · default surface encoder" to "Direct AVC hardware encoder, 1080p120 format request.",
            "HEVC hardware · default surface encoder" to "Direct HEVC hardware encoder, separate codec path.",
            "AVC High profile" to "AVC High profile if the encoder advertises it at 1080p120.",
            "HEVC Main profile" to "HEVC Main profile if supported at the requested size and rate.",
            "AVC constant bitrate" to "AVC with CBR mode; isolates rate-control behavior.",
            "AVC variable bitrate" to "AVC with VBR mode; separate rate-control configuration.",
            "AVC constant-quality mode" to "AVC CQ mode, only if the encoder exposes it.",
            "HEVC constant bitrate" to "HEVC with CBR mode.",
            "HEVC variable bitrate" to "HEVC with VBR mode.",
            "HEVC constant-quality mode" to "HEVC CQ mode, only if exposed.",
            "AVC low-latency mode" to "Requests the codec low-latency operating mode.",
            "HEVC low-latency mode" to "Requests HEVC low-latency operating mode.",
            "AVC 240fps operating-rate hint" to "Requests 120fps output with a 240fps codec operating-rate hint.",
            "HEVC 240fps operating-rate hint" to "Same higher operating-rate hint on the HEVC encoder.",
            "AVC software encoder fallback" to "Tests a software AVC encoder separately from hardware codecs."
        )
        methods.forEachIndexed { index, pair ->
            list.addView(Button(this).apply {
                text = "${index + 1} · ${pair.first}"
                isAllCaps = false; textSize = 13f
                setOnClickListener {
                    startActivity(Intent(this@HighSpeedMethodPickerActivity, CodecMethodLabActivity::class.java)
                        .putExtra(CodecMethodLabActivity.EXTRA_METHOD, index + 1))
                }
            }, LinearLayout.LayoutParams(-1, dp(49)).apply { topMargin = dp(7) })
            list.addView(TextView(this).apply {
                text = pair.second; textSize = 11f; setTextColor(0xFFAAAAAA.toInt())
                setPadding(dp(5), dp(2), dp(5), dp(2))
            })
        }

        val extraMethods = listOf(
            "AE target 120–120 fps", "AE target 60–120 fps", "Highest advertised AE range",
            "AE mode ON", "AE lock OFF", "Antibanding 50Hz", "Antibanding 60Hz",
            "Video stabilization ON", "Optical stabilization ON", "Noise reduction OFF",
            "Noise reduction FAST", "Edge enhancement OFF", "Edge enhancement FAST",
            "Tone mapping FAST", "Hot-pixel correction OFF"
        )
        list.addView(TextView(this).apply {
            text = "15 ADDITIONAL CAMERA2 CAPTURE-REQUEST EXPERIMENTS"
            textSize = 16f; setTextColor(Color.WHITE); setPadding(0, dp(18), 0, dp(6))
        })
        list.addView(TextView(this).apply {
            text = "Different camera capture-request controls, not more encoder presets. Each reports whether the device advertises the requested key or FPS range."
            textSize = 11f; setTextColor(0xFFAAAAAA.toInt()); setPadding(0, 0, 0, dp(8))
        })
        extraMethods.forEachIndexed { index, name ->
            list.addView(Button(this).apply {
                text = "\${index + 16} · $name"
                isAllCaps = false; textSize = 13f
                setOnClickListener {
                    startActivity(Intent(this@HighSpeedMethodPickerActivity, CodecMethodLabActivity::class.java)
                        .putExtra(CodecMethodLabActivity.EXTRA_METHOD, index + 16))
                }
            }, LinearLayout.LayoutParams(-1, dp(49)).apply { topMargin = dp(7) })
        }
        list.addView(TextView(this).apply {
            text = "CAMERA ID TEST MODE · ID 5 ONWARDS"
            textSize = 16f; setTextColor(Color.WHITE); setPadding(0, dp(22), 0, dp(6))
        })
        list.addView(TextView(this).apply {
            text = "Includes numeric camera IDs ≥5 and any camera at list position ≥5. Each listed camera gets all 30 tests."
            textSize = 11f; setTextColor(0xFFAAAAAA.toInt()); setPadding(0, 0, 0, dp(8))
        })
        val manager = getSystemService(CameraManager::class.java)
        val eligible = runCatching {
            manager.cameraIdList.withIndex().filter { it.index >= 5 || (it.value.toIntOrNull()?.let { n -> n >= 5 } == true) }
        }.getOrDefault(emptyList())
        if (eligible.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "No camera IDs meet the 5+ ID/list-position rule on this device."
                textSize = 12f; setTextColor(0xFFFFCC80.toInt()); setPadding(0, dp(8), 0, dp(8))
            })
        }
        eligible.forEach { indexed ->
            val id = indexed.value
            val facing = runCatching {
                when (manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                    CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                }
            }.getOrDefault("UNKNOWN")
            list.addView(TextView(this).apply {
                text = "CAMERA ID $id · list position \${indexed.index} · $facing"
                textSize = 14f; setTextColor(0xFF80CBC4.toInt()); setPadding(0, dp(14), 0, dp(4))
            })
            val allNames = methods.map { it.first } + extraMethods
            allNames.forEachIndexed { index, name ->
                list.addView(Button(this).apply {
                    text = "ID $id · TEST \${index + 1} · $name"
                    isAllCaps = false; textSize = 11f
                    setOnClickListener {
                        startActivity(Intent(this@HighSpeedMethodPickerActivity, CodecMethodLabActivity::class.java)
                            .putExtra(CodecMethodLabActivity.EXTRA_METHOD, index + 1)
                            .putExtra(CodecMethodLabActivity.EXTRA_CAMERA_ID, id))
                    }
                }, LinearLayout.LayoutParams(-1, dp(43)).apply { topMargin = dp(5) })
            }
        }
        list.addView(Button(this).apply {
            text = "DEVICE CAPABILITY DIAGNOSTICS"
            setOnClickListener { startActivity(Intent(this@HighSpeedMethodPickerActivity, CameraDiagnosticsActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
}
