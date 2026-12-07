package com.zenith.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.camera2.*
import android.media.*
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Direct MediaCodec surface recording experiments; no MediaRecorder/Camera1/CameraX. */
class CodecMethodLabActivity : Activity() {
    companion object { const val EXTRA_METHOD = "codec_method"; const val EXTRA_CAMERA_ID = "codec_camera_id" }
    private data class Cfg(val title:String,val mime:String,val bitrate:Int,val mode:Int?=null,val profile:Int?=null,val lowLatency:Boolean=false,val opRate:Int=120,val software:Boolean=false)
    private var method=1
    private lateinit var preview:SurfaceView
    private lateinit var status:TextView
    private lateinit var button:TextView
    private var camera:CameraDevice?=null
    private var session:CameraCaptureSession?=null
    private var codec:MediaCodec?=null
    private var input:Surface?=null
    private var muxer:MediaMuxer?=null
    private var pfd:android.os.ParcelFileDescriptor?=null
    private var uri:Uri?=null
    private var muxerStarted=false
    private var track=-1
    private val recording=AtomicBoolean(false)
    private var drain:Thread?=null
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    private fun cfg():Cfg = when(method) {
        1->Cfg("AVC hardware default",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000)
        2->Cfg("HEVC hardware default",MediaFormat.MIMETYPE_VIDEO_HEVC,50_000_000)
        3->Cfg("AVC High profile",MediaFormat.MIMETYPE_VIDEO_AVC,60_000_000,profile=MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
        4->Cfg("HEVC Main profile",MediaFormat.MIMETYPE_VIDEO_HEVC,60_000_000,profile=MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
        5->Cfg("AVC CBR",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        6->Cfg("AVC VBR",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        7->Cfg("AVC CQ",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
        8->Cfg("HEVC CBR",MediaFormat.MIMETYPE_VIDEO_HEVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        9->Cfg("HEVC VBR",MediaFormat.MIMETYPE_VIDEO_HEVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
        10->Cfg("HEVC CQ",MediaFormat.MIMETYPE_VIDEO_HEVC,50_000_000,MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
        11->Cfg("AVC low-latency",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000,lowLatency=true)
        12->Cfg("HEVC low-latency",MediaFormat.MIMETYPE_VIDEO_HEVC,50_000_000,lowLatency=true)
        13->Cfg("AVC 240fps operating-rate",MediaFormat.MIMETYPE_VIDEO_AVC,70_000_000,opRate=240)
        14->Cfg("HEVC 240fps operating-rate",MediaFormat.MIMETYPE_VIDEO_HEVC,70_000_000,opRate=240)
        15->Cfg("AVC software fallback",MediaFormat.MIMETYPE_VIDEO_AVC,20_000_000,software=true)
        else->Cfg("AVC hardware default · Camera2 profile",MediaFormat.MIMETYPE_VIDEO_AVC,50_000_000)
    }
    override fun onCreate(b:Bundle?) {
        super.onCreate(b)
        method=intent.getIntExtra(EXTRA_METHOD,1).coerceIn(1,30)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root=FrameLayout(this).apply{setBackgroundColor(Color.BLACK)}
        preview=SurfaceView(this); root.addView(preview,FrameLayout.LayoutParams(-1,-1))
        root.addView(TextView(this).apply{text="‹  TEST $method/30 · CAMERA ID "+(intent.getStringExtra(EXTRA_CAMERA_ID) ?: "AUTO");setTextColor(-1);textSize=14f;setPadding(dp(16),dp(14),0,dp(14));setBackgroundColor(0x99000000.toInt());setOnClickListener{finish()}},FrameLayout.LayoutParams(-1,dp(52),Gravity.TOP))
        val panel=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(14),dp(14),dp(14),dp(20));setBackgroundColor(0xAA000000.toInt())}
        status=TextView(this).apply{text=(if(method<=15) cfg().title else "Camera2 capture-request profile $method")+"\nDirect MediaCodec input-surface test · requested 1080p120";setTextColor(-1);textSize=12f;gravity=Gravity.CENTER;setPadding(0,0,0,dp(12))}
        button=TextView(this).apply{text="●";textSize=30f;gravity=Gravity.CENTER;setTextColor(-1);background=android.graphics.drawable.GradientDrawable().apply{shape=android.graphics.drawable.GradientDrawable.OVAL;setColor(0xFFE53935.toInt())};isEnabled=false;alpha=.4f;setOnClickListener{if(recording.get())stopRec()else startRec()}}
        panel.addView(status);panel.addView(button,LinearLayout.LayoutParams(dp(76),dp(76)));root.addView(panel,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));setContentView(root)
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.CAMERA),1501) else preview.post{openCam()}
    }
    override fun onRequestPermissionsResult(r:Int,p:Array<out String>,g:IntArray){super.onRequestPermissionsResult(r,p,g);if(r==1501&&g.firstOrNull()==PackageManager.PERMISSION_GRANTED)preview.post{openCam()}else status.text="Camera permission denied"}
    @SuppressLint("MissingPermission") private fun openCam(){
        try{
            val m=getSystemService(CameraManager::class.java)
            val requestedId=intent.getStringExtra(EXTRA_CAMERA_ID)
            val id=if(requestedId!=null){if(!m.cameraIdList.contains(requestedId))error("Requested camera ID $requestedId is unavailable");requestedId}else{m.cameraIdList.filter{m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING)==CameraCharacteristics.LENS_FACING_BACK}.maxByOrNull{val s=m.getCameraCharacteristics(it).get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);(s?.width?:0).toLong()*(s?.height?:0)}?:error("No rear camera")}
            m.openCamera(id,object:CameraDevice.StateCallback(){
                override fun onOpened(d:CameraDevice){camera=d;button.isEnabled=true;button.alpha=1f;status.text=cfg().title+"\nCamera opened. Start a short test."}
                override fun onDisconnected(d:CameraDevice){d.close();camera=null;status.text="Camera disconnected"}
                override fun onError(d:CameraDevice,e:Int){d.close();camera=null;status.text="Camera open error $e"}
            },null)
        }catch(t:Throwable){status.text="CAMERA_OPEN: "+t.javaClass.simpleName+": "+t.message}
    }

    private fun applyAdditionalProfile(builder: CaptureRequest.Builder, cameraId: String): String {
        if (method <= 15) return "Encoder-only test · standard Camera2 request"
        val manager = getSystemService(CameraManager::class.java)
        val chars = manager.getCameraCharacteristics(cameraId)
        val keys = chars.getAvailableCaptureRequestKeys().toSet()
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
        fun <T> setIfSupported(key: CaptureRequest.Key<T>, value: T, label: String): String {
            if (!keys.contains(key)) return "$label: UNSUPPORTED"
            return runCatching { builder.set(key, value); "$label: applied" }
                .getOrElse { "$label: rejected (${it.javaClass.simpleName})" }
        }
        return when (method) {
            16 -> { val r=ranges.firstOrNull { it.lower==120 && it.upper==120 } ?: return "AE 120–120 NOT ADVERTISED · $ranges"; setIfSupported(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,r,"AE 120–120") }
            17 -> { val r=ranges.firstOrNull { it.lower==60 && it.upper==120 } ?: return "AE 60–120 NOT ADVERTISED · $ranges"; setIfSupported(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,r,"AE 60–120") }
            18 -> { val r=ranges.maxByOrNull { it.upper } ?: return "No AE ranges advertised"; setIfSupported(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,r,"Highest AE range $r") }
            19 -> setIfSupported(CaptureRequest.CONTROL_AE_MODE,CaptureRequest.CONTROL_AE_MODE_ON,"AE mode ON")
            20 -> setIfSupported(CaptureRequest.CONTROL_AE_LOCK,false,"AE lock OFF")
            21 -> setIfSupported(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_50HZ,"Antibanding 50Hz")
            22 -> setIfSupported(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_60HZ,"Antibanding 60Hz")
            23 -> { val a=chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toList() ?: emptyList(); if(!a.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)) "Video stabilization ON NOT ADVERTISED · $a" else setIfSupported(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON,"Video stabilization ON") }
            24 -> { val a=chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toList() ?: emptyList(); if(!a.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)) "OIS ON NOT ADVERTISED · $a" else setIfSupported(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON,"OIS ON") }
            25 -> setIfSupported(CaptureRequest.NOISE_REDUCTION_MODE,CaptureRequest.NOISE_REDUCTION_MODE_OFF,"Noise reduction OFF")
            26 -> setIfSupported(CaptureRequest.NOISE_REDUCTION_MODE,CaptureRequest.NOISE_REDUCTION_MODE_FAST,"Noise reduction FAST")
            27 -> setIfSupported(CaptureRequest.EDGE_MODE,CaptureRequest.EDGE_MODE_OFF,"Edge mode OFF")
            28 -> setIfSupported(CaptureRequest.EDGE_MODE,CaptureRequest.EDGE_MODE_FAST,"Edge mode FAST")
            29 -> setIfSupported(CaptureRequest.TONEMAP_MODE,CaptureRequest.TONEMAP_MODE_FAST,"Tone map FAST")
            30 -> setIfSupported(CaptureRequest.HOT_PIXEL_MODE,CaptureRequest.HOT_PIXEL_MODE_OFF,"Hot pixel correction OFF")
            else -> "Unknown profile"
        }
    }

    private fun encoderInfo(c:Cfg):MediaCodecInfo{
        val candidates=MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter{it.isEncoder&&it.supportedTypes.any{x->x.equals(c.mime,true)}&&(if(c.software)it.isSoftwareOnly else it.isHardwareAccelerated)}
        for(i in candidates){
            val caps=runCatching{i.getCapabilitiesForType(c.mime)}.getOrNull()?:continue
            val v=caps.videoCapabilities?:continue
            if(!runCatching{v.areSizeAndRateSupported(1920,1080,120.0)}.getOrDefault(false))continue
            if(c.mode!=null&&!caps.encoderCapabilities.isBitrateModeSupported(c.mode))continue
            if(c.profile!=null&&caps.profileLevels.none{it.profile==c.profile})continue
            return i
        }
        error("No matching "+(if (c.software) "software " else "hardware ")+c.mime+" encoder advertises 1080p120 and requested settings")
    }
    private fun makeOutput(){
        val v=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,"ZEN_CODEC_M"+method+"_"+System.currentTimeMillis()+".mp4");put(MediaStore.MediaColumns.MIME_TYPE,"video/mp4");put(MediaStore.MediaColumns.RELATIVE_PATH,"DCIM/Camera")}
        uri=contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,v)?:error("MediaStore output creation failed")
        pfd=contentResolver.openFileDescriptor(uri!!,"w")?:error("Output descriptor unavailable")
        muxer=MediaMuxer(pfd!!.fileDescriptor,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }
    private fun startRec(){
        val d=camera?:return
        try{
            makeOutput()
            val c=cfg();val info=encoderInfo(c)
            val f=MediaFormat.createVideoFormat(c.mime,1920,1080).apply{
                setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE,c.bitrate);setInteger(MediaFormat.KEY_FRAME_RATE,120);setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
                setInteger(MediaFormat.KEY_OPERATING_RATE,c.opRate);c.mode?.let{setInteger(MediaFormat.KEY_BITRATE_MODE,it)};c.profile?.let{setInteger(MediaFormat.KEY_PROFILE,it)};if(c.lowLatency)setInteger("low-latency",1)
            }
            codec=MediaCodec.createByCodecName(info.name);codec!!.configure(f,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);input=codec!!.createInputSurface();codec!!.start()
            val ps=preview.holder.surface
            d.createCaptureSession(listOf(ps,input!!),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession){session=s;try{
                    val rb=d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply{addTarget(ps);addTarget(input!!);set(CaptureRequest.CONTROL_MODE,CameraMetadata.CONTROL_MODE_AUTO)}
                    val profile=applyAdditionalProfile(rb,d.id)
                    val req=rb.build()
                    s.setRepeatingRequest(req,null,null);recording.set(true);button.text="■";status.text="Recording via "+info.name+"\nCamera ID "+d.id+"\n"+profile+"\nSensor fps is measured, not assumed.";drainOutput()
                }catch(t:Throwable){status.text="SESSION_START: "+t.javaClass.simpleName+": "+t.message;cleanup(true)}}
                override fun onConfigureFailed(s:CameraCaptureSession){status.text="SESSION_CONFIGURE: preview + encoder surface rejected";s.close();cleanup(true)}
            },null)
        }catch(t:Throwable){status.text="ENCODER_SETUP: "+t.javaClass.simpleName+": "+t.message;cleanup(true)}
    }
    private fun drainOutput(){
        drain=Thread{
            val bi=MediaCodec.BufferInfo();var eos=false
            try{while(!eos){val c=codec?:break;when(val ix=c.dequeueOutputBuffer(bi,10_000)){
                MediaCodec.INFO_TRY_AGAIN_LATER->Unit
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED->{if(muxerStarted)error("Encoder format changed twice");track=muxer!!.addTrack(c.outputFormat);muxer!!.start();muxerStarted=true}
                else->if(ix>=0){val b=c.getOutputBuffer(ix);if(b!=null&&bi.size>0&&muxerStarted&&bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){b.position(bi.offset);b.limit(bi.offset+bi.size);muxer!!.writeSampleData(track,b,bi)};eos=bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0;c.releaseOutputBuffer(ix,false)}
            }}}catch(t:Throwable){runOnUiThread{status.text="ENCODER_DRAIN: "+t.javaClass.simpleName+": "+t.message}}
            runOnUiThread{finishOutput()}
        }.apply{name="CodecDrain";start()}
    }
    private fun stopRec(){if(!recording.compareAndSet(true,false))return;runCatching{session?.stopRepeating();session?.abortCaptures()};runCatching{codec?.signalEndOfInputStream()};button.isEnabled=false;status.text="Finalizing and measuring encoded samples…"}
    private fun finishOutput(){
        val saved=uri
        runCatching{if(muxerStarted)muxer?.stop()};muxerStarted=false
        cleanup(false);button.text="●";button.isEnabled=camera!=null
        if(saved!=null)status.text="Saved · "+measure(saved)
    }
    private fun measure(u:Uri):String{
        val ex=MediaExtractor();return try{contentResolver.openFileDescriptor(u,"r")!!.use{ex.setDataSource(it.fileDescriptor)};val i=(0 until ex.trackCount).firstOrNull{ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true}?:return "no video track";val f=ex.getTrackFormat(i);ex.selectTrack(i);var n=0L;var a=-1L;var z=-1L;while(true){val t=ex.sampleTime;if(t<0)break;if(a<0)a=t;z=t;n++;if(!ex.advance())break};val fps=if(n>1&&z>a)(n-1)*1_000_000.0/(z-a)else 0.0;"samples=$n · measured=%.2f fps · track="+(if(f.containsKey(MediaFormat.KEY_FRAME_RATE))f.getInteger(MediaFormat.KEY_FRAME_RATE)else "unspecified")+" · "+f.getInteger(MediaFormat.KEY_WIDTH)+"x"+f.getInteger(MediaFormat.KEY_HEIGHT)}catch(t:Throwable){"VALIDATION: "+t.message}finally{ex.release()}
    }
    private fun cleanup(delete:Boolean){
        recording.set(false);runCatching{session?.close()};session=null;runCatching{codec?.stop()};runCatching{codec?.release()};codec=null;runCatching{input?.release()};input=null
        runCatching{if(muxerStarted)muxer?.stop()};runCatching{muxer?.release()};muxer=null;muxerStarted=false;track=-1;runCatching{pfd?.close()};pfd=null
        if(delete)uri?.let{runCatching{contentResolver.delete(it,null,null)}};if(delete)uri=null
    }
    override fun onDestroy(){if(recording.get()){recording.set(false);runCatching{session?.stopRepeating()};runCatching{codec?.signalEndOfInputStream()}};runCatching{drain?.join(1000)};cleanup(false);runCatching{camera?.close()};camera=null;super.onDestroy()}
}
