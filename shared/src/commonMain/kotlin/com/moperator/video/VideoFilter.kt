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
    /** The pixels of [image] after every draw so far, in the oldest of [PICTURES] bitmaps: the screen may still show the others. */
    fun read(image: GpuTexture): Bitmap
    fun close()
}

/** How many pictures [Gpu.read] keeps. */
internal const val PICTURES = 4

/** Effects that change the picture itself, before SPECTRAL_GATE uncovers it. */
private const val LAYERED = (1 shl Fx.LOWPASS) or (1 shl Fx.ENVELOPE) or (1 shl Fx.HIGHPASS) or (1 shl Fx.LOFI_ANALOG) or
    (1 shl Fx.CRUSH) or (1 shl Fx.TONAL) or (1 shl Fx.DELAY) or (1 shl Fx.RISE) or (1 shl Fx.PHASER)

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
    private var uploaded: Bitmap? = null
    private var uploadedArea = FloatArray(0)

    /**
     * Filters the [area] (left, top, width and height, in pixels) of a clip's picture, scaled to [w] by [h]. Such a
     * picture never changes, so it goes to the GPU once. Without an area, [source] is the whole layer, bottom row first.
     * [hold] keeps a frozen picture where it is, the way GATE holds the clip. */
    fun render(source: Bitmap, mask: Int, frame: VideoFrame, envelope: Float, opacity: Float, hold: Boolean = false,
               w: Int = source.width, h: Int = source.height, area: FloatArray? = null): Bitmap = gpu.session {
        check(!closed)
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
        var image: GpuTexture
        if (area == null) {
            image = gpu.input(source)
            uploaded = null
        } else {
            val known = targets["layer"]
            image = target("layer", w, h)
            if (uploaded !== source || known !== image || !uploadedArea.contentEquals(area)) {
                val sw = source.width.toFloat()
                val sh = source.height.toFloat()
                gpu.draw(Shader.CROP, image, gpu.input(source).apply { linear = true }, emptyList(),
                    floatArrayOf(area[0] / sw, area[1] / sh, area[2] / sw, area[3] / sh, w.toFloat(), h.toFloat()))
                uploaded = source
                uploadedArea = area
            }
        }
        image.linear = true
        var next = 0
        fun pass(shader: Shader, uniforms: FloatArray = FloatArray(0), tw: Int = w, th: Int = h,
                 name: String? = null, extra: List<GpuTexture> = emptyList()) {
            val target = target(name ?: "full${next++ % 2}", tw, th)
            gpu.draw(shader, target, image, extra, uniforms)
            image = target
        }
        // Freeze hides the incoming clip. The camera still draws the transformed
        // feedback from the previous frame, then runs the image effects again.
        val history = targets["history"]
        if (on(Fx.FREEZE) && history?.width == w && history.height == h) {
            image = history
            pass(if (hold) Shader.COPY else Shader.FEEDBACK, name = "freezeSource")
            image.linear = true
        }
        val cameraInput = image
        // These leave less detail, or a smaller part of the picture, at each pass. FREEZE must not feed on their
        // output, or it would soon settle on a still: keep the image from before the effects, applied once per frame.
        val reducing = on(Fx.LOWPASS) || on(Fx.ENVELOPE) || on(Fx.CRUSH) || on(Fx.TONAL)
        if (reducing) {
            pass(Shader.COPY, name = "history")
            image = cameraInput
        }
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
        fun mirror(name: String? = null) {
            if (on(Fx.DELAY) && frame.repeats > 0) pass(Shader.MIRROR, floatArrayOf((2 * PI / frame.repeats).toFloat()), name = name)
        }
        // The noise hash amplifies even one bit of clock rounding; preserve this multiplication.
        fun analog(name: String? = null) {
            if (on(Fx.LOFI_ANALOG)) pass(Shader.ANALOG, floatArrayOf(seconds * .05f, seconds * 606.11f, .002f + .05f * .125f, 1f - .5f * 1.2f, .5f * .04f), name = name)
        }
        fun palette(amount: Float, name: String? = null) = pass(Shader.PALETTE,
            floatArrayOf(if (on(Fx.HIGHPASS)) .05f else .3f, amount), extra = listOf(dither!!, lut!!), name = name)
        val key = on(Fx.SPECTRAL_GATE)
        // SPECTRAL_GATE uncovers the picture below the colour stage. Alone that is the camera itself; with other
        // effects it is what they made of it, otherwise the uncovered areas would hide them.
        var underlay = cameraInput
        val layered = key && mask and LAYERED != 0
        if (layered && on(Fx.TONAL)) {
            val input = image
            pass(Shader.COPY, name = "underlay0")
            image.linear = true
            mirror("underlay1")
            analog("underlay2")
            underlay = image
            image = input
        }
        if (on(Fx.TONAL)) {
            // TONAL replaces the colour stage, the only one that HIGHPASS acts on.
            if (on(Fx.HIGHPASS)) palette(opacity.coerceIn(0f, 1f))
            val color = VideoColors.cycle[(frame.tonalPhase * 12).toInt().mod(12)]
            pass(Shader.BINARY, floatArrayOf(((color shr 16) and 255) / 255f, ((color shr 8) and 255) / 255f, (color and 255) / 255f),
                extra = listOf(binaryDither!!))
        }
        mirror()
        if (!reducing) {
            // The feedback buffer is captured before analog, chroma and palette, which only read this image:
            // keep the image itself and let the old buffer take its place.
            val name = targets.entries.first { it.value === image }.key
            val old = targets.put("history", image)
            if (old == null) targets.remove(name) else targets[name] = old
        }
        analog()
        if (layered && !on(Fx.TONAL)) {
            val input = image
            // HIGHPASS only acts on the colour stage, so let part of it through.
            if (on(Fx.HIGHPASS)) palette(opacity.coerceIn(0f, 1f) * .5f, "underlay0") else pass(Shader.COPY, name = "underlay0")
            underlay = image
            image = input
        }
        if (!on(Fx.TONAL)) palette(opacity.coerceIn(0f, 1f))
        if (key) {
            // GL sets the filter on the texture object, so the camera input stays nearest-filtered afterwards.
            underlay.linear = false
            val h6 = frame.chromaHue * 6f
            val sector = h6.toInt()
            val f = h6 - sector
            val rising = 1f - (1f - f)
            val keyColor = when (sector) {
                0 -> floatArrayOf(1f, rising, 0f)
                1 -> floatArrayOf(1f - f, 1f, 0f)
                2 -> floatArrayOf(0f, 1f, rising)
                3 -> floatArrayOf(0f, 1f - f, 1f)
                4 -> floatArrayOf(rising, 0f, 1f)
                else -> floatArrayOf(1f, 0f, 1f - f)
            }
            pass(Shader.CHROMA, keyColor, extra = listOf(underlay))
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
        uploaded = null
        gpu.close()
    }
}
