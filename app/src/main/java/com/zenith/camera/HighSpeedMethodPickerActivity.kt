package com.zenith.camera

import android.app.Activity
import android.content.Intent
import android.graphics.Color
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
        list.addView(Button(this).apply {
            text = "DEVICE CAPABILITY DIAGNOSTICS"
            setOnClickListener { startActivity(Intent(this@HighSpeedMethodPickerActivity, CameraDiagnosticsActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
}
