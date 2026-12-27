package com.moperator.video

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.gfx.Bitmap
import com.moperator.gfx.Canvas
import com.moperator.gfx.Paint
import com.moperator.platform.Lock
import com.moperator.platform.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt

/**
 * The video on screen. Reading a picture and filtering it can take longer than a display frame, so [update] does
 * it on another thread, one picture at a time. [present] puts the last one finished on screen and [draw] shows it.
 */
class LiveVideo : AutoCloseable {
    private val renderer = VideoRenderer()
    private val lock = Lock()
    private var closed = false
    private var rendered = 0
    @Volatile private var ready: Bitmap? = null
    private var shown by mutableStateOf<Bitmap?>(null)
    private val paint = Paint(true).apply { isFilterBitmap = true }
    private var aspect = 1f

    /** Prepares the picture [track] is at. */
    suspend fun update(engine: Engine, song: Song, frame: VideoFrame, track: Int) {
        val height = (WIDTH * aspect).roundToInt()
        withContext(Dispatchers.Default) { lock.withLock { if (!closed) render(engine, song, frame, track, height) } }
    }

    private fun render(engine: Engine, song: Song, frame: VideoFrame, track: Int, height: Int) {
        val clip = song.tracks[track].clip ?: return
        val picture = try {
            renderer.render(WIDTH, height, engine, song, engine.framesRendered, frame, previewTrack = track)
        } catch (e: Exception) {
            // The pictures of a clip replaced meanwhile may already be deleted.
            if (song.tracks[track].clip !== clip) return else throw e
        }
        if (renderer.pictures == rendered) return
        rendered = renderer.pictures
        ready = picture
    }

    /** Called with each update of the cards, so that the video changes in the same display frame as they do. */
    fun present() {
        ready?.let { if (it !== shown) shown = it }
    }

    fun draw(c: Canvas, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        aspect = h.toFloat() / w
        shown?.let { drawPicture(c, it, w.toFloat(), h.toFloat(), paint) }
    }

    override fun close() = lock.withLock {
        closed = true
        ready = null
        shown = null
        renderer.close()
    }

    private companion object { const val WIDTH = 720 }
}
