package com.zenith.camera

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.CamcorderProfile
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.view.Surface
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap

@Suppress("DEPRECATION")
class CameraDiagnosticsActivity : Activity() {
    private lateinit var output: TextView
    private val reports = ConcurrentHashMap<String, String>()
    private val cameraPermissionRequest = 741

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            setBackgroundColor(0xFF0C0C0F.toInt())
        }
        root.addView(TextView(this).apply {
            text = "DEVICE CAPABILITY DIAGNOSTICS"
            textSize = 17f
            setTextColor(-1)
            setPadding(0, 0, 0, dp(8))
        })
        root.addView(TextView(this).apply {
            text = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
            textSize = 12f
            setTextColor(0xFFAAAAAA.toInt())
            setPadding(0, 0, 0, dp(12))
        })

        addOption(root, "1 · CAMERA2 CAPABILITIES", "Hardware level, capability flags, AE FPS ranges, high-speed sizes/ranges") { runCamera2() }
        addOption(root, "2 · CAMERA1 / LEGACY", "Legacy rear IDs, preview/video sizes, FPS ranges and Camera1 profiles") { runCamera1() }
        addOption(root, "3 · VIDEO ENCODERS", "AVC/HEVC encoders, 1080p120 size/rate support, hardware status and performance points") { runEncoders() }
        addOption(root, "4 · CAMCORDER PROFILE SWEEP", "Checks standard and OEM high-speed 720p/1080p profiles for every camera index") { runProfiles() }
        addOption(root, "5 · SENSOR / STREAM TIMINGS", "Output formats, 1080p minimum frame duration and stall duration from Camera2") { runStreamTimings() }
        addOption(root, "6 · CAMERA / VENDOR KEY AUDIT", "All camera IDs, logical-to-physical IDs, public request/result keys and exposed vendor keys") { runKeyAudit() }
        addOption(root, "7 · OEM CUSTOM SESSION ACCESS AUDIT", "Checks whether this app is installed as a system app and whether the runtime exposes the OEM custom-session entry point") { runOemAccessAudit() }

        root.addView(Button(this).apply {
            text = "EXPORT COMBINED REPORT"
            setOnClickListener { shareReport() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })

        output = TextView(this).apply {
            text = "Run any or all six tests. Results are retained on this screen. Run all six and export the combined report."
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
        parent.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener {
                isEnabled = false
                text = "$label · RUNNING"
                Thread {
                    val result = try { action() } catch (t: Throwable) {
                        "TEST ERROR: ${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
                    }
                    reports[label] = result
                    runOnUiThread {
                        output.text = reports.entries.sortedBy { it.key }.joinToString("\n\n") { (name, body) -> "===== $name =====\n$body" }
                        text = label
                        isEnabled = true
                    }
                }.start()
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        parent.addView(TextView(this).apply {
            text = detail
            textSize = 11f
            setTextColor(0xFFAAAAAA.toInt())
            setPadding(dp(4), 0, dp(4), dp(2))
        })
    }

    private fun hasCameraPermission(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(android.Manifest.permission.CAMERA), cameraPermissionRequest)
        return false
    }

    @SuppressLint("MissingPermission")
    private fun runCamera2(): String {
        if (!hasCameraPermission()) return "Camera permission requested. Tap this test again after granting permission."
        val manager = getSystemService(CameraManager::class.java)
        val out = StringBuilder("Camera2 IDs: ${manager.cameraIdList.joinToString()}\n")
        for (id in manager.cameraIdList) {
            val c = manager.getCameraCharacteristics(id)
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                else -> "UNKNOWN"
            }
            if (facing != "BACK") continue
            out.append("\n--- Rear Camera2 ID $id ---\n")
            out.append("Facing=$facing, hardwareLevel=${c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)}\n")
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            out.append("REQUEST_AVAILABLE_CAPABILITIES: ${caps?.joinToString() ?: "NULL"}\n")
            out.append("CONSTRAINED_HIGH_SPEED_VIDEO: ${caps?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) == true}\n")
            out.append("AE FPS ranges: ${c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.joinToString { "[${it.lower},${it.upper}]" } ?: "NULL"}\n")
            out.append("Timestamp source: ${c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)}\n")
            out.append("Active array: ${c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)}; pixel array: ${c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)}\n")
            if (Build.VERSION.SDK_INT >= 28) out.append("Physical camera IDs: ${c.physicalCameraIds.joinToString().ifEmpty { "none" }}\n")
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            if (map == null) {
                out.append("Stream configuration map: NULL\n")
            } else {
                out.append("MediaRecorder sizes: ${map.getOutputSizes(MediaRecorder::class.java)?.joinToString() ?: "none"}\n")
                out.append("SurfaceTexture sizes: ${map.getOutputSizes(SurfaceTexture::class.java)?.joinToString() ?: "none"}\n")
                out.append("YUV_420_888 sizes: ${map.getOutputSizes(ImageFormat.YUV_420_888)?.joinToString() ?: "none"}\n")
                out.append("JPEG sizes: ${map.getOutputSizes(ImageFormat.JPEG)?.joinToString() ?: "none"}\n")
                if (Build.VERSION.SDK_INT >= 23) {
                    val sizes = map.highSpeedVideoSizes
                    out.append("getHighSpeedVideoSizes(): ${sizes?.joinToString() ?: "none"}\n")
                    sizes?.forEach { size ->
                        val ranges = runCatching { map.getHighSpeedVideoFpsRangesFor(size) }.getOrNull()
                        out.append("  $size ranges: ${ranges?.joinToString { "[${it.lower},${it.upper}]" } ?: "none/error"}\n")
                    }
                }
            }
        }
        return out.toString()
    }

    @SuppressLint("MissingPermission")
    private fun runCamera1(): String {
        if (!hasCameraPermission()) return "Camera permission requested. Tap this test again after granting permission."
        val out = StringBuilder("Camera1 camera count: ${Camera.getNumberOfCameras()}\n")
        for (id in 0 until Camera.getNumberOfCameras()) {
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(id, info)
            if (info.facing != Camera.CameraInfo.CAMERA_FACING_BACK) continue
            out.append("\n--- Camera1 rear ID $id ---\nOrientation=${info.orientation}\n")
            var camera: Camera? = null
            try {
                camera = Camera.open(id)
                val p = camera.parameters
                out.append("Preview sizes: ${p.supportedPreviewSizes?.joinToString() ?: "none"}\n")
                out.append("Preview FPS ranges (millifps): ${p.supportedPreviewFpsRange?.joinToString { "[${it[0]},${it[1]}]" } ?: "none"}\n")
                out.append("Video sizes: ${p.supportedVideoSizes?.joinToString() ?: "not reported"}\n")
                out.append("Video stabilization supported: ${p.isVideoStabilizationSupported}\n")
            } catch (t: Throwable) {
                out.append("Camera1 query failed: ${t.javaClass.simpleName}: ${t.message}\n")
            } finally { runCatching { camera?.release() } }
        }
        return out.toString()
    }

    private fun runEncoders(): String {
        val out = StringBuilder("Target: 1920x1080 @ 120fps\n")
        var count = 0
        for (codec in MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos) {
            if (!codec.isEncoder) continue
            for (mime in codec.supportedTypes) {
                if (mime != MediaFormat.MIMETYPE_VIDEO_AVC && mime != MediaFormat.MIMETYPE_VIDEO_HEVC) continue
                val caps = runCatching { codec.getCapabilitiesForType(mime) }.getOrNull() ?: continue
                val video = caps.videoCapabilities ?: continue
                val sizeOk = runCatching { video.areSizeAndRateSupported(1920, 1080, 120.0) }.getOrDefault(false)
                val rates = runCatching { video.getSupportedFrameRatesFor(1920, 1080) }.getOrNull()
                out.append("\n--- ${codec.name} / $mime ---\n")
                out.append("Hardware accelerated: ${if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated else "unknown (API<29)"}\n")
                out.append("Software only: ${if (Build.VERSION.SDK_INT >= 29) codec.isSoftwareOnly else "unknown (API<29)"}\n")
                out.append("1080p size supported: ${runCatching { video.isSizeSupported(1920,1080) }.getOrDefault(false)}\n")
                out.append("1080p supported frame-rate range: $rates\n")
                out.append("1080p120 size+rate supported: $sizeOk\n")
                out.append("Alignment: ${video.widthAlignment}x${video.heightAlignment}; bitrate range: ${video.bitrateRange}\n")
                if (Build.VERSION.SDK_INT >= 29) out.append("Performance points: ${video.supportedPerformancePoints?.joinToString() ?: "none reported"}\n")
                out.append("Codec profile levels: ${caps.profileLevels.joinToString { "profile=${it.profile}/level=${it.level}" }}\n")
                count++
            }
        }
        out.append("\nAVC/HEVC encoder entries: $count\n")
        out.append("Encoder advertisement is not proof that the camera can feed 120 unique frames/sec.\n")
        return out.toString()
    }

    private fun runProfiles(): String {
        val out = StringBuilder("CamcorderProfile sweep across legacy camera indices\n")
        val qualities = listOf(
            "LOW" to CamcorderProfile.QUALITY_LOW,
            "HIGH" to CamcorderProfile.QUALITY_HIGH,
            "720P" to CamcorderProfile.QUALITY_720P,
            "1080P" to CamcorderProfile.QUALITY_1080P,
            "2160P" to CamcorderProfile.QUALITY_2160P,
            "HIGH_SPEED_720P" to CamcorderProfile.QUALITY_HIGH_SPEED_720P,
            "HIGH_SPEED_1080P" to CamcorderProfile.QUALITY_HIGH_SPEED_1080P
        )
        for (id in 0 until Camera.getNumberOfCameras()) {
            val info = Camera.CameraInfo()
            runCatching { Camera.getCameraInfo(id, info) }
            if (info.facing != Camera.CameraInfo.CAMERA_FACING_BACK) continue
            out.append("\n--- Legacy camera index $id ---\n")
            for ((name, quality) in qualities) {
                val profile = runCatching {
                    if (CamcorderProfile.hasProfile(id, quality)) CamcorderProfile.get(id, quality) else null
                }.getOrNull()
                out.append("$name: ")
                out.append(if (profile == null) "not advertised" else
                    "${profile.videoFrameWidth}x${profile.videoFrameHeight} @ ${profile.videoFrameRate}fps, bitrate=${profile.videoBitRate}, codec=${profile.videoCodec}")
                out.append("\n")
            }
        }
        return out.toString()
    }

    @SuppressLint("MissingPermission")
    private fun runStreamTimings(): String {
        if (!hasCameraPermission()) return "Camera permission requested. Tap this test again after granting permission."
        val manager = getSystemService(CameraManager::class.java)
        val out = StringBuilder("Frame durations are in nanoseconds. 8,333,333 ns is approximately 120fps.\n")
        for (id in manager.cameraIdList) {
            val c = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
            out.append("\n--- Rear Camera2 ID $id ---\n")
            val formats = listOf(
                "PRIVATE/MediaRecorder" to map.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty(),
                "YUV_420_888" to map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty(),
                "JPEG" to map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            )
            for ((format, sizes) in formats) {
                out.append("$format: ")
                val candidates = sizes.filter { (it.width == 1920 && (it.height == 1080 || it.height == 1088)) || (it.width == 1280 && it.height == 720) }
                if (candidates.isEmpty()) {
                    out.append("no 1080p/720p output sizes\n")
                    continue
                }
                out.append("\n")
                for (size in candidates) {
                    val min = runCatching {
                        when (format) {
                            "PRIVATE/MediaRecorder" -> map.getOutputMinFrameDuration(MediaRecorder::class.java, size)
                            "YUV_420_888" -> map.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size)
                            else -> map.getOutputMinFrameDuration(ImageFormat.JPEG, size)
                        }
                    }.getOrNull()
                    val stall = runCatching {
                        when (format) {
                            "PRIVATE/MediaRecorder" -> map.getOutputStallDuration(MediaRecorder::class.java, size)
                            "YUV_420_888" -> map.getOutputStallDuration(ImageFormat.YUV_420_888, size)
                            else -> map.getOutputStallDuration(ImageFormat.JPEG, size)
                        }
                    }.getOrNull()
                    val fps = if (min != null && min > 0) String.format(java.util.Locale.US, "%.2f", 1_000_000_000.0 / min) else "unknown/zero"
                    out.append("  $size minFrameDuration=$min ns (~$fps fps), stallDuration=$stall ns\n")
                }
            }
        }
        out.append("\nThese are advertised stream timing values, not a live throughput measurement.\n")
        return out.toString()
    }

    @SuppressLint("MissingPermission")
    private fun runKeyAudit(): String {
        if (!hasCameraPermission()) return "Camera permission requested. Tap this test again after granting permission."
        val manager = getSystemService(CameraManager::class.java)
        val out = StringBuilder("Device: ${Build.MANUFACTURER} ${Build.MODEL}; build=${Build.DISPLAY}\n")
        out.append("Camera IDs: ${manager.cameraIdList.joinToString()}\n")
        for (id in manager.cameraIdList) {
            val c = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            out.append("\n--- Rear ID $id ---\n")
            out.append("Logical multi-camera: ${c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true}\n")
            if (Build.VERSION.SDK_INT >= 28) out.append("Physical IDs: ${c.physicalCameraIds.joinToString().ifEmpty { "none" }}\n")
            out.append("Characteristic keys:\n")
            out.append(c.keys.joinToString("\n") { "  ${it.name}" })
            out.append("\nRequest keys:\n")
            out.append(c.availableCaptureRequestKeys.joinToString("\n") { "  ${it.name}" })
            out.append("\nResult keys:\n")
            out.append(c.availableCaptureResultKeys.joinToString("\n") { "  ${it.name}" })
            val vendor = c.keys.map { it.name }.filter { it.contains('.') && !it.startsWith("android.") }
            out.append("\nNon-android characteristic/vendor keys: ${vendor.joinToString().ifEmpty { "none exposed" }}\n")
        }
        out.append("\nPublic Camera2 APIs only; private/hidden OEM interfaces are not accessed.\n")
        return out.toString()
    }

    private fun runOemAccessAudit(): String {
        val out = StringBuilder("OEM CUSTOM CAMERA SESSION ACCESS AUDIT\\n")
        val info = packageManager.getApplicationInfo(packageName, 0)
        val source = info.sourceDir ?: "unknown"
        val systemInstalled = source.startsWith("/system/") ||
            source.startsWith("/product/") ||
            source.startsWith("/system_ext/") ||
            source.startsWith("/vendor/")
        out.append("Package: $packageName\\n")
        out.append("UID: ${android.os.Process.myUid()}\\n")
        out.append("APK source: $source\\n")
        out.append("Installed in system image: $systemInstalled\\n")
        out.append("Application flags: 0x${Integer.toHexString(info.flags)}\\n")
        out.append("Build fingerprint: ${Build.FINGERPRINT}\\n")
        out.append("Build type: ${Build.TYPE}; tags: ${Build.TAGS}\\n")

        val customMethods = runCatching {
            android.hardware.camera2.CameraDevice::class.java.declaredMethods
                .filter { it.name.contains("CustomCaptureSession", ignoreCase = true) }
                .map { method ->
                    "${method.name}(${method.parameterTypes.joinToString { it.simpleName }})"
                }
        }.getOrElse { listOf("Reflection blocked: ${it.javaClass.simpleName}: ${it.message}") }

        out.append("CameraDevice custom-session methods visible to app: ")
        out.append(customMethods.joinToString().ifEmpty { "none" })
        out.append("\\n\\nInterpretation:\\n")
        if (!systemInstalled) {
            out.append("- Zenith is installed as a regular app under /data/app, not as a preinstalled system app.\\n")
            out.append("- Android's OEM custom camera-session API is a System API intended for OEM/preinstalled camera apps; this app cannot legitimately invoke that path using the public SDK.\\n")
        } else {
            out.append("- APK is located in a system-image directory, but that alone does not prove it has the required signature/privileges or Motorola's custom mode identifier.\\n")
        }
        out.append("- A visible method name is not proof that invocation is permitted or that Motorola implements a usable 1080p120 mode.\\n")
        out.append("- This test does not invoke hidden APIs, alter permissions, or claim that 120fps capture works.\\n")
        out.append("- Next evidence required for actual OEM-path analysis: the exact stock Motorola Camera APK/build and a stock-camera 1080p120 sample with its metadata.\\n")
        return out.toString()
    }

    private fun shareReport() {
        val report = buildString {
            append("ZENITH CAMERA DIAGNOSTIC REPORT\n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            if (reports.isEmpty()) append("\nNo tests have been run.")
            else reports.toSortedMap().forEach { (name, body) -> append("\n\n===== $name =====\n$body") }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Zenith camera capability diagnostic report")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(intent, "Share diagnostic report"))
    }
}
