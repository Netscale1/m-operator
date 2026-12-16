package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.gfx.Canvas
import com.moperator.gfx.Paint
import com.moperator.gfx.PaintCap
import com.moperator.gfx.PaintJoin
import com.moperator.gfx.PaintStyle
import com.moperator.gfx.Path
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.sin

/**
 * One playable cut of a clip. [midi] is the detected pitch, or NaN when the slice is unpitched. The
 * bounds can be trimmed in the slice editor; [seed] keeps the pictogram stable while that happens.
 */
class Slice(
    start: Int, end: Int, category: Int, midi: Float, val seed: Int = start,
    internal val sourceBounds: SourceBounds? = null,
) {
    /** Original half-open stereo interval. Editor positions remain on the 48 kHz timeline. */
    class SourceBounds(val start: Int, val end: Int, val rate: Int, val frames: Int)

    @Volatile var start = start
    @Volatile var end = end
    @Volatile var category = category
    @Volatile var midi = midi

    @Volatile var sound: SoundKind? = null
    val resolvedSound get() = if (sound == SoundKind.UNKNOWN && pitched) SoundKind.INSTRUMENT else sound

    @Volatile var pitched = !midi.isNaN()
    val length get() = end - start
}

const val PADS = 16

/** Frames kept outside memory; only the first [playableFrames] belong to the clip's playback. */
interface FrameStore {
    val playableFrames: Int
    val fps: Float
}

/** Up to two native-rate channels for the video meter and confirmed stereo playback.
 * Older files do not record whether this pair was truncated from a surround source. */
class VideoAudio(val rate: Int, val channels: Array<FloatArray>, val sourceChannels: Int)

/**
 * A captured video: mono 48 kHz audio, video frames and up to 16 slices, one per pad. Pads without
 * a slice are null. Original channels are retained separately for the video envelope.
 */
class Clip(
    val id: String,
    val name: String,
    val pcm: FloatArray,
    val frames: List<Bitmap>,
    val fps: Float,
    initial: List<Slice?>,
    val analysis: AudioFeatures? = null,
    val waveform: Waveform = Waveform.fromPcm(pcm),
    val playableFrames: Int = (frames as? FrameStore)?.playableFrames ?: frames.size,
    val videoAudio: VideoAudio? = null,
) {
    val slices: Array<Slice?> = Array(PADS) { initial.getOrNull(it) }

    init { analysis?.updatePitch(slices) }

    val pitchCenter: Float get() {
        analysis?.pitchCenter?.takeIf { it.isFinite() }?.let { return it }
        var sum = 0f
        var count = 0
        for (slice in slices) if (slice != null && slice.length > 0 && slice.pitched && slice.midi.isFinite()) {
            sum += slice.midi
            count++
        }
        return if (count > 0) sum / count else Float.NaN
    }

    val mostlyMelodic get() = slices.count { slice ->
        slice != null && slice.length > 0 && (slice.resolvedSound?.melodic
            ?: (slice.category == Category.TONE || slice.category == Category.VOICE))
    } * 2 > slices.count { it != null && it.length > 0 }

    val sliceCount get() = slices.count { it != null }

    // Keep a collapsed cut in its slot so the editor can reopen it at the same sample.
    fun playableSlice(pad: Int) = slices.getOrNull(pad)?.takeIf { it.length > 0 }

    fun firstSlice() = slices.indexOfFirst { it != null && it.length > 0 }.coerceAtLeast(0)
}

object Category {
    const val LOW = 0
    const val HIT = 1
    const val HIGH = 2
    const val TONE = 3
    const val NOISE = 4
    const val VOICE = 5
    val names = listOf("LOW", "HIT", "HIGH", "TONE", "NOISE", "VOICE")

    private val fill = Paint(true)
    private val stroke = Paint(true).apply {
        style = PaintStyle.STROKE
        strokeCap = PaintCap.ROUND
        strokeJoin = PaintJoin.ROUND
    }
    private val path = Path()

    /** Small pictogram for a slice category, centred on (cx, cy) within a box of [size]. */
    fun drawIcon(c: Canvas, cat: Int, cx: Float, cy: Float, size: Float, color: Int) {
        fill.color = color
        stroke.color = color
        stroke.strokeWidth = size * 0.1f
        val r = size / 2
        when (cat) {
            LOW -> c.drawCircle(cx, cy, r * 0.75f, fill)
            HIT -> for (i in 0 until 8) {
                val a = i * PI / 4
                val ca = kotlin.math.cos(a).toFloat()
                val sa = sin(a).toFloat()
                c.drawLine(cx + ca * r * 0.25f, cy + sa * r * 0.25f, cx + ca * r * 0.9f, cy + sa * r * 0.9f, stroke)
            }
            HIGH -> for (i in -1..1) for (j in -1..1) c.drawCircle(cx + i * r * 0.6f, cy + j * r * 0.6f, r * 0.14f, fill)
            TONE -> {
                path.reset()
                for (i in 0..24) {
                    val x = cx - r * 0.9f + i * (r * 1.8f / 24)
                    val y = cy - sin(i / 24.0 * 2 * PI).toFloat() * r * 0.55f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                c.drawPath(path, stroke)
            }
            else -> {
                path.reset()
                val ys = floatArrayOf(0f, -0.6f, 0.4f, -0.3f, 0.7f, -0.5f, 0.2f, 0f)
                ys.forEachIndexed { i, y ->
                    val x = cx - r * 0.9f + i * (r * 1.8f / (ys.size - 1))
                    if (i == 0) path.moveTo(x, cy + y * r) else path.lineTo(x, cy + y * r)
                }
                c.drawPath(path, stroke)
            }
        }
    }
}

/** Growable float buffer used while decoding. */
class FloatBuf(cap: Int = 1 shl 16) {
    var data = FloatArray(cap); private set
    var size = 0; private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun add(values: FloatArray, from: Int) {
        require(from in 0..values.size)
        val required = (size.toLong() + (values.size - from)).also { check(it <= Int.MAX_VALUE) { "integer overflow" } }.toInt()
        if (required > data.size) data = data.copyOf(maxOf(required, data.size * 2))
        values.copyInto(data, size, from)
        size = required
    }

    fun toArray(): FloatArray = data.copyOf(size)
}
