package com.zenith.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.util.Range
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.ExperimentalSessionConfig
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.ExperimentalHighSpeedVideo
import androidx.camera.video.HighSpeedVideoSessionConfig
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Isolated CameraX high-frame-rate mode.
 * It only starts when this exact rear camera advertises FHD + a fixed 120-120 fps range.
 * Slow-motion timestamp conversion is deliberately disabled: the saved file remains 120 fps.
 */
@OptIn(ExperimentalSessionConfig::class, ExperimentalHighSpeedVideo::class)
class HighSpeed120Activity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var status: TextView
    private lateinit var recordButton: TextView
    private var provider: ProcessCameraProvider? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: androidx.camera.video.Recording? = null
    private var isRecording = false
    private var isReady = false
    private val cameraId by lazy { intent.getStringExtra(EXTRA_CAMERA_ID) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
        } else {
            initializeCamera()
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(0x99000000.toInt())
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 32f
            setTextColor(Color.WHITE)
            setPadding(dp(8), 0, dp(18), 0)
            setOnClickListener { finish() }
        }
        val heading = TextView(this).apply {
            text = "1080p  ·  120 FPS"
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        top.addView(back)
        top.addView(heading)
        root.addView(top, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(20), dp(18), dp(28))
            setBackgroundColor(0xAA000000.toInt())
        }
        status = TextView(this).apply {
            text = "Checking 1080p120 support…"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        recordButton = TextView(this).apply {
            text = "●"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFFE53935.toInt())
                setStroke(dp(5), 0x99FFFFFF.toInt())
            }
            isEnabled = false
            alpha = 0.45f
            setOnClickListener { if (isRecording) stopRecording() else startRecording() }
        }
        bottom.addView(status, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(recordButton, LinearLayout.LayoutParams(dp(76), dp(76)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun setStatus(message: String) {
        runOnUiThread { status.text = message }
    }

    private fun setReady(ready: Boolean) {
        isReady = ready
        recordButton.isEnabled = ready || isRecording
        recordButton.alpha = if (ready || isRecording) 1f else 0.45f
        recordButton.text = if (isRecording) "■" else "●"
    }

    private fun initializeCamera() {
        setStatus("Checking main rear camera capabilities…")
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val selector = buildMainCameraSelector()
                if (!cameraProvider.hasCamera(selector)) {
                    setStatus("Main rear camera is unavailable to CameraX on this device.")
                    return@addListener
                }

                val info = cameraProvider.getCameraInfo(selector)
                val highSpeed = Recorder.getHighSpeedVideoCapabilities(info)
                if (highSpeed == null) {
                    setStatus("CameraX reports no high-speed recording profile for the main camera.")
                    return@addListener
                }

                val qualities = highSpeed.getSupportedQualities(DynamicRange.SDR)
                if (Quality.FHD !in qualities) {
                    setStatus("CameraX does not expose 1080p high-speed recording on the main camera. Available: " +
                        qualities.joinToString { it.toString() })
                    return@addListener
                }

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.FHD))
                    .build()
                val capture = VideoCapture.withOutput(recorder)
                val builder = HighSpeedVideoSessionConfig.Builder(capture)
                    .setPreview(preview)
                    .setSlowMotionEnabled(false)

                val ranges = info.getSupportedFrameRateRanges(builder.build())
                val exact120 = ranges.firstOrNull { it.lower == 120 && it.upper == 120 }
                if (exact120 == null) {
                    setStatus("1080p is available, but CameraX does not advertise a fixed 120 FPS range. Reported: " +
                        (ranges.joinToString { "${it.lower}–${it.upper}" }.ifEmpty { "none" }))
                    return@addListener
                }

                builder.setFrameRateRange(exact120)
                val session = builder.build()
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, selector, session)
                videoCapture = capture
                setStatus("Ready · Main camera · 1920×1080 · fixed 120 FPS · normal-speed file")
                setReady(true)
            } catch (t: Throwable) {
                DebugLog.w("CameraX 120 setup failed: ${t.message}")
                setStatus("CameraX 120 setup failed: ${t.message ?: t.javaClass.simpleName}")
                setReady(false)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun buildMainCameraSelector(): CameraSelector {
        val requestedId = cameraId
        if (requestedId.isNullOrBlank()) return CameraSelector.DEFAULT_BACK_CAMERA
        return CameraSelector.Builder()
            .addCameraFilter { cameraInfos ->
                cameraInfos.filter { Camera2CameraInfo.from(it).cameraId == requestedId }
            }
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val capture = videoCapture ?: return
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "ZEN_120FPS_${stamp}.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Camera")
            }
            val output = MediaStoreOutputOptions.Builder(
                contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            ).setContentValues(values).build()

            var pending = capture.output.prepareRecording(this, output)
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                pending = pending.withAudioEnabled()
            }
            activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> {
                        isRecording = true
                        setReady(true)
                        setStatus("Recording · 1920×1080 · 120 FPS")
                    }
                    is VideoRecordEvent.Finalize -> {
                        isRecording = false
                        activeRecording = null
                        if (event.hasError()) {
                            DebugLog.w("CameraX 120 finalize error=${event.error} cause=${event.cause}")
                            setStatus("Recording failed: ${event.cause?.message ?: event.error}")
                            Toast.makeText(this, "120 FPS recording failed", Toast.LENGTH_LONG).show()
                        } else {
                            setStatus("Saved to DCIM/Camera · 1080p120")
                            Toast.makeText(this, "1080p120 video saved", Toast.LENGTH_SHORT).show()
                        }
                        setReady(isReady)
                    }
                }
            }
        } catch (t: Throwable) {
            DebugLog.w("CameraX 120 record failed: ${t.message}")
            setStatus("Couldn't start 120 FPS recording: ${t.message}")
            isRecording = false
            setReady(isReady)
        }
    }

    private fun stopRecording() {
        activeRecording?.stop()
        recordButton.isEnabled = false
        status.text = "Finalizing video…"
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CAMERA) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) initializeCamera()
            else setStatus("Camera permission is required for 120 FPS mode.")
        }
    }

    override fun onPause() {
        if (isRecording) stopRecording()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { provider?.unbindAll() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CAMERA_ID = "main_camera_id"
        private const val REQUEST_CAMERA = 120
    }
}