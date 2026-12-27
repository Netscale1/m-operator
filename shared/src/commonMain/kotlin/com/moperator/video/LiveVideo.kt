package com.moperator.video

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.gfx.Bitmap
import com.moperator.gfx.Canvas
import com.moperator.gfx.Paint
import com.moperator.gfx.RectF
import com.moperator.gfx.canvasFor
import com.moperator.gfx.createBitmap
import com.moperator.gfx.height
import com.moperator.gfx.width
import com.moperator.platform.Lock
import com.moperator.platform.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The video on screen. Reading a picture and filtering it can take longer than a display frame, so [update] does
 * it on another thread, one picture at a time, and [draw] shows the last one finished without waiting.
 */
class LiveVideo : AutoCloseable {
    private val renderer = VideoRenderer()
    private val lock = Lock()
    private var closed = false
    // The screen may still be reading the picture shown now or the one before.
    private val pages = arrayOfNulls<Bitmap>(3)
    private var page = 0
    private var rendered = 0
    private var shown by mutableStateOf<Bitmap?>(null)
    private val paint = Paint(true).apply { isFilterBitmap = true }
    private val area = RectF()
    private var aspect = 1f

    /** Prepares the picture [track] is at. Call it from the main thread; it returns there. */
    suspend fun update(engine: Engine, song: Song, frame: VideoFrame, track: Int) {
        val height = (WIDTH * aspect).roundToInt()
        withContext(Dispatchers.Default) { lock.withLock { if (closed) null else render(engine, song, frame, track, height) } }?.let { shown = it }
    }

    /** The new picture, or null when it is still the one shown. */
    private fun render(engine: Engine, song: Song, frame: VideoFrame, track: Int, height: Int): Bitmap? {
        val clip = song.tracks[track].clip ?: return null
        val picture = try {
            renderer.render(WIDTH, height, engine, song, engine.framesRendered, frame, previewTrack = track)
        } catch (e: Exception) {
            // The pictures of a clip replaced meanwhile may already be deleted.
            if (song.tracks[track].clip !== clip) return null else throw e
        }
        if (renderer.pictures == rendered) return null
        rendered = renderer.pictures
        page = (page + 1) % pages.size
        val target = pages[page]?.takeIf { it.width == picture.width && it.height == picture.height }
            ?: createBitmap(picture.width, picture.height).also { pages[page] = it }
        area.set(0f, 0f, target.width.toFloat(), target.height.toFloat())
        renderer.show(canvasFor(target), picture, area)
        return target
    }

    fun draw(c: Canvas, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        aspect = h.toFloat() / w
        shown?.let { c.drawBitmap(it, null, RectF().apply { set(0f, 0f, w.toFloat(), h.toFloat()) }, paint) }
    }

    override fun close() = lock.withLock {
        closed = true
        renderer.close()
    }

    private companion object { const val WIDTH = 720 }
}
