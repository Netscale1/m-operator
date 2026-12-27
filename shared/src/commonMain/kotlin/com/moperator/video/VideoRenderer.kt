package com.moperator.video

import com.moperator.gfx.Bitmap
import com.moperator.gfx.canvasFor
import com.moperator.gfx.createBitmap
import com.moperator.gfx.recycle
import com.moperator.gfx.Canvas
import com.moperator.gfx.Paint
import com.moperator.gfx.Rect
import com.moperator.gfx.RectF
import com.moperator.gfx.Typefaces
import com.moperator.gfx.height
import com.moperator.gfx.width
import com.moperator.audio.Engine
import com.moperator.audio.Fx
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.audio.TRACKS
import com.moperator.audio.VideoPlayback
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.platform.Lock
import com.moperator.platform.withLock
import com.moperator.ui.Pal
import kotlin.math.max
import kotlin.math.min
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

/** Decoder timing is shared by the main view and track preview. */
internal class VideoSource {
    private var clip: Clip? = null
    private var frame: VideoFrame? = null
    private var index = -1
    /** Which picture of the clip [sample] last returned. */
    val picture get() = index
    private var fresh = 0
    private var fps = 30.0
    private var ticksPerFrame = 512.0
    private var timeScale = 15360.0

    private val lock = Lock()

    internal fun copy() = lock.withLock { VideoSource().also {
        it.clip = clip; it.frame = frame; it.index = index; it.fresh = fresh
        it.fps = fps; it.ticksPerFrame = ticksPerFrame; it.timeScale = timeScale
    } }

    fun sample(current: Clip, seconds: Float, hold: Boolean, display: VideoFrame): Bitmap? = lock.withLock { sampleLocked(current, seconds, hold, display) }

    private fun sampleLocked(current: Clip, seconds: Float, hold: Boolean, display: VideoFrame): Bitmap? {
        if (clip !== current) {
            clip = current
            frame = null
            index = -1
            fresh = 3
            fps = current.fps.toDouble().takeIf { it.isFinite() && it > 0 } ?: 30.0
            val ntsc = (fps * 1001).roundToInt()
            if (ntsc > 0 && ntsc % 1000 == 0 && abs(fps * 1001 - ntsc) < .01) {
                // Preserve the 1001-tick cadence of fractional broadcast rates.
                fps = ntsc / 1001.0
                ticksPerFrame = 2002.0
                timeScale = ntsc * 2.0
            } else {
                ticksPerFrame = 1.0
                while (fps * ticksPerFrame < 10000) ticksPerFrame *= 2
                timeScale = fps * ticksPerFrame
            }
        }
        if (frame !== display) {
            frame = display
            if ((!hold || fresh > 0) && current.frames.isNotEmpty()) {
                if (index < 0 || abs(index / fps - seconds) >= .7 / max(5.0, fps)) {
                    val ticks = (seconds.toDouble() * timeScale + .3).toLong()
                    val requested = ceil(ticks.toDouble() / ticksPerFrame).toInt().coerceAtLeast(0)
                    // A failed seek at EOF preserves the last successfully decoded image.
                    if (requested in 0 until current.playableFrames) index = requested
                }
            }
            if (fresh > 0) fresh--
        }
        return current.frames.getOrNull(index)
    }
}

/** Draws what [VideoRenderer.render] returned, whose rows go from the bottom up, over [w] by [h]. */
internal fun drawPicture(c: Canvas, picture: Bitmap, w: Float, h: Float, paint: Paint) {
    c.save()
    c.translate(0f, h)
    c.scale(1f, -1f)
    c.drawBitmap(picture, null, RectF(0f, 0f, w, h), paint)
    c.restore()
}

