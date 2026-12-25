package local.z30.assistant.shoot

import android.graphics.Bitmap
import android.media.*
import android.opengl.*
import android.opengl.GLES20.*
import android.view.Surface
import java.io.File
import java.nio.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

private const val AVC = "video/avc"
private const val SURFACE = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
internal fun bitrate(size: Size) = if (size.height == 1080) 8000000 else 4000000

fun encoders(): Map<Size,String> {
    val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
    return movieSizes.mapNotNull { size ->
        codecs.firstOrNull { codec ->
            runCatching {
                val caps = codec.getCapabilitiesForType(AVC)
                val video = checkNotNull(caps.videoCapabilities)
                SURFACE in caps.colorFormats && video.areSizeAndRateSupported(size.width,size.height,10.0) &&
                    video.bitrateRange.contains(bitrate(size))
            }.getOrDefault(false)
        }?.let { size to it.name }
    }.toMap()
}

class Avc(private val size: Size,private val job: Job) : AutoCloseable {
    private lateinit var codec: MediaCodec
    private lateinit var mux: MediaMuxer
    private var surface: Surface? = null
    private val renderer = Renderer()
    private var track = -1
    private var written = 0
    private var submitted = 0
    private val info = MediaCodec.BufferInfo()

    fun open(file: File,name: String) {
        codec = MediaCodec.createByCodecName(name)
        val format = MediaFormat.createVideoFormat(AVC,size.width,size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,SURFACE)
            setInteger(MediaFormat.KEY_FRAME_RATE,10)
            setInteger(MediaFormat.KEY_BIT_RATE,bitrate(size))
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1)
        }
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        val input = codec.createInputSurface()
        surface = input
        codec.start()
        mux = MediaMuxer(file.absolutePath,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        renderer.open(input,size)
    }
    fun append(image: Bitmap,time: Long) {
        drain(false)
        renderer.draw(image,time)
        submitted++
        drain(false)
    }
    fun finish() {
        codec.signalEndOfInputStream()
        drain(true)
        check(written == submitted && track >= 0) { "编码丢帧" }
        mux.stop()
        close()
    }
    private fun drain(end: Boolean) {
        val start = System.nanoTime()
        while (true) {
            job.ensureActive()
            check(System.nanoTime()-start < 15_000_000_000L) { "视频编码超时" }
            when (val index = codec.dequeueOutputBuffer(info,if (end) 10000L else 0L)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(track == -1)
                    track = mux.addTrack(codec.outputFormat)
                    mux.start()
                }
                else -> if (index >= 0) {
                    try {
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(track >= 0)
                            mux.writeSampleData(track,checkNotNull(codec.getOutputBuffer(index)),info)
                            written++
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            check(end)
                            return
                        }
                    } finally { codec.releaseOutputBuffer(index,false) }
                }
            }
        }
    }
    private var closed = false
    override fun close() {
        if (closed) return
        closed = true
        runCatching { renderer.close() }
        runCatching { surface?.release() }
        if (::codec.isInitialized) runCatching { codec.release() }
        if (::mux.isInitialized) mux.release()
    }
}

private class Renderer {
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f))
        position(0)
    }
    private fun shader(type: Int,source: String): Int {
        val id = glCreateShader(type)
        glShaderSource(id,source)
        glCompileShader(id)
        val status = IntArray(1)
        glGetShaderiv(id,GL_COMPILE_STATUS,status,0)
        check(status[0] == GL_TRUE)
        return id
    }
    fun open(input: Surface,size: Size) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(EGL14.eglInitialize(display,IntArray(2),0,IntArray(2),0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
            EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,
            0x3142,1,EGL14.EGL_NONE) // EGL_RECORDABLE_ANDROID
        check(EGL14.eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0))
        val config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE),0)
        window = EGL14.eglCreateWindowSurface(display,config,input,intArrayOf(EGL14.EGL_NONE),0)
        check(EGL14.eglMakeCurrent(display,window,window,context))
        val program = glCreateProgram()
        glAttachShader(program,shader(GL_VERTEX_SHADER,
            "attribute vec2 p; varying vec2 uv; void main(){ gl_Position=vec4(p,0.,1.); uv=vec2(.5)+p*vec2(.5,-.5); }"))
        glAttachShader(program,shader(GL_FRAGMENT_SHADER,
            "precision mediump float; varying vec2 uv; uniform sampler2D tex; void main(){gl_FragColor=texture2D(tex,uv);}"))
        glBindAttribLocation(program,0,"p")
        glLinkProgram(program)
        glUseProgram(program)
        glViewport(0,0,size.width,size.height)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,quad)
        val ids = IntArray(1)
        glGenTextures(1,ids,0)
        glBindTexture(GL_TEXTURE_2D,ids[0])
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        check(glGetError() == GL_NO_ERROR)
    }
    fun draw(bitmap: Bitmap,ns: Long) {
        GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0)
        glDrawArrays(GL_TRIANGLE_STRIP,0,4)
        check(glGetError() == GL_NO_ERROR)
        check(EGLExt.eglPresentationTimeANDROID(display,window,ns))
        check(EGL14.eglSwapBuffers(display,window))
    }
    fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }
}
