package com.zenith.camera

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.hardware.Camera
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.CamcorderProfile
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

@Suppress("DEPRECATION")
class CameraDiagnosticsActivity : Activity() {
    private lateinit var output: TextView
    private val reports = linkedMapOf<String, String>()
    private val cameraPermissionRequest = 741

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(Color.rgb(12, 12, 15))
        }
        val title = TextView(this).apply {
            text = "DEVICE CAPABILITY DIAGNOSTICS"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(title)
        val subtitle = TextView(this).apply {
            text = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            textSize = 12f
            setTextColor(0xFFAAAAAA.toInt())
            setPadding(0, 0, 0, dp(12))
        }
        root.addView(subtitle)

        addOption(root, "1 · CAMERA2 METADATA", "Capabilities, AE FPS ranges, high-speed sizes and per-size FPS ranges") { runCamera2() }
        addOption(root, "2 · CAMERA1 / LEGACY", "Rear camera IDs, preview sizes/FPS ranges and OEM high-speed profiles") { runCamera1() }
        addOption(root, "3 · VIDEO ENCODERS", "AVC/HEVC 1920×1080 at 120 fps support and codec limits") { runEncoders() }

        val export = Button(this).apply {
            text = "EXPORT COMBINED REPORT"
            setOnClickListener { shareReport() }
        }
        root.addView(export, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })

        output = TextView(this).apply {
            text = "Choose any of the three tests above. Results stay here until you leave this screen. Run all three, then export the combined report."
            textSize = 12f
            setTextColor(0xFFE6E6E6.toInt())
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(0xFF1B1B20.toInt())
        }
        val scroll = ScrollView(this)
        scroll.addView(output)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
        setContentView(root)
    }

    private fun addOption(parent: LinearLayout, label: String, detail: String, action: () -> String) {
        val button = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener {
                text = "$label · RUNNING"
                isEnabled = false
                Thread {
                    val result = try { action() } catch (t: Throwable) {
                        "TEST ERROR: ${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
                    }
                    runOnUiThread {
                        reports[label] = result
                        output.text = reports.entries.joinToString("\n\n") { (name, body) -> "===== $name =====\n$body" }
                        text = label
                        isEnabled = true
                    }
                }.start()
            }
        }
        parent.addView(button, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        parent.addView(TextView(this).apply {
            text = detail
            textSize = 11f
            setTextColor(0xFFAAAAAA.toInt())
            setPadding(dp(4), 0, dp(4), dp(2))
        })
    }

    private fun requireCameraPermission(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(android.Manifest.permission.CAMERA), cameraPermissionRequest)
        return false
    }

    @SuppressLint("MissingPermission")
    private fun runCamera2(): String {
        if (!requireCameraPermission()) return "Camera permission requested. Tap CAMERA2 METADATA again after granting permission."
        val manager = getSystemService(CameraManager::class.java)
        val out = StringBuilder()
        out.append("DEVICE: ${Build.MANUFACTURER} ${Build.MODEL}\n")
        out.append("CAMERA2 IDs: ${manager.cameraIdList.joinToString()}\n")
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                else -> "UNKNOWN"
            }
            if (facing != "BACK") continue
            out.append("\n--- Camera2 ID $id ($facing) ---\n")
            out.append("Hardware level: ${c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)}\n")
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            out.append("REQUEST_AVAILABLE_CAPABILITIES: ${caps?.joinToString() ?: "NULL"}\n")
            out.append("CONSTRAINED_HIGH_SPEED_VIDEO advertised: ${caps?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) == true}\n")
            val ae = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            out.append("CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES: ${ae?.joinToString { "[${it.lower},${it.upper}]" } ?: "NULL"}\n")
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            if (map == null) {
                out.append("SCALER_STREAM_CONFIGURATION_MAP: NULL\n")
            } else {
                out.append("MediaRecorder output sizes: ${map.getOutputSizes(android.media.MediaRecorder::class.java)?.joinToString() ?: "none"}\n")
                out.append("SurfaceTexture output sizes: ${map.getOutputSizes(android.graphics.SurfaceTexture::class.java)?.joinToString() ?: "none"}\n")
                if (Build.VERSION.SDK_INT >= 23) {
                    val sizes = map.highSpeedVideoSizes
                    out.append("getHighSpeedVideoSizes(): ${sizes?.joinToString() ?: "none"}\n")
                    sizes?.forEach { size ->
                        val ranges = runCatching { map.getHighSpeedVideoFpsRangesFor(size) }.getOrNull()
                        out.append("  $size high-speed FPS ranges: ${ranges?.joinToString { "[${it.lower},${it.upper}]" } ?: "ERROR/none"}\n")
                    }
                }
            }
            out.append("Active array: ${c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)}\n")
            out.append("Pixel array: ${c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)}\n")
            if (Build.VERSION.SDK_INT >= 28) {
                out.append("Physical camera IDs: ${c.physicalCameraIds.joinToString().ifEmpty { "none" }}\n")
            }
            val vendorKeys = c.keys.map { it.name }.filter {
                it.startsWith("com.") || it.startsWith("org.codeaurora.") || it.startsWith("vendor.")
            }
            out.append("Vendor characteristic keys: ${vendorKeys.joinToString().ifEmpty { "none exposed through public API" }}\n")
        }
        return out.toString()
    }

    @SuppressLint("MissingPermission")
    private fun runCamera1(): String {
        if (!requireCameraPermission()) return "Camera permission requested. Tap CAMERA1 / LEGACY again after granting permission."
        val out = StringBuilder()
        val count = Camera.getNumberOfCameras()
        out.append("Camera1 camera count: $count\n")
        for (id in 0 until count) {
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(id, info)
            if (info.facing != Camera.CameraInfo.CAMERA_FACING_BACK) continue
            out.append("\n--- Camera1 rear ID $id ---\n")
            out.append("Orientation: ${info.orientation}\n")
            var camera: Camera? = null
            try {
                camera = Camera.open(id)
                val p = camera.parameters
                out.append("Preview sizes: ${p.supportedPreviewSizes?.joinToString() ?: "none"}\n")
                out.append("Supported preview FPS ranges (thousandths): ${p.supportedPreviewFpsRange?.joinToString { "[${it[0]},${it[1]}]" } ?: "none"}\n")
                out.append("Supported video sizes: ${p.supportedVideoSizes?.joinToString() ?: "not reported"}\n")
                out.append("Preferred preview size: ${p.preferredPreviewSizeForVideo}\n")
                out.append("Video stabilization supported: ${p.isVideoStabilizationSupported}\n")
            } catch (t: Throwable) {
                out.append("Camera1 open/query failed: ${t.javaClass.simpleName}: ${t.message}\n")
            } finally {
                runCatching { camera?.release() }
            }
            val high = if (CamcorderProfile.hasProfile(id, CamcorderProfile.QUALITY_HIGH_SPEED_1080P))
                runCatching { CamcorderProfile.get(id, CamcorderProfile.QUALITY_HIGH_SPEED_1080P) }.getOrNull()
            else null
            out.append("QUALITY_HIGH_SPEED_1080P profile: ")
            out.append(if (high == null) "NOT ADVERTISED" else
                "${high.videoFrameWidth}x${high.videoFrameHeight} @ ${high.videoFrameRate}fps, codec=${high.videoCodec}, bitrate=${high.videoBitRate}")
            out.append("\n")
            val normal = if (CamcorderProfile.hasProfile(id, CamcorderProfile.QUALITY_1080P))
                runCatching { CamcorderProfile.get(id, CamcorderProfile.QUALITY_1080P) }.getOrNull()
            else null
            out.append("QUALITY_1080P profile: ")
            out.append(if (normal == null) "NOT ADVERTISED" else "${normal.videoFrameWidth}x${normal.videoFrameHeight} @ ${normal.videoFrameRate}fps")
            out.append("\n")
        }
        return out.toString()
    }

    private fun runEncoders(): String {
        val out = StringBuilder()
        out.append("Requested target: 1920x1080 @ 120fps\n")
        out.append("Codec list: ALL_CODECS\n")
        val codecs = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        var found = 0
        for (codec in codecs) {
            if (!codec.isEncoder) continue
            for (mime in codec.supportedTypes) {
                if (mime != MediaFormat.MIMETYPE_VIDEO_AVC && mime != MediaFormat.MIMETYPE_VIDEO_HEVC) continue
                val caps = runCatching { codec.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                val video = caps.videoCapabilities ?: continue
                val sizeOk = runCatching { video.areSizeAndRateSupported(1920, 1080, 120.0) }.getOrDefault(false)
                val rates = runCatching { video.getSupportedFrameRatesFor(1920, 1080) }.getOrNull()
                out.append("\n--- ${codec.name} / $mime ---\n")
                out.append("Hardware accelerated: ${if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else "API<29"}\n")
                out.append("Software only: ${if (Build.VERSION.SDK_INT >= 29) codec.isSoftwareOnly else "API<29"}\n")
                out.append("1920x1080 size supported: ${runCatching { video.isSizeSupported(1920,1080) }.getOrDefault(false)}\n")
                out.append("1080p frame-rate range: ${rates ?: "unavailable"}\n")
                out.append("areSizeAndRateSupported(1920,1080,120): $sizeOk\n")
                out.append("Width alignment: ${video.widthAlignment}, height alignment: ${video.heightAlignment}\n")
                out.append("Bitrate range: ${video.bitrateRange}\n")
                if (Build.VERSION.SDK_INT >= 29) {
                    val points = video.supportedPerformancePoints
                    out.append("Performance points: ${points?.joinToString() ?: "none reported"}\n")
                }
                found++
            }
        }
        out.append("\nAVC/HEVC encoder entries examined: $found\n")
        out.append("NOTE: encoder capability is not proof the camera sensor/HAL can deliver 120 unique frames per second.\n")
        return out.toString()
    }

    private fun shareReport() {
        val report = buildString {
            append("ZENITH CAMERA DIAGNOSTIC REPORT\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            if (reports.isEmpty()) append("\nNo tests have been run.")
            else reports.forEach { (name, body) -> append("\n\n===== $name =====\n$body") }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Zenith camera capability diagnostic report")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(intent, "Share diagnostic report"))
    }
}