/** Source-clock sampling and the same video filters for preview and export. */
class VideoRenderer(private val cellsAcross: Int = 720) : AutoCloseable {
    private val paint = Paint(true).apply { isFilterBitmap = true }
    private val plain = Paint()
    private val text = Paint(true).apply {
        typeface = Typefaces.SANS_SERIF_BOLD
    }
    private val src = Rect()
    private var layer: Bitmap? = null
    private var layerCanvas: Canvas? = null
    private val filters = VideoFilter()
    private val playback = arrayOfNulls<VideoPlayback>(TRACKS)
    private var holdSource = false
    private var filtered: Bitmap? = null
    private var shown: Shown? = null

    /** Everything the filtered picture is made from, with only what the active effects take from the clock. */
    private data class Shown(val clip: Clip, val picture: Int, val height: Int, val opacity: Float, val mask: Int,
        val hold: Boolean, val envelope: Float, val frame: VideoFrame?)

    fun draw(c: Canvas, w: Int, h: Int, engine: Engine, song: Song, now: Long, frame: VideoFrame, watermark: Boolean = false, previewTrack: Int? = null, effectMask: Int = engine.effectiveFxMask, effectStep: Double = engine.videoStepPosition, effectEnvelope: Float = engine.videoEnvelope, effectFrame: VideoFrame = frame) {
        if (w <= 0 || h <= 0) return
        val picture = render(w, h, engine, song, now, frame, previewTrack, effectMask, effectStep, effectEnvelope, effectFrame)
        drawPicture(c, picture, w.toFloat(), h.toFloat(), paint)
        if (watermark) {
            text.textSize = h * .022f
            text.color = Pal.CREAM
            c.drawText("M-OPERATOR", w * .05f, h * .96f, text)
        }
    }

    /** How many different pictures [render] has made. */
    var pictures = 0; private set

    /** The filtered picture for a view of [w] by [h], good for the next [PICTURES] - 1 different ones. */
    internal fun render(w: Int, h: Int, engine: Engine, song: Song, now: Long, frame: VideoFrame, previewTrack: Int? = null, effectMask: Int = engine.effectiveFxMask, effectStep: Double = engine.videoStepPosition, effectEnvelope: Float = engine.videoEnvelope, effectFrame: VideoFrame = frame): Bitmap {
        val lw = cellsAcross.coerceAtLeast(16)
        val lh = max(4, (lw * h.toFloat() / w).roundToInt())
        if (layer?.width != lw || layer?.height != lh) {
            layer?.recycle()
            layer = createBitmap(lw, lh)
            layerCanvas = canvasFor(layer!!)
        }
        // LOOP restarts the fragment every step: a longer opening lets its picture move before GATE holds it.
        val opening = if (effectMask and (1 shl Fx.LOOP) != 0) .75 else .2
        holdSource = engine.playing && effectMask and (1 shl Fx.GATE) != 0 && effectStep % 1.0 >= opening
        for (t in 0 until TRACKS) playback[t] = engine.videoPlayback.get(t)
        val selected = if (previewTrack in 0 until TRACKS) previewTrack!! else engine.videoTrackFor()
        val first = selected.takeIf { song.tracks[it].clip != null } ?: -1
        val clip = song.tracks.getOrNull(first)?.clip
        val picture = clip?.let { sample(it, first, engine.videoSources[first], frame) }
        val next = if (clip == null || picture == null) null else Shown(clip, engine.videoSources[first].picture, lh, song.videoFilter,
            effectMask, holdSource, if (effectMask and (1 shl Fx.ENVELOPE) != 0) effectEnvelope else 0f, clock(effectMask, effectFrame))
        // Filtering reads the picture back from the GPU: do it once for each picture, not for each display frame.
        if (next == null || next != shown) {
            filtered = filter(lw, lh, now, song, first, clip, picture, effectMask, effectFrame, effectEnvelope)
            shown = next
            pictures++
        }
        return filtered!!
    }

