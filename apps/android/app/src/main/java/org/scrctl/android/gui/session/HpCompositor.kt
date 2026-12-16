package org.scrctl.android.gui.session

import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** Created, drawn and released on the same dedicated decoder thread. */
internal class HpCompositor : AutoCloseable {
    private val display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private val callbacks = HandlerThread("hp-frame")
    private val frames = Semaphore(0)
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val names = IntArray(2)
    private val fbo = IntArray(1)
    private val matrix = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val vertices = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f,-1f, 1f,-1f, -1f,1f, 1f,1f)); position(0) }
    private var external = 0
    private var standard = 0
    private val desktop = HpDesktop()
    private val extent = IntArray(2)
    val pending: Boolean get() = desktop.pending
    val complete: Boolean get() = desktop.complete

    fun setup(output: Surface): Surface {
        check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0))
        val attrs = intArrayOf(EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_NONE)
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        check(eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
            intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE), 0)
        check(context != EGL_NO_CONTEXT)
        window = eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL_NONE), 0)
        check(window != EGL_NO_SURFACE && eglMakeCurrent(display, window, window, context))
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, count, 0)
        check(count[0] >= HpDesktop.WIDTH)
        external = program(true)
        standard = program(false)
        glGenTextures(2, names, 0)
        for ((i, type) in listOf(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_2D).withIndex()) {
            glBindTexture(type, names[i])
            glTexParameteri(type, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(type, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(type, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(type, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        }
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, HpDesktop.WIDTH, HpDesktop.HEIGHT, 0,
            GL_RGBA, GL_UNSIGNED_BYTE, null)
        glGenFramebuffers(1, fbo, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, names[1], 0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
        callbacks.start()
        val stream = SurfaceTexture(names[0])
        texture = stream
        stream.setDefaultBufferSize(HpDesktop.WIDTH, HpDesktop.ROWS)
        stream.setOnFrameAvailableListener({ frames.release() }, Handler(callbacks.looper))
        return Surface(stream).also { input = it }
    }

    fun clear() = desktop.clear()

    fun accept(strip: Int, stamp: Int): Boolean {
        // Consume this strip before releasing another codec output. SurfaceTexture
        // can otherwise discard a strip when two arrive before updateTexImage.
        check(frames.tryAcquire(750, TimeUnit.MILLISECONDS))
        val stream = checkNotNull(texture)
        stream.updateTexImage()
        stream.getTransformMatrix(matrix)
        val previous = desktop.begin(stamp)
        if (previous) present()
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[0])
        // The lower 16 rows of strip 3 fall outside the framebuffer.
        glViewport(0, HpDesktop.bottom(strip), HpDesktop.WIDTH, HpDesktop.ROWS)
        draw(external, GL_TEXTURE_EXTERNAL_OES, names[0], matrix)
        if (desktop.updated(strip)) {
            present()
            return true
        }
        return previous
    }

    fun present() {
        check(desktop.pending)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        check(eglQuerySurface(display, window, EGL_WIDTH, extent, 0) &&
            eglQuerySurface(display, window, EGL_HEIGHT, extent, 1))
        glViewport(0, 0, extent[0], extent[1])
        draw(standard, GL_TEXTURE_2D, names[1], identity)
        check(eglSwapBuffers(display, window))
        desktop.presented()
    }

    private fun draw(program: Int, type: Int, texture: Int, matrix: FloatArray) {
        glUseProgram(program)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(type, texture)
        glUniformMatrix4fv(glGetUniformLocation(program, "transform"), 1, false, matrix, 0)
        glUniform1i(glGetUniformLocation(program, "imageTex"), 0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, vertices)
        glEnableVertexAttribArray(0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        check(glGetError() == GL_NO_ERROR)
    }

    private fun program(oes: Boolean): Int {
        val id = glCreateProgram()
        val result = IntArray(1)
        fun attach(kind: Int, source: String) {
            val shader = glCreateShader(kind)
            glShaderSource(shader, source)
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, result, 0)
            check(result[0] == GL_TRUE)
            glAttachShader(id, shader)
            glDeleteShader(shader)
        }
        attach(GL_VERTEX_SHADER, """
            attribute vec2 position;
            uniform mat4 transform;
            varying highp vec2 uv;
            void main() {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = (transform * vec4(position * 0.5 + 0.5, 0.0, 1.0)).xy;
            }
        """.trimIndent())
        val header = if (oes) "#extension GL_OES_EGL_image_external : require\n" else ""
        val sampler = if (oes) "samplerExternalOES" else "sampler2D"
        attach(GL_FRAGMENT_SHADER, header + """
            precision highp float;
            uniform $sampler imageTex;
            varying highp vec2 uv;
            void main() { gl_FragColor = texture2D(imageTex, uv); }
        """.trimIndent())
        glBindAttribLocation(id, 0, "position")
        glLinkProgram(id)
        glGetProgramiv(id, GL_LINK_STATUS, result, 0)
        check(result[0] == GL_TRUE)
        return id
    }

    override fun close() {
        input?.release()
        texture?.release()
        if (callbacks.isAlive) callbacks.quitSafely()
        if (display == EGL_NO_DISPLAY) return
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
        if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        eglReleaseThread()
        eglTerminate(display)
    }
}
