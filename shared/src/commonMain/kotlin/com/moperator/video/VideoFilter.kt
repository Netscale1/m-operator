package com.moperator.video

import com.moperator.audio.Fx
import com.moperator.gfx.Bitmap
import com.moperator.gfx.height
import com.moperator.gfx.width
import kotlin.math.PI
import kotlin.math.floor

/**
 * An 8-bit RGBA texture on the platform GPU. GL keeps filtering and wrapping per texture object, and some
 * passes change them for later frames, so every backend samples a texture with the state it carries here.
 */
internal abstract class GpuTexture {
    abstract val width: Int
    abstract val height: Int
    var linear = true
    var repeat = false
}

/** The GPU operations the effect passes need: OpenGL ES on Android, Metal on iOS. */
internal expect class Gpu() {
    /** Runs [block] with the GPU ready to draw on this thread; calls are serialized. */
    fun <T> session(block: () -> T): T
    /** [source] uploaded to the texture every call reuses. */
    fun input(source: Bitmap): GpuTexture
    fun constant(pixels: Pixels): GpuTexture
    fun target(width: Int, height: Int): GpuTexture
    fun release(texture: GpuTexture)
    /**
     * Draws [shader] over all of [target], sampling [image] as `image` (with `texel` its reciprocal size),
     * [extra] as the shader's other samplers, and [uniforms] as its uniforms in declaration order.
     */
    fun draw(shader: Shader, target: GpuTexture, image: GpuTexture, extra: List<GpuTexture>, uniforms: FloatArray)
    /** The pixels of [image] after every draw so far, in a bitmap reused across calls. */
    fun read(image: GpuTexture): Bitmap
    fun close()
}

/** The video effects (colour cube, dithers, glitches) applied to each rendered layer, shared by the live canvas and MP4 export. */
internal class VideoFilter : AutoCloseable {
    private val gpu = Gpu()
    private val targets = mutableMapOf<String, GpuTexture>()
    private var lut: GpuTexture? = null
    private var dither: GpuTexture? = null
    private var binaryDither: GpuTexture? = null
    private var output: Bitmap? = null
    private var renderedFrame: VideoFrame? = null
    private var renderedMask = 0
    private var renderedOpacity = 0f
    private var closed = false

    fun render(source: Bitmap, mask: Int, frame: VideoFrame, envelope: Float, opacity: Float): Bitmap = gpu.session {
        check(!closed)
        val w = source.width
        val h = source.height
        // The panel and fullscreen preview may both paint the same display frame.
        if (mask and (1 shl Fx.FREEZE) != 0 && renderedFrame === frame && renderedMask == mask &&
            renderedOpacity == opacity && output?.width == w && output?.height == h
        ) return@session output!!
        if (lut == null) {
            lut = gpu.constant(VideoColors.lookup()).apply { linear = false }
            dither = gpu.constant(VideoColors.dither()).apply { linear = false; repeat = true }
            binaryDither = gpu.constant(VideoColors.binaryDither()).apply { linear = false; repeat = true }
        }
        fun on(fx: Int) = mask and (1 shl fx) != 0
        val seconds = frame.seconds
        var image = gpu.input(source).apply { linear = true }
        var next = 0
        fun pass(shader: Shader, uniforms: FloatArray = FloatArray(0), tw: Int = w, th: Int = h,
                 name: String = "full${next++ % 2}", extra: List<GpuTexture> = emptyList()) {
            val target = target(name, tw, th)
            gpu.draw(shader, target, image, extra, uniforms)
            image = target
        }
        // Freeze hides the incoming clip. The camera still draws the transformed
        // feedback from the previous frame, then runs the image effects again.
        val history = targets["history"]
        if (on(Fx.FREEZE) && history?.width == w && history.height == h) {
            image = history
            pass(Shader.FEEDBACK, name = "freezeSource")
            image.linear = true
        }
        val cameraInput = image
        val turn = if (on(Fx.PHASER)) frame.hue - .5f else 0f
        pass(Shader.PHOTO, floatArrayOf(turn - floor(turn), if (on(Fx.PHASER)) 1.5f else 1f, if (on(Fx.RISE)) 1f else 0f,
            if (on(Fx.ENVELOPE)) 1f + (1f - (envelope * 2).coerceIn(0f, 1f)) else 1f, 1f, 0f))
        if (on(Fx.LOWPASS)) {
            val bw = (w / 4).coerceAtLeast(1)
            val bh = (h / 4).coerceAtLeast(1)
            pass(Shader.DOWNSAMPLE, tw = bw, th = bh, name = "blur0")
            repeat(4) {
                pass(Shader.BLUR, floatArrayOf(1f, 0f), bw, bh, "blur1")
                pass(Shader.BLUR, floatArrayOf(0f, 1f), bw, bh, "blur0")
            }
            pass(Shader.COPY)
        }
        if (on(Fx.CRUSH)) {
            pass(Shader.QUANTIZE, tw = (w / 16).coerceAtLeast(1), th = (h / 16).coerceAtLeast(1), name = "crush")
            image.linear = false
            pass(Shader.COPY)
        }
        if (on(Fx.TONAL)) {
            val color = VideoColors.cycle[(frame.tonalPhase * 12).toInt().mod(12)]
            pass(Shader.BINARY, floatArrayOf(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f),
                extra = listOf(binaryDither!!))
        }
        if (on(Fx.DELAY) && frame.repeats > 0) pass(Shader.MIRROR, floatArrayOf((2 * PI / frame.repeats).toFloat()))
        // The feedback buffer is captured before analog, chroma and palette.
        // Keep its copy separate from the destination copy of the same source.
        val feedbackInput = image
        pass(Shader.COPY, name = "history")
        image = feedbackInput
        pass(Shader.COPY)
        // The noise hash amplifies even one bit of clock rounding; preserve this multiplication.
        if (on(Fx.LOFI_ANALOG)) pass(Shader.ANALOG, floatArrayOf(seconds * .05f, seconds * 606.11f, .002f + .05f * .125f, 1f - .5f * 1.2f, .5f * .04f))
        if (!on(Fx.TONAL)) pass(Shader.PALETTE, floatArrayOf(if (on(Fx.HIGHPASS)) .05f else .3f, opacity.coerceIn(0f, 1f)),
            extra = listOf(dither!!, lut!!))
        if (on(Fx.SPECTRAL_GATE)) {
            // The camera destination still contains the unprocessed image where chroma discards. GL sets
            // the filter on the texture object, so the camera input stays nearest-filtered afterwards.
            cameraInput.linear = false
            val h6 = frame.chromaHue * 6f
            val sector = h6.toInt()
            val f = h6 - sector
            val rising = 1f - (1f - f)
            val key = when (sector) {
                0 -> floatArrayOf(1f, rising, 0f)
                1 -> floatArrayOf(1f - f, 1f, 0f)
                2 -> floatArrayOf(0f, 1f, rising)
                3 -> floatArrayOf(0f, 1f - f, 1f)
                4 -> floatArrayOf(rising, 0f, 1f)
                else -> floatArrayOf(1f, 0f, 1f - f)
            }
            pass(Shader.CHROMA, key, extra = listOf(cameraInput))
        }
        renderedFrame = frame
        renderedMask = mask
        renderedOpacity = opacity
        gpu.read(image).also { output = it }
    }

    private fun target(name: String, w: Int, h: Int): GpuTexture {
        val old = targets[name]
        if (old?.width == w && old.height == h) return old
        if (old != null) gpu.release(old)
        return gpu.target(w, h).also { targets[name] = it }
    }

    override fun close() {
        if (closed) return
        closed = true
        targets.clear()
        gpu.close()
    }
}
