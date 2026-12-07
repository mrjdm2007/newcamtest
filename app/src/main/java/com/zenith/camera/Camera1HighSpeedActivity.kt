package com.zenith.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.media.CamcorderProfile
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.MediaMuxer
import java.nio.ByteBuffer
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
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class Camera1HighSpeedActivity : ComponentActivity(), SurfaceHolder.Callback {
    companion object { const val EXTRA_METHOD = "camera1_method" }
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView
    private lateinit var button: TextView
    private lateinit var importButton: TextView
    private var camera: Camera? = null
    private var recorder: MediaRecorder? = null
    private var profile: CamcorderProfile? = null
    private var legacyId = -1
    private var manual120 = false
    private var recording = false
    private var surfaceReady = false
    private var uri: Uri? = null
    private var fd: android.os.ParcelFileDescriptor? = null
    private var selectedFpsRange: IntArray? = null
    private val validator = Executors.newSingleThreadExecutor()

    private val pickSlowMotion = registerForActivityResult(ActivityResultContracts.OpenDocument()) { source ->
        if (source != null) retimeSlowMotionClip(source)
    }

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
        importButton = TextView(this).apply {
            text = "IMPORT OEM SLOW-MOTION → NORMAL 120 FPS"
            textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            setPadding(dp(14), dp(12), dp(14), dp(8))
            setOnClickListener { pickSlowMotion.launch(arrayOf("video/mp4", "video/*")) }
        }
        bottom.addView(importButton, LinearLayout.LayoutParams(-1, -2))
        val diagnosticsButton = TextView(this).apply {
            text = "RUN DEVICE CAPABILITY DIAGNOSTICS"
            textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFFFFC107.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(6))
            setOnClickListener { startActivity(Intent(this@Camera1HighSpeedActivity, CameraDiagnosticsActivity::class.java)) }
        }
        bottom.addView(diagnosticsButton, LinearLayout.LayoutParams(-1, -2))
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
        if (!recording) runCatching {
            camera?.stopPreview()
            camera?.setPreviewDisplay(holder)
            camera?.startPreview()
        }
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
        status.text = "Checking rear camera recording profiles and 120fps ranges…"
        var report = "No Camera1 rear camera exposed a usable 1080p120 path."
        for (id in 0 until Camera.getNumberOfCameras()) {
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(id, info)
            if (info.facing != Camera.CameraInfo.CAMERA_FACING_BACK) continue
            var c: Camera? = null
            try {
                c = Camera.open(id)
                val p = c.parameters
                val ranges = p.supportedPreviewFpsRange.orEmpty()
                // Prefer a fixed 120fps range, but also try variable ranges whose upper
                // bound is 120fps. Some vendor HALs expose [30,120] or [60,120] only.
                // The encoded file is measured after recording; a range declaration alone
                // is not treated as proof that 120 distinct frames were captured.
                val containingRange = ranges
                    .filter { it[1] == 120000 && it[0] >= 30000 }
                    .maxByOrNull { it[0] }
                val fixedRange = ranges.firstOrNull { it[0] == 120000 && it[1] == 120000 }
                val variableRange = ranges.filter { it[1] == 120000 && it[0] in 1..119999 }.maxByOrNull { it[0] }
                val requestedMethod = intent.getIntExtra(EXTRA_METHOD, 6)
                val selectedRange = when (requestedMethod) {
                    7 -> fixedRange
                    8 -> variableRange
                    else -> containingRange
                }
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
                // Manual path is only an experiment: a preview range containing 120 does not prove
                // that MediaRecorder receives 120 distinct sensor frames. The saved file is checked.
                val useNativeProfile = requestedMethod == 6 && native120
                val manual = requestedMethod in 7..8 && selectedRange != null && size != null && normal != null
                val methodAllowed = when (requestedMethod) { 6 -> useNativeProfile; 7, 8 -> manual; else -> native120 || (selectedRange != null && size != null && normal != null) }
                report = "Rear #" + id +
                    " · preview ranges " + ranges.joinToString { (it[0] / 1000).toString() + "–" + (it[1] / 1000) } +
                    " · 1080p preview " + (size != null) +
                    " · high-speed profile " + (high?.videoFrameRate?.toString() ?: "none")
                if (methodAllowed && (native120 || manual)) {
                    if (size != null) p.setPreviewSize(size.width, size.height)
                    p.setRecordingHint(true)
                    if (selectedRange != null && manual) p.setPreviewFpsRange(selectedRange[0], selectedRange[1])
                    c.parameters = p
                    c.setPreviewDisplay(surface.holder)
                    c.startPreview()
                    camera = c
                    legacyId = id
                    profile = if (useNativeProfile) high else normal
                    manual120 = !useNativeProfile
                    selectedFpsRange = selectedRange
                    status.text = "Camera1 #" + id + " ready · " +
                        if (useNativeProfile) "OEM high-speed recording profile " + high!!.videoFrameRate + "fps"
                        else "experimental 120-capable preview range " +
                            (selectedRange!![0] / 1000) + "–" + (selectedRange[1] / 1000) + "fps"
                    ready(true)
                    return
                }
                c.release()
            } catch (e: Throwable) {
                runCatching { c?.release() }
                report += " · probe error: " + (e.message ?: "unknown")
            }
        }
        status.text = report + " · no candidate found."
        ready(false)
    }

    private fun startRec() {
        val cam = camera ?: return
        val prof = profile ?: return
        try {
            val name = "ZEN_1080P120_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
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

            if (!manual120) {
                // Start with the OEM's high-speed profile, then explicitly pin the requested output
                // geometry and frame rate instead of relying on profile defaults being preserved.
                mr.setProfile(prof)
                mr.setVideoSize(1920, prof.videoFrameHeight)
                mr.setVideoFrameRate(prof.videoFrameRate)
                mr.setVideoEncodingBitRate(maxOf(prof.videoBitRate, 40_000_000))
            } else {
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
            }
            mr.setOutputFile(fd!!.fileDescriptor)
            mr.setPreviewDisplay(surface.holder.surface)
            mr.prepare()
            mr.start()
            recording = true
            ready(true)
            status.text = "Recording · requested 1920×1080 at 120fps · " +
                if (manual120) "experimental Camera1 path" else "OEM high-speed profile"
        } catch (e: Throwable) {
            status.text = "Recorder rejected this mode: " + (e.message ?: e.javaClass.simpleName)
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
        status.text = "Finalizing video…"
        var stopped = false
        try {
            recorder?.stop()
            stopped = true
        } catch (e: Throwable) {
            status.text = "Recorder could not finalize: " + (e.message ?: "unknown")
            uri?.let { runCatching { contentResolver.delete(it, null, null) } }
        } finally {
            runCatching { recorder?.reset(); recorder?.release() }
            recorder = null
            runCatching { camera?.lock(); camera?.startPreview() }
            fd?.close()
            fd = null
            ready(camera != null)
        }
        val saved = uri
        if (stopped && saved != null) {
            status.text = "Saved · measuring encoded frames…"
            validator.execute { validateSavedVideo(saved) }
        } else {
            uri = null
        }
    }

    private fun validateSavedVideo(saved: Uri) {
        var frameCount = 0L
        var firstUs = -1L
        var lastUs = -1L
        var nominalFps: Int? = null
        var width: Int? = null
        var height: Int? = null
        var error: String? = null
        val extractor = MediaExtractor()
        try {
            contentResolver.openFileDescriptor(saved, "r")!!.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
                val track = (0 until extractor.trackCount).firstOrNull { index ->
                    extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: throw IllegalStateException("No video track found in saved MP4")
                extractor.selectTrack(track)
                val format = extractor.getTrackFormat(track)
                if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) nominalFps = format.getInteger(MediaFormat.KEY_FRAME_RATE)
                if (format.containsKey(MediaFormat.KEY_WIDTH)) width = format.getInteger(MediaFormat.KEY_WIDTH)
                if (format.containsKey(MediaFormat.KEY_HEIGHT)) height = format.getInteger(MediaFormat.KEY_HEIGHT)
                while (true) {
                    val pts = extractor.sampleTime
                    if (pts < 0) break
                    if (firstUs < 0) firstUs = pts
                    lastUs = pts
                    frameCount++
                    if (!extractor.advance()) break
                }
            }
        } catch (t: Throwable) {
            error = t.message ?: t.javaClass.simpleName
        } finally {
            extractor.release()
        }

        val elapsedUs = if (firstUs >= 0 && lastUs > firstUs) lastUs - firstUs else 0L
        val measuredFps = if (elapsedUs > 0) (frameCount - 1).toDouble() * 1_000_000.0 / elapsedUs else 0.0
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            uri = null
            if (error != null) {
                status.text = "Saved, but frame validation failed: " + error
            } else {
                val result = String.format(Locale.US, "%.1f", measuredFps)
                val verdict = if (measuredFps in 115.0..125.0) "120fps file verified"
                    else "NOT 120fps"
                status.text = "MP4 check: " + verdict + " · " + result + " measured fps · " +
                    frameCount + " frames · " + width + "×" + height +
                    " · track reports " + (nominalFps?.toString() ?: "unknown") + "fps"
                Toast.makeText(this, verdict + " (" + result + "fps)", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Re-times every encoded video sample to 1/120 s. This cannot create missing frames.
     * Use only with a native OEM 120fps slow-motion source; audio is omitted intentionally.
     */
    private fun retimeSlowMotionClip(source: Uri) {
        importButton.isEnabled = false
        status.text = "Inspecting OEM clip…"
        validator.execute {
            var outputUri: Uri? = null
            var muxer: MediaMuxer? = null
            var extractor: MediaExtractor? = null
            var inputFd: android.os.ParcelFileDescriptor? = null
            var outputFd: android.os.ParcelFileDescriptor? = null
            var written = 0L
            var failure: String? = null
            try {
                inputFd = contentResolver.openFileDescriptor(source, "r") ?: throw IllegalStateException("Could not open selected video")
                extractor = MediaExtractor()
                extractor.setDataSource(inputFd!!.fileDescriptor)
                val track = (0 until extractor!!.trackCount).firstOrNull { i ->
                    extractor!!.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: throw IllegalStateException("Selected file has no video track")
                val inputFormat = extractor!!.getTrackFormat(track)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: throw IllegalStateException("Unknown video codec")
                if (mime != "video/avc" && mime != "video/hevc") throw IllegalStateException("Unsupported codec: $mime (use H.264/H.265)")
                extractor!!.selectTrack(track)
                val outFormat = MediaFormat.createVideoFormat(
                    mime,
                    inputFormat.getInteger(MediaFormat.KEY_WIDTH),
                    inputFormat.getInteger(MediaFormat.KEY_HEIGHT)
                )
                // Copy codec configuration required for encoded-sample passthrough.
                listOf("csd-0", "csd-1", "csd-2").forEach { key ->
                    if (inputFormat.containsKey(key)) inputFormat.getByteBuffer(key)?.let { outFormat.setByteBuffer(key, it.duplicate()) }
                }
                listOf("color-format", "profile", "level", "max-input-size", "bitrate",
                    "color-standard", "color-transfer", "color-range").forEach { key ->
                    if (inputFormat.containsKey(key)) runCatching { outFormat.setInteger(key, inputFormat.getInteger(key)) }
                }
                outFormat.setInteger(MediaFormat.KEY_FRAME_RATE, 120)
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "ZEN_OEM_NORMAL_120_$stamp.mp4")
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Camera")
                }
                outputUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("Could not create output video")
                outputFd = contentResolver.openFileDescriptor(outputUri!!, "w") ?: throw IllegalStateException("Could not open output video")
                muxer = MediaMuxer(outputFd!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                if (inputFormat.containsKey("rotation-degrees")) {
                    val rotation = inputFormat.getInteger("rotation-degrees")
                    if (rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270) muxer!!.setOrientationHint(rotation)
                }
                // Measure the source timestamps first. OEM 120fps slow-motion clips are
                // commonly stored on a 30fps playback timeline; divide those timestamps
                // by four. If the source is already timestamped at 120fps, preserve its pace.
                var sourceCount = 0L
                var firstSourceUs = -1L
                var lastSourceUs = -1L
                while (true) {
                    val pts = extractor!!.sampleTime
                    if (pts < 0) break
                    if (firstSourceUs < 0) firstSourceUs = pts
                    lastSourceUs = pts
                    sourceCount++
                    if (!extractor!!.advance()) break
                }
                val sourceFps = if (lastSourceUs > firstSourceUs)
                    (sourceCount - 1).toDouble() * 1_000_000.0 / (lastSourceUs - firstSourceUs) else 0.0
                val speedUp = when {
                    sourceFps in 20.0..50.0 -> 4L
                    sourceFps in 100.0..140.0 -> 1L
                    else -> throw IllegalStateException("Source timeline is " +
                        String.format(Locale.US, "%.1f", sourceFps) +
                        "fps; expected a 30fps slow-motion timeline or 120fps source.")
                }
                extractor!!.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val firstOutputSourceUs = extractor!!.sampleTime
                val outTrack = muxer!!.addTrack(outFormat)
                muxer!!.start()
                val maxInput = if (inputFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) inputFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(1024 * 1024) else 8 * 1024 * 1024
                val buffer = ByteBuffer.allocateDirect(maxInput)
                val info = android.media.MediaCodec.BufferInfo()
                while (true) {
                    buffer.clear()
                    val size = extractor!!.readSampleData(buffer, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    val sourcePts = extractor!!.sampleTime
                    info.presentationTimeUs = (sourcePts - firstOutputSourceUs).coerceAtLeast(0L) / speedUp
                    info.flags = extractor!!.sampleFlags
                    muxer!!.writeSampleData(outTrack, buffer, info)
                    written++
                    if (!extractor!!.advance()) break
                }
                if (written < 2) throw IllegalStateException("Source contains too few video frames")
                muxer!!.stop()
            } catch (t: Throwable) {
                failure = t.message ?: t.javaClass.simpleName
                outputUri?.let { runCatching { contentResolver.delete(it, null, null) } }
                outputUri = null
            } finally {
                runCatching { muxer?.release() }; runCatching { extractor?.release() }
                runCatching { inputFd?.close() }; runCatching { outputFd?.close() }
            }
            val saved = outputUri
            runOnUiThread {
                importButton.isEnabled = true
                if (failure != null) {
                    status.text = "Retiming failed: " + failure
                    Toast.makeText(this, "Could not convert OEM clip", Toast.LENGTH_LONG).show()
                } else {
                    val duration = String.format(Locale.US, "%.2f", written / 120.0)
                    status.text = "Saved normal-speed 120fps · " + written + " frames · " + duration + "s · " + saved
                    Toast.makeText(this, "Converted " + written + " frames to 120fps", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun releaseCamera() {
        runCatching { camera?.stopPreview(); camera?.release() }
        camera = null
        profile = null
        legacyId = -1
        selectedFpsRange = null
        ready(false)
    }

    override fun onResume() {
        super.onResume()
        if (surfaceReady && camera == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) probe()
    }

    override fun onPause() {
        if (recording) stopRec()
        releaseCamera()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { recorder?.release() }
        fd?.close()
        validator.shutdown()
        super.onDestroy()
    }
}
