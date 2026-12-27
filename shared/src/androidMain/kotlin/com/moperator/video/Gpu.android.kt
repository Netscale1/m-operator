package com.moperator.video

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20.*
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** OpenGL ES 2 on a private EGL context. */
internal actual class Gpu actual constructor() {
    private class Texture(val id: Int, val framebuffer: Int, override var width: Int, override var height: Int) : GpuTexture() {
        var config: Bitmap.Config? = null
        var appliedLinear = true
        var appliedRepeat = false
    }

    private class Program(val id: Int) {
        var imageWidth = 0
        var imageHeight = 0
        private val uniforms = mutableMapOf<String, Int>()
        fun location(name: String): Int = uniforms.getOrPut(name) { glGetUniformLocation(id, name) }
    }

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private val programs = mutableMapOf<Shader, Program>()
    private val textures = mutableListOf<Texture>()
    private val vertices = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, -1f, 1f, 1f, 1f, -1f, -1f, 1f, 1f, 1f, -1f)); position(0)
    }
    private var input: Texture? = null
    private var activeUnit = 0
    private var currentProgram = 0
    private var currentFramebuffer = -1
    private var viewportW = 0
    private var viewportH = 0
    private var pixels = ByteBuffer.allocateDirect(0)
    private var staging = ByteBuffer.allocateDirect(0)
    private val pictures = arrayOfNulls<Bitmap>(PICTURES)
    private var picture = 0
    private var closed = false

    /** Every call detaches its context, so an export coroutine can resume on a different worker. */
    @Synchronized
    actual fun <T> session(block: () -> T): T {
        check(!closed)
        val priorDisplay = EGL14.eglGetCurrentDisplay()
        val priorContext = EGL14.eglGetCurrentContext()
        val priorDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val priorRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        try {
            if (context == EGL14.EGL_NO_CONTEXT) initialize()
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            glDisable(GL_BLEND)
            glEnable(GL_DITHER)
            vertices.position(0)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, vertices)
            glActiveTexture(GL_TEXTURE0)
            activeUnit = 0
            currentProgram = 0
            currentFramebuffer = -1
            viewportW = 0
            viewportH = 0
            return block()
        } finally {
            if (priorDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglMakeCurrent(priorDisplay, priorDraw, priorRead, priorContext)
            else if (display != EGL14.EGL_NO_DISPLAY) EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
    }

    actual fun input(source: Bitmap): GpuTexture {
        val t = input ?: texture(0, 0).also { input = it }
        bind(t, 0)
        if (t.width == source.width && t.height == source.height && t.config == source.config) {
            upload(source, replace = true)
        } else {
            upload(source, replace = false)
            t.width = source.width
            t.height = source.height
            t.config = source.config
        }
        return t
    }

    /** Copies [source] into the bound texture. Plain GL calls cover the usual format; GLUtils handles the others. */
    private fun upload(source: Bitmap, replace: Boolean) {
        val w = source.width
        val h = source.height
        if (source.config != Bitmap.Config.ARGB_8888 || source.rowBytes != w * 4) {
            if (replace) GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, source)
            else GLUtils.texImage2D(GL_TEXTURE_2D, 0, source, 0)
            return
        }
        if (staging.capacity() != source.byteCount) staging = ByteBuffer.allocateDirect(source.byteCount)
        staging.clear()
        source.copyPixelsToBuffer(staging)
        staging.rewind()
        if (replace) glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, staging)
        else glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, staging)
    }

    actual fun constant(pixels: Pixels): GpuTexture {
        val t = texture(pixels.width, pixels.height)
        val bmp = Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        upload(bmp, replace = false)
        bmp.recycle()
        return t
    }

    actual fun target(width: Int, height: Int): GpuTexture {
        val tex = texture(width, height, framebuffer = true)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glBindFramebuffer(GL_FRAMEBUFFER, tex.framebuffer)
        currentFramebuffer = tex.framebuffer
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex.id, 0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "Incomplete video framebuffer" }
        return tex
    }

    actual fun release(texture: GpuTexture) {
        val t = texture as Texture
        if (t.framebuffer != 0) glDeleteFramebuffers(1, intArrayOf(t.framebuffer), 0)
        if (currentFramebuffer == t.framebuffer) currentFramebuffer = -1
        glDeleteTextures(1, intArrayOf(t.id), 0)
        textures.remove(t)
    }

    actual fun draw(shader: Shader, target: GpuTexture, image: GpuTexture, extra: List<GpuTexture>, uniforms: FloatArray) {
        val t = target as Texture
        val src = image as Texture
        val program = program(shader)
        if (currentFramebuffer != t.framebuffer) {
            glBindFramebuffer(GL_FRAMEBUFFER, t.framebuffer)
            currentFramebuffer = t.framebuffer
        }
        if (viewportW != t.width || viewportH != t.height) {
            glViewport(0, 0, t.width, t.height)
            viewportW = t.width
            viewportH = t.height
        }
        if (currentProgram != program.id) {
            glUseProgram(program.id)
            currentProgram = program.id
        }
        bind(src, 0)
        glUniform1i(program.location("image"), 0)
        if (program.imageWidth != src.width || program.imageHeight != src.height) {
            glUniform2f(program.location("texel"), 1f / src.width, 1f / src.height)
            program.imageWidth = src.width
            program.imageHeight = src.height
        }
        extra.forEachIndexed { i, e ->
            bind(e as Texture, i + 1)
            glUniform1i(program.location(shader.samplers[i]), i + 1)
        }
        var i = 0
        for ((name, size) in shader.uniforms) {
            val at = program.location(name)
            when (size) {
                1 -> glUniform1f(at, uniforms[i])
                2 -> glUniform2f(at, uniforms[i], uniforms[i + 1])
                3 -> glUniform3f(at, uniforms[i], uniforms[i + 1], uniforms[i + 2])
                else -> glUniform4f(at, uniforms[i], uniforms[i + 1], uniforms[i + 2], uniforms[i + 3])
            }
            i += size
        }
        glDrawArrays(GL_TRIANGLES, 0, 6)
    }

    actual fun read(image: GpuTexture): com.moperator.gfx.Bitmap {
        val t = image as Texture
        val w = t.width
        val h = t.height
        if (currentFramebuffer != t.framebuffer) {
            glBindFramebuffer(GL_FRAMEBUFFER, t.framebuffer)
            currentFramebuffer = t.framebuffer
        }
        if (pixels.capacity() != w * h * 4) pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        picture = (picture + 1) % PICTURES
        val bitmap = pictures[picture]?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { pictures[picture] = it }
        pixels.clear()
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
        check(glGetError() == GL_NO_ERROR) { "Video filter readback failed" }
        pixels.rewind()
        return bitmap.apply { copyPixelsFromBuffer(pixels) }
    }

    /** Binds [t] to [unit] with the filtering and wrapping it carries, which GL stores on the texture object. */
    private fun bind(t: Texture, unit: Int) {
        if (activeUnit != unit) {
            glActiveTexture(GL_TEXTURE0 + unit)
            activeUnit = unit
        }
        glBindTexture(GL_TEXTURE_2D, t.id)
        if (t.appliedLinear != t.linear) {
            val filter = if (t.linear) GL_LINEAR else GL_NEAREST
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter)
            t.appliedLinear = t.linear
        }
        if (t.appliedRepeat != t.repeat) {
            val wrap = if (t.repeat) GL_REPEAT else GL_CLAMP_TO_EDGE
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap)
            t.appliedRepeat = t.repeat
        }
    }

    private fun texture(width: Int, height: Int, framebuffer: Boolean = false): Texture {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        val fbo = IntArray(1)
        if (framebuffer) glGenFramebuffers(1, fbo, 0)
        val t = Texture(ids[0], fbo[0], width, height)
        textures.add(t)
        if (activeUnit != 0) {
            glActiveTexture(GL_TEXTURE0)
            activeUnit = 0
        }
        glBindTexture(GL_TEXTURE_2D, t.id)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return t
    }

    private fun program(shader: Shader): Program = programs.getOrPut(shader) {
        fun compile(type: Int, code: String): Int {
            val id = glCreateShader(type)
            glShaderSource(id, code)
            glCompileShader(id)
            val status = IntArray(1)
            glGetShaderiv(id, GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val error = glGetShaderInfoLog(id)
                glDeleteShader(id)
                error(error)
            }
            return id
        }
        val vertex = compile(GL_VERTEX_SHADER, Shader.GLSL_VERTEX)
        val pixel = try { compile(GL_FRAGMENT_SHADER, Shader.GLSL_HEADER + shader.glsl) } catch (e: Throwable) { glDeleteShader(vertex); throw e }
        val id = glCreateProgram()
        glAttachShader(id, vertex)
        glAttachShader(id, pixel)
        glBindAttribLocation(id, 0, "position")
        glLinkProgram(id)
        glDeleteShader(vertex)
        glDeleteShader(pixel)
        val status = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val error = glGetProgramInfoLog(id)
            glDeleteProgram(id)
            error(error)
        }
        Program(id)
    }

    private fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
        ), 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT)
        surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE)
    }

    @Synchronized
    actual fun close() {
        if (closed) return
        try {
            if (context != EGL14.EGL_NO_CONTEXT) session {
                programs.values.forEach { glDeleteProgram(it.id) }
                glDeleteTextures(textures.size, textures.map { it.id }.toIntArray(), 0)
                val fbos = textures.map { it.framebuffer }.filter { it != 0 }.toIntArray()
                glDeleteFramebuffers(fbos.size, fbos, 0)
            }
        } finally {
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            // The default display is shared with Android's UI renderer; leave its lifetime to Android.
            pictures.forEach { it?.recycle() }
            closed = true
        }
    }
}
