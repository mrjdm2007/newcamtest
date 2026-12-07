package com.zenith.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.media.CamcorderProfile
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("DEPRECATION")
class Camera1HighSpeedActivity : ComponentActivity(), SurfaceHolder.Callback {
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView
    private lateinit var button: TextView
    private var camera: Camera? = null
    private var recorder: MediaRecorder? = null
    private var profile: CamcorderProfile? = null
    private var legacyId = -1
    private var manual120 = false
    private var recording = false
    private var surfaceReady = false
    private var uri: Uri? = null
    private var fd: android.os.ParcelFileDescriptor? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.CAMERA] == true && surfaceReady) probe()
        else status.text = "Camera permission is required."
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this).also { it.holder.addCallback(this) }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        val top = TextView(this).apply {
            text = "‹     1080p · 120 FPS · Camera1"; textSize = 17f
            setTextColor(Color.WHITE); setPadding(dp(18), dp(14), dp(12), dp(14))
            setBackgroundColor(0x99000000.toInt()); setOnClickListener { finish() }
        }
        root.addView(top, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(26)); setBackgroundColor(0xAA000000.toInt())
        }
        status = TextView(this).apply {
            text = "Probing legacy camera interface…"; textSize = 13f
            setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(14))
        }
        button = TextView(this).apply {
            text = "●"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            isEnabled = false; alpha = 0.4f
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFFE53935.toInt()); setStroke(dp(5), 0x99FFFFFF.toInt())
            }
            setOnClickListener { if (recording) stopRec() else startRec() }
        }
        bottom.addView(status, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(button, LinearLayout.LayoutParams(dp(76), dp(76)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) probe()
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
        if (!recording) runCatching { camera?.stopPreview(); camera?.setPreviewDisplay(holder); camera?.startPreview() }
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        if (recording) stopRec()
        releaseCamera()
    }

    private fun ready(value: Boolean) {
        button.isEnabled = value || recording
        button.alpha = if (value || recording) 1f else 0.4f
        button.text = if (recording) "■" else "●"
    }

    @SuppressLint("MissingPermission")
    private fun probe() {
        if (!surfaceReady || camera != null || isFinishing) return
        status.text = "Checking Camera1 rear-camera FPS ranges and recording profiles…"
        var report = "No Camera1 rear camera exposed a usable 1080p120 profile."
        for (id in 0 until Camera.getNumberOfCameras()) {
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(id, info)
            if (info.facing != Camera.CameraInfo.CAMERA_FACING_BACK) continue
            var c: Camera? = null
            try {
                c = Camera.open(id)
                val p = c.parameters
                val ranges = p.supportedPreviewFpsRange.orEmpty()
                val fixed120 = ranges.any { it[0] == 120000 && it[1] == 120000 }
                val size = p.supportedPreviewSizes.orEmpty().firstOrNull {
                    it.width == 1920 && (it.height == 1080 || it.height == 1088)
                }
                val high = if (CamcorderProfile.hasProfile(id, CamcorderProfile.QUALITY_HIGH_SPEED_1080P))
                    runCatching { CamcorderProfile.get(id, CamcorderProfile.QUALITY_HIGH_SPEED_1080P) }.getOrNull()
                else null
                val native120 = high != null && high.videoFrameRate == 120 &&
                    high.videoFrameWidth == 1920 && (high.videoFrameHeight == 1080 || high.videoFrameHeight == 1088)
                val normal = if (CamcorderProfile.hasProfile(id, CamcorderProfile.QUALITY_1080P))
                    runCatching { CamcorderProfile.get(id, CamcorderProfile.QUALITY_1080P) }.getOrNull()
                else null
                val manual = fixed120 && size != null && normal != null
                report = "Camera1 rear #" + id + " · ranges " +
                    ranges.joinToString { (it[0] / 1000).toString() + "–" + (it[1] / 1000) } +
                    " · 1080p preview " + (size != null) + " · high-speed profile " +
                    (high?.videoFrameRate?.toString() ?: "none")
                if (native120 || manual) {
                    if (size != null) p.setPreviewSize(size.width, size.height)
                    p.setRecordingHint(true)
                    if (manual) p.setPreviewFpsRange(120000, 120000)
                    c.parameters = p
                    c.setPreviewDisplay(surface.holder)
                    c.startPreview()
                    camera = c
                    legacyId = id
                    profile = if (native120) high else normal
                    manual120 = !native120
                    status.text = "Camera1 #" + id + " ready · " +
                        if (native120) "native high-speed 1080p120 profile" else "fixed 120fps range + 1080p profile"
                    ready(true)
                    return
                }
                c.release()
            } catch (e: Throwable) {
                runCatching { c?.release() }
                report += " · probe error: " + (e.message ?: "unknown")
            }
        }
        status.text = report + " · no compatible mode found."
        ready(false)
    }

    private fun startRec() {
        val cam = camera ?: return
        val prof = profile ?: return
        try {
            val name = "ZEN_CAMERA1_120_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Camera")
            }
            uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            fd = uri?.let { contentResolver.openFileDescriptor(it, "w") }
                ?: throw IllegalStateException("Could not create output file")
            val mr = MediaRecorder()
            recorder = mr
            cam.unlock()
            mr.setCamera(cam)
            val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (hasMic) mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setVideoSource(MediaRecorder.VideoSource.CAMERA)
            if (manual120) {
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                mr.setVideoSize(1920, 1080)
                mr.setVideoFrameRate(120)
                mr.setVideoEncodingBitRate(50_000_000)
                if (hasMic) {
                    mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    mr.setAudioEncodingBitRate(128_000)
                    mr.setAudioSamplingRate(48_000)
                }
            } else mr.setProfile(prof)
            mr.setOutputFile(fd!!.fileDescriptor)
            mr.setPreviewDisplay(surface.holder.surface)
            mr.prepare()
            mr.start()
            recording = true
            ready(true)
            status.text = "Recording · Camera1 · requested 1920×1080 at 120fps"
        } catch (e: Throwable) {
            status.text = "Camera1 recorder rejected this mode: " + (e.message ?: e.javaClass.simpleName)
            runCatching { recorder?.reset(); recorder?.release() }
            recorder = null
            runCatching { camera?.lock(); camera?.startPreview() }
            fd?.close(); fd = null
            uri?.let { runCatching { contentResolver.delete(it, null, null) } }; uri = null
            ready(camera != null)
        }
    }

    private fun stopRec() {
        if (!recording) return
        recording = false
        status.text = "Finalizing recording…"
        try {
            recorder?.stop()
            Toast.makeText(this, "Saved to DCIM/Camera", Toast.LENGTH_SHORT).show()
            status.text = "Saved. Check the file's actual frame rate before editing."
        } catch (e: Throwable) {
            status.text = "Recorder failed to finalize: " + (e.message ?: "unknown")
            uri?.let { runCatching { contentResolver.delete(it, null, null) } }
        } finally {
            runCatching { recorder?.reset(); recorder?.release() }; recorder = null
            runCatching { camera?.lock(); camera?.startPreview() }
            fd?.close(); fd = null; uri = null
            ready(camera != null)
        }
    }

    private fun releaseCamera() {
        runCatching { camera?.stopPreview(); camera?.release() }
        camera = null; profile = null; legacyId = -1; ready(false)
    }
    override fun onPause() {
        if (recording) stopRec()
        releaseCamera()
        super.onPause()
    }
    override fun onDestroy() {
        runCatching { recorder?.release() }; fd?.close()
        super.onDestroy()
    }
}