    private fun clock(mask: Int, frame: VideoFrame): VideoFrame? {
        fun on(fx: Int) = mask and (1 shl fx) != 0
        // FREEZE feeds each picture to the next one.
        if (on(Fx.FREEZE)) return frame
        return VideoFrame(
            seconds = if (on(Fx.LOFI_ANALOG)) frame.seconds else 0f,
            hue = if (on(Fx.PHASER)) frame.hue else 0f,
            chromaHue = if (on(Fx.SPECTRAL_GATE)) frame.chromaHue else 0f,
            tonalPhase = if (on(Fx.TONAL)) frame.tonalPhase else 0f,
            repeats = if (on(Fx.DELAY)) frame.repeats else 0,
        )
    }

    private fun filter(lw: Int, lh: Int, now: Long, song: Song, track: Int, clip: Clip?, picture: Bitmap?,
                       mask: Int, frame: VideoFrame, envelope: Float): Bitmap {
        if (clip != null && picture != null) {
            centerCrop(picture.width, picture.height, lw, lh)
            return filters.render(picture, mask, frame, envelope, song.videoFilter, holdSource, lw, lh,
                floatArrayOf(src.left.toFloat(), src.top.toFloat(), (src.right - src.left).toFloat(), (src.bottom - src.top).toFloat()))
        }
        val lc = layerCanvas!!
        lc.drawColor(0xFF000000.toInt())
        // The effect pipeline uses camera-texture coordinates (bottom row first).
        // Android bitmaps use top row first; convert at both display boundaries.
        lc.save()
        lc.translate(0f, lh.toFloat())
        lc.scale(1f, -1f)
        if (clip == null) idle(lc, lw, lh, now) else drawIcon(lc, lw, lh, clip, track)
        lc.restore()
        return filters.render(layer!!, mask, frame, envelope, song.videoFilter, holdSource)
    }

    override fun close() {
        filters.close()
        layer?.recycle()
        layer = null
        layerCanvas = null
        filtered = null
        shown = null
        playback.fill(null)
    }

    /** The slice [track] plays, or the clip's first one. */
    private fun slice(clip: Clip, track: Int) = playback[track]?.takeIf { it.clip === clip }?.slice ?: clip.slices.getOrNull(clip.firstSlice())

    private fun sample(clip: Clip, track: Int, source: VideoSource, frame: VideoFrame): Bitmap? {
        if (slice(clip, track) == null) return null
        // The audio cursor already includes pitch, smoothed temporal FX and loop/reverse offsets.
        val position = playback[track]?.takeIf { it.clip === clip }?.position ?: 0.0
        return source.sample(clip, (position.coerceAtLeast(0.0) / SR).toFloat(), holdSource, frame)
    }

    /** What stands for a sound without a picture. */
    private fun drawIcon(c: Canvas, w: Int, h: Int, clip: Clip, track: Int) {
        val slice = slice(clip, track) ?: return
        plain.color = 0xFFCCCCCC.toInt()
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), plain)
        Category.drawIcon(c, slice.category, w / 2f, h / 2f, min(w, h) * 0.5f, 0xFF000000.toInt())
    }

    private fun idle(c: Canvas, w: Int, h: Int, now: Long) {
        val t = now.toFloat() / SR
        c.drawColor(0xFFFFFFFF.toInt())
        plain.color = 0xFF808080.toInt()
        val bars = 12
        for (i in 0 until bars) {
            val v = 0.5f + 0.5f * sin(t * 2f + i * 0.5f)
            val bh = h * 0.05f + v * h * 0.15f
            c.drawRect(i * w / bars.toFloat() + 1, h / 2f - bh, (i + 1) * w / bars.toFloat() - 1, h / 2f + bh, plain)
        }
    }

    private fun centerCrop(bw: Int, bh: Int, w: Int, h: Int) {
        val target = w.toFloat() / h
        val ratio = bw.toFloat() / bh
        if (ratio > target) {
            val cw = (bh * target).toInt()
            src.set((bw - cw) / 2, 0, (bw + cw) / 2, bh)
        } else {
            val ch = (bw / target).toInt()
            src.set(0, (bh - ch) / 2, bw, (bh + ch) / 2)
        }
    }

}
