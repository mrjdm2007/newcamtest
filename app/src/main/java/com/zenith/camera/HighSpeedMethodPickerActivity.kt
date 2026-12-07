package com.zenith.camera

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
            text = "Each option launches a separate capture attempt. Record a short clip, stop it, and check the reported encoded frame rate. Unsupported methods will show why they were rejected."
            textSize = 12f; setTextColor(0xFFAAAAAA.toInt()); setPadding(0, dp(8), 0, dp(10))
        })
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun option(title: String, desc: String, action: () -> Unit) {
            list.addView(Button(this).apply {
                text = title; isAllCaps = false; textSize = 13f
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(7) })
            list.addView(TextView(this).apply {
                text = desc; textSize = 11f; setTextColor(0xFFAAAAAA.toInt())
                setPadding(dp(5), dp(2), dp(5), dp(2))
            })
        }
        option("1 · Camera2 constrained high-speed", "Uses createConstrainedHighSpeedCaptureSession and a 1080p120 request list.") {
            startActivity(Intent(this, Camera2MethodActivity::class.java).putExtra(Camera2MethodActivity.EXTRA_METHOD, 1))
        }
        option("2 · Camera2 fixed AE 120", "Uses a regular Camera2 recording session with [120,120] AE target FPS range.") {
            startActivity(Intent(this, Camera2MethodActivity::class.java).putExtra(Camera2MethodActivity.EXTRA_METHOD, 2))
        }
        option("3 · Camera2 variable AE to 120", "Uses a regular Camera2 session with an advertised variable AE range ending at 120.") {
            startActivity(Intent(this, Camera2MethodActivity::class.java).putExtra(Camera2MethodActivity.EXTRA_METHOD, 3))
        }
        option("4 · Camera2 manual sensor timing", "Requests AE off and 8.33ms sensor frame duration in a regular recording session.") {
            startActivity(Intent(this, Camera2MethodActivity::class.java).putExtra(Camera2MethodActivity.EXTRA_METHOD, 4))
        }
        option("5 · CameraX high-speed session", "Uses the existing CameraX HighSpeedVideoSessionConfig implementation.") {
            startActivity(Intent(this, HighSpeed120Activity::class.java))
        }
        option("6 · Camera1 OEM high-speed profile", "Uses the legacy camera's QUALITY_HIGH_SPEED_1080P profile only.") {
            startActivity(Intent(this, Camera1HighSpeedActivity::class.java).putExtra(Camera1HighSpeedActivity.EXTRA_METHOD, 6))
        }
        option("7 · Camera1 fixed 120 preview range", "Uses Camera1 only if the HAL exposes an exact fixed [120,120] preview FPS range.") {
            startActivity(Intent(this, Camera1HighSpeedActivity::class.java).putExtra(Camera1HighSpeedActivity.EXTRA_METHOD, 7))
        }
        option("8 · Camera1 variable range to 120", "Uses Camera1 with an advertised variable preview FPS range whose upper bound is 120.") {
            startActivity(Intent(this, Camera1HighSpeedActivity::class.java).putExtra(Camera1HighSpeedActivity.EXTRA_METHOD, 8))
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
