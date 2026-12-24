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

/** Source-clock sampling and the same video filters for preview and export. */
class VideoRenderer(private val cellsAcross: Int = 720) : AutoCloseable {
    private val paint = Paint(true).apply { isFilterBitmap = true }
    private val plain = Paint()
    private val text = Paint(true).apply {
        typeface = Typefaces.SANS_SERIF_BOLD
    }
    private val src = Rect()
    private val dst = RectF()
    private val full = RectF()
    private var layer: Bitmap? = null
    private var layerCanvas: Canvas? = null
    private val filters = VideoFilter()
    private val playback = arrayOfNulls<VideoPlayback>(TRACKS)
    private var holdSource = false

    fun draw(c: Canvas, w: Int, h: Int, engine: Engine, song: Song, now: Long, frame: VideoFrame, watermark: Boolean = false, previewTrack: Int? = null, effectMask: Int = engine.effectiveFxMask, effectStep: Double = engine.videoStepPosition, effectEnvelope: Float = engine.videoEnvelope, effectFrame: VideoFrame = frame) {
        if (w <= 0 || h <= 0) return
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
        val lc = layerCanvas!!
        lc.drawColor(0xFF000000.toInt())
        // The effect pipeline uses camera-texture coordinates (bottom row first).
        // Android bitmaps use top row first; convert at both display boundaries.
        lc.save()
        lc.translate(0f, lh.toFloat())
        lc.scale(1f, -1f)
        if (first < 0) idle(lc, lw, lh, now) else drawTrack(lc, lw, lh, song, first, engine.videoSources[first], frame)
        lc.restore()
        val filtered = filters.render(layer!!, effectMask, effectFrame, effectEnvelope, song.videoFilter, holdSource)
        full.set(0f, 0f, w.toFloat(), h.toFloat())
        c.save()
        c.translate(0f, h.toFloat())
        c.scale(1f, -1f)
        c.drawBitmap(filtered, null, full, paint)
        c.restore()
        if (watermark) {
            text.textSize = h * .022f
            text.color = Pal.CREAM
            c.drawText("M-OPERATOR", w * .05f, h * .96f, text)
        }
    }

    override fun close() {
        filters.close()
        layer?.recycle()
        layer = null
        layerCanvas = null
        playback.fill(null)
    }

    private fun drawTrack(c: Canvas, w: Int, h: Int, song: Song, t: Int, source: VideoSource, frame: VideoFrame) {
        val currentClip = song.tracks[t].clip ?: return
        val state = playback[t]?.takeIf { it.clip === currentClip }
        val clip = state?.clip ?: currentClip
        val slice = state?.slice ?: clip.slices.getOrNull(clip.firstSlice()) ?: return
        // The audio cursor already includes pitch, smoothed temporal FX and loop/reverse offsets.
        val position = state?.position ?: 0.0
        val srcSec = (position.coerceAtLeast(0.0) / SR).toFloat()

        val bmp = source.sample(clip, srcSec, holdSource, frame)
        if (bmp != null) {
            centerCrop(bmp.width, bmp.height, w, h)
            dst.set(0f, 0f, w.toFloat(), h.toFloat())
            c.drawBitmap(bmp, src, dst, paint)
        } else {
            plain.color = 0xFFCCCCCC.toInt()
            plain.alpha = paint.alpha
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), plain)
            Category.drawIcon(c, slice.category, w / 2f, h / 2f, min(w, h) * 0.5f, 0xFF000000.toInt())
        }
        paint.alpha = 255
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
