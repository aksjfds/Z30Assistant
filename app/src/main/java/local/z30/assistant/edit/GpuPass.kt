package local.z30.assistant.edit

import android.opengl.*
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteBuffer
import java.nio.ByteOrder
import jp.co.cyberagent.android.gpuimage.filter.GPUImageBrightnessFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageContrastFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageSaturationFilter
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlin.math.abs

class PreviewGate {
    var disabled = false
        private set
    fun attempt(render: () -> IntArray): IntArray? {
        if (disabled) return null
        return try { render() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { disabled = true; null }
        catch (_: LinkageError) { disabled = true; null }
        catch (_: OutOfMemoryError) { disabled = true; null }
    }
}

object GpuPass {
    private val gate = PreviewGate()
    private val worker by lazy {
        val thread = HandlerThread("photo-gl").apply { start() }
        Handler(thread.looper).asCoroutineDispatcher()
    }
    private var verified = false
    suspend fun preview(data: IntArray,w: Int,h: Int,r: EditRecipe,cube: CubeReader?): IntArray {
        val job = currentCoroutineContext().job
        val cpu = CpuPipeline(r,cube)
        cpu.process(data,middle = false,after = false) { job.ensureActive() }
        val accelerated = if ((1..3).any { r.values[it] != 0 }) withContext(worker) {
            gate.attempt {
                val gl = FilterContext()
                try {
                    gl.open()
                    if (!verified) {
                        val pixels = intArrayOf(0xff0033ff.toInt(),0xff12ba56.toInt(),-1,-0x1000000)
                        val test = EditRecipe().value(1,12).value(2,-21).value(3,35)
                        val result = gl.render(pixels,2,2,test)
                        CpuPipeline(test).process(pixels)
                        for (i in pixels.indices) for (shift in listOf(0,8,16,24))
                            check(abs(((result[i] ushr shift) and 255)-((pixels[i] ushr shift) and 255)) <= 1)
                        verified = true
                    }
                    job.ensureActive()
                    gl.render(data,w,h,r)
                } finally { gl.close() }
            }
        } else null
        val output = accelerated ?: data
        cpu.process(output,before = false,middle = accelerated == null) { job.ensureActive() }
        return output
    }
}

// RGBA rows stay in texture order on both upload and readback.
private class FilterContext {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var surface = EGL14.EGL_NO_SURFACE
    fun open() {
        val tmp = IntArray(1)
        check(EGL14.eglInitialize(display,tmp,0,tmp,0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_RENDERABLE_TYPE,
            EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
            EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display,attrs,0,configs,0,1,tmp,0))
        val config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE),0)
        surface = EGL14.eglCreatePbufferSurface(display,config,
            intArrayOf(EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE),0)
        check(EGL14.eglMakeCurrent(display,surface,surface,context))
        glDisable(GL_BLEND)
        glDisable(GL_DITHER)
    }
    private fun shader(type: Int,code: String): Int {
        val id = glCreateShader(type)
        glShaderSource(id,code)
        glCompileShader(id)
        val ok = IntArray(1)
        glGetShaderiv(id,GL_COMPILE_STATUS,ok,0)
        check(ok[0] == GL_TRUE)
        return id
    }
    fun render(p: IntArray,w: Int,h: Int,r: EditRecipe): IntArray {
        val limit = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE,limit,0)
        check(maxOf(w,h) <= limit[0])
        val buffer = ByteBuffer.allocateDirect(w*h*4)
        for (color in p) for (i in 0..3)
            buffer.put((color ushr (if (i == 3) 24 else 16-i*8)).toByte())
        buffer.rewind()
        val textures = IntArray(2)
        val fb = IntArray(1)
        glGenTextures(2,textures,0)
        glGenFramebuffers(1,fb,0)
        glBindFramebuffer(GL_FRAMEBUFFER,fb[0])
        glActiveTexture(GL_TEXTURE0)
        for (i in 0..1) {
            glBindTexture(GL_TEXTURE_2D,textures[i])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,if (i == 0) buffer else null)
        }
        val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        quad.put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f))
        quad.rewind()
        glViewport(0,0,w,h)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,quad)
        val vertex = shader(GL_VERTEX_SHADER,"attribute vec2 p; varying highp vec2 textureCoordinate;"+
            "void main(){ gl_Position=vec4(p,0.,1.); textureCoordinate=(p+1.)*.5; }")
        val passes = listOf("brightness" to GPUImageBrightnessFilter.BRIGHTNESS_FRAGMENT_SHADER,
            "contrast" to GPUImageContrastFilter.CONTRAST_FRAGMENT_SHADER,
            "saturation" to GPUImageSaturationFilter.SATURATION_FRAGMENT_SHADER)
        var src = 0
        passes.forEachIndexed { index,(name,code) ->
            val value = r.values[index+1]
            if (value == 0) return@forEachIndexed
            val program = glCreateProgram()
            glAttachShader(program,vertex)
            glAttachShader(program,shader(GL_FRAGMENT_SHADER,code))
            glBindAttribLocation(program,0,"p")
            glLinkProgram(program)
            glGetProgramiv(program,GL_LINK_STATUS,limit,0)
            check(limit[0] == GL_TRUE)
            glUseProgram(program)
            glUniform1i(glGetUniformLocation(program,"inputImageTexture"),0)
            val loc = glGetUniformLocation(program,name)
            check(loc >= 0)
            glUniform1f(loc,value/100f+if (index == 0) 0f else 1f)
            glBindTexture(GL_TEXTURE_2D,textures[src])
            src = 1-src
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,textures[src],0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
            glDrawArrays(GL_TRIANGLE_STRIP,0,4)
            check(glGetError() == GL_NO_ERROR)
        }
        buffer.rewind()
        glReadPixels(0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,buffer)
        check(glGetError() == GL_NO_ERROR)
        buffer.rewind()
        fun next() = buffer.get().toInt() and 255
        return IntArray(w*h) { (next() shl 16) or (next() shl 8) or next() or (next() shl 24) }
    }
    fun close() {
        EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }
}
