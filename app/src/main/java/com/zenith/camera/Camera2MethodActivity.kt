package com.zenith.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Isolated Camera2 1080p120 experiments.
 * Strategy 1 = constrained high-speed session.
 * Strategy 2 = regular session + fixed AE 120 range.
 * Strategy 3 = regular session + variable AE range ending at 120.
 * Strategy 4 = regular session + manual sensor frame duration.
 */
class Camera2MethodActivity : Activity(), SurfaceHolder.Callback {
    companion object { const val EXTRA_METHOD = "camera2_method" }
    private lateinit var preview: SurfaceView
    private lateinit var status: TextView
    private lateinit var recordButton: TextView
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var recorderSurface: Surface? = null
    private var outputUri: Uri? = null
    private var pfd: android.os.ParcelFileDescriptor? = null
    private var recording = false
    private var method = 1
    private var cameraId: String? = null
    private var highSpeed = false
    private var chosenRange: Range<Int>? = null
    private var chosenSize = Size(1920, 1080)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun methodName() = when (method) {
        1 -> "Camera2 constrained high-speed session"
        2 -> "Camera2 regular session · fixed AE 120"
        3 -> "Camera2 regular session · variable AE to 120"
        else -> "Camera2 regular session · manual sensor 120"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        method = intent.getIntExtra(EXTRA_METHOD, 1).coerceIn(1, 4)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = SurfaceView(this)
        preview.holder.addCallback(this)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        val top = TextView(this).apply {
            text = "‹    1080p120 · ${methodName()}"
            textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(16), dp(14), dp(12), dp(14))
            setBackgroundColor(0x99000000.toInt()); setOnClickListener { finish() }
        }
        root.addView(top, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(24)); setBackgroundColor(0xAA000000.toInt())
        }
        status = TextView(this).apply {
            text = "Waiting for camera surface…"; textSize = 12f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(12))
        }
        recordButton = TextView(this).apply {
            text = "●"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xFFE53935.toInt()); setStroke(dp(5), 0x99FFFFFF.toInt())
            }
            isEnabled = false; alpha = 0.4f
            setOnClickListener { if (recording) stopRecording() else startRecording() }
        }
        bottom.addView(status, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(recordButton, LinearLayout.LayoutParams(dp(76), dp(76)))
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 812)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 812 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && preview.holder.surface.isValid) openCamera()
        else if (requestCode == 812) status.text = "Camera permission is required."
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
        else status.text = "Grant camera permission to run this method."
    }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
    override fun surfaceDestroyed(holder: SurfaceHolder) { closeCamera() }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if (camera != null) return
        val manager = getSystemService(CameraManager::class.java)
        try {
            val id = manager.cameraIdList
                .filter { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                .maxByOrNull { id -> manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { it.width.toLong() * it.height } ?: 0L }
                ?: throw IllegalStateException("No rear Camera2 ID is exposed")
            cameraId = id
            val chars = manager.getCameraCharacteristics(id)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("No stream configuration map")
            val recorderSizes = map.getOutputSizes(MediaRecorder::class.java)?.toList().orEmpty()
            if (Size(1920,1080) !in recorderSizes && Size(1920,1088) !in recorderSizes)
                throw IllegalStateException("Camera2 does not advertise 1920x1080/1088 MediaRecorder output")
            chosenSize = if (Size(1920,1080) in recorderSizes) Size(1920,1080) else Size(1920,1088)
            val aeRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
            when (method) {
                1 -> {
                    if (Build.VERSION.SDK_INT < 23) throw IllegalStateException("Constrained high-speed sessions require Android 6+")
                    if (chosenSize !in map.highSpeedVideoSizes) throw IllegalStateException("1080p is not in getHighSpeedVideoSizes()")
                    chosenRange = map.getHighSpeedVideoFpsRangesFor(chosenSize).filter { it.upper == 120 }.maxByOrNull { it.lower }
                        ?: throw IllegalStateException("No 120fps range advertised for $chosenSize")
                    highSpeed = true
                }
                2 -> {
                    chosenRange = aeRanges.firstOrNull { it.lower == 120 && it.upper == 120 }
                        ?: throw IllegalStateException("No fixed [120,120] AE range advertised for regular sessions")
                }
                3 -> {
                    chosenRange = aeRanges.filter { it.upper == 120 && it.lower < 120 }.maxByOrNull { it.lower }
                        ?: throw IllegalStateException("No variable AE range ending at 120 advertised")
                }
                4 -> {
                    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR !in caps)
                        throw IllegalStateException("MANUAL_SENSOR capability is not advertised")
                    val minFrameDuration = runCatching { map.getOutputMinFrameDuration(MediaRecorder::class.java, chosenSize) }.getOrDefault(0L)
                    if (minFrameDuration > 8_333_333L)
                        throw IllegalStateException("1080p MediaRecorder stream minimum frame duration is ${minFrameDuration}ns, slower than 120fps")
                }
            }
            status.text = "Opening rear Camera2 $id · $chosenSize · ${chosenRange ?: "manual 8.33ms"}"
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) { camera = device; preview.holder.setFixedSize(chosenSize.width, chosenSize.height); recordButton.isEnabled = true; recordButton.alpha = 1f; status.text = "Ready to attempt ${methodName()} · tap record"; if (isFinishing) device.close() }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null; status.text = "Camera disconnected." }
                override fun onError(device: CameraDevice, error: Int) { device.close(); camera = null; status.text = "Camera2 open error: $error" }
            }, null)
        } catch (t: Throwable) {
            status.text = "Method unavailable: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun prepareRecorder(): Surface {
        val name = "ZEN_CAM2_METHOD${method}_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Camera")
        }
        outputUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create MediaStore output")
        pfd = contentResolver.openFileDescriptor(outputUri!!, "w")
            ?: throw IllegalStateException("Could not open output file")
        val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        recorder = mr
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) mr.setAudioSource(MediaRecorder.AudioSource.MIC)
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        mr.setVideoSize(chosenSize.width, chosenSize.height)
        mr.setVideoFrameRate(120)
        mr.setVideoEncodingBitRate(50_000_000)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(48000)
        }
        mr.setOutputFile(pfd!!.fileDescriptor)
        mr.prepare()
        recorderSurface = mr.surface
        return recorderSurface!!
    }

    private fun startRecording() {
        val device = camera ?: return
        if (!preview.holder.surface.isValid) return
        try {
            val recSurface = prepareRecorder()
            val previewSurface = preview.holder.surface
            val surfaces = listOf(previewSurface, recSurface)
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(previewSurface); addTarget(recSurface)
                            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                            if (method == 4) {
                                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                                set(CaptureRequest.SENSOR_FRAME_DURATION, 8_333_333L)
                                set(CaptureRequest.SENSOR_EXPOSURE_TIME, 5_000_000L)
                                val iso = getSystemService(CameraManager::class.java).getCameraCharacteristics(cameraId!!).get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                                set(CaptureRequest.SENSOR_SENSITIVITY, iso?.lower ?: 100)
                            } else {
                                chosenRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                            }
                        }.build()
                        if (highSpeed) {
                            val list = (s as CameraConstrainedHighSpeedCaptureSession).createHighSpeedRequestList(request)
                            s.setRepeatingBurst(list, null, null)
                        } else {
                            s.setRepeatingRequest(request, null, null)
                        }
                        recorder?.start()
                        recording = true
                        recordButton.text = "■"; recordButton.isEnabled = true; recordButton.alpha = 1f
                        status.text = "Recording · requested 1920×1080 @ 120fps · ${methodName()}"
                    } catch (t: Throwable) {
                        status.text = "120fps request/session rejected: ${t.message ?: t.javaClass.simpleName}"
                        cleanupRecorder(deleteOutput = true)
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    status.text = "Camera2 rejected the recording session configuration."
                    s.close(); cleanupRecorder(deleteOutput = true)
                }
            }
            if (highSpeed) {
                device.createConstrainedHighSpeedCaptureSession(surfaces, callback, null)
            } else {
                device.createCaptureSession(surfaces, callback, null)
            }
        } catch (t: Throwable) {
            status.text = "Could not start method: ${t.message ?: t.javaClass.simpleName}"
            cleanupRecorder(deleteOutput = true)
        }
    }

    private fun stopRecording() {
        if (!recording) return
        recording = false
        try { session?.stopRepeating(); session?.abortCaptures() } catch (_: Throwable) {}
        try { recorder?.stop(); status.text = "Saved · validating encoded video…" }
        catch (t: Throwable) { status.text = "Recorder finalization failed: ${t.message}"; cleanupRecorder(true); return }
        cleanupRecorder(false)
        recordButton.text = "●"; recordButton.isEnabled = false; recordButton.alpha = 0.4f
        outputUri?.let { uri ->
            val report = validate(uri)
            status.text = "Saved · $report"
        }
    }

    private fun validate(uri: Uri): String {
        val extractor = MediaExtractor()
        return try {
            contentResolver.openFileDescriptor(uri, "r")!!.use { extractor.setDataSource(it.fileDescriptor) }
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: return "no video track found"
            val fmt = extractor.getTrackFormat(index)
            val fps = if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) fmt.getInteger(MediaFormat.KEY_FRAME_RATE) else -1
            val w = fmt.getInteger(MediaFormat.KEY_WIDTH); val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            extractor.selectTrack(index)
            var frames = 0L; var first = -1L; var last = -1L
            while (true) {
                val time = extractor.sampleTime
                if (time < 0) break
                if (first < 0) first = time
                last = time; frames++
                if (!extractor.advance()) break
            }
            val measured = if (frames > 1 && last > first) (frames - 1) * 1_000_000.0 / (last - first) else 0.0
            "${w}x${h}, track fps=$fps, measured average=%.2f fps, samples=$frames".format(Locale.US, measured)
        } catch (t: Throwable) { "validation error: ${t.message}" }
        finally { extractor.release() }
    }

    private fun cleanupRecorder(deleteOutput: Boolean) {
        runCatching { recorder?.reset(); recorder?.release() }; recorder = null
        runCatching { recorderSurface?.release() }; recorderSurface = null
        runCatching { pfd?.close() }; pfd = null
        if (deleteOutput) outputUri?.let { runCatching { contentResolver.delete(it, null, null) } }
        if (deleteOutput) outputUri = null
        runCatching { session?.close() }; session = null
        recordButton.text = "●"; recordButton.isEnabled = camera != null; recordButton.alpha = if (camera != null) 1f else 0.4f
    }

    private fun closeCamera() {
        if (recording) stopRecording()
        runCatching { session?.close() }; session = null
        runCatching { camera?.close() }; camera = null
        cleanupRecorder(false)
    }

    override fun onDestroy() { closeCamera(); super.onDestroy() }
}
