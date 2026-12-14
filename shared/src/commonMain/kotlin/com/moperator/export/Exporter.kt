package com.moperator.export

import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.gfx.Bitmap
import com.moperator.gfx.canvasFor
import com.moperator.gfx.createBitmap
import com.moperator.gfx.readPixels
import com.moperator.gfx.recycle
import com.moperator.platform.File
import com.moperator.platform.currentTimeMillis
import com.moperator.platform.deleteRecursively
import com.moperator.platform.path
import com.moperator.video.VideoClock
import com.moperator.video.VideoRenderer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.random.Random

/** Video is written before audio; complete AAC packets lead it by at least 10 ms. */
internal class ExportClock {
    private var video = 0.0
    private var audio = 0.0
    private var pending = 0
    val needsAudio get() = video > audio - .01
    fun videoWritten() { video += 1.0 / 30 }
    fun audioWritten(frames: Int) {
        pending += frames
        while (pending >= 1024) { audio += 1024.0 / 48000; pending -= 1024 }
    }
}

/** Software H.264/AAC export driven by the same display clock as the live effects. */
object Exporter {
    private const val W = 720
    private const val H = 720

    fun defaultLoops(bpm: Float, patterns: Int): Int {
        require(bpm.isFinite() && bpm > 0 && patterns > 0)
        // Repeat whole chains in powers of two up to the native 29.85-second target.
        return (29.85f / (240f / bpm * patterns)).toInt().coerceAtLeast(1).takeHighestOneBit()
    }

    suspend fun export(
        song: Song, chain: IntArray, loops: Int,
        engine: Engine = Engine(song), videoClock: VideoClock = VideoClock(),
        firstTrack: Int = engine.videoTrackFor(),
        progress: (Float) -> Unit,
    ): SavedVideo {
        require(chain.isNotEmpty() && chain.all { it in song.steps.indices } && loops > 0)
        require(song.bpm.isFinite() && song.bpm > 0)
        val job = currentCoroutineContext()
        job.ensureActive()
        engine.setChain(IntArray((chain.size.toLong() * loops).also { check(it <= Int.MAX_VALUE) { "integer overflow" } }.toInt()) { chain[it % chain.size] })
        engine.transport(true)
        var dir: File
        do dir = File(Gallery.cacheDir, "export-" + Random.nextLong().toULong()) while (dir.exists())
        check(dir.mkdirs()) { "Could not create export directory" }
        var encoder: VideoEncoder? = null
        var saved: SavedVideo? = null
        var bitmap: Bitmap? = null
        val renderer = VideoRenderer()
        try {
            val file = File(dir, "video.mp4")
            val output = VideoEncoder(file.path, W, H).also { encoder = it }
            val bmp = createBitmap(W, H).also { bitmap = it }
            val canvas = canvasFor(bmp)
            val pcm = FloatArray(256)
            val clock = ExportClock()
            var previousProgress = -1f
            var previousFrame = 0L
            var previousTrack = firstTrack
            var previousFx = engine.effectiveFxMask
            var previousStep = engine.videoStepPosition
            var previousEnvelope = engine.videoEnvelope
            var previousVideo = videoClock.frame
            while (true) {
                job.ensureActive()
                var now: Long
                do { now = nextDisplayFrame() } while (now / 16_666_667L == previousFrame / 16_666_667L)
                if (previousFrame != 0L) videoClock.advance(
                    ((now - previousFrame) / 1e9).toFloat(), engine.effectiveFxMask, song.bpm,
                    song.tracks[engine.videoTrackFor()].clip?.frames?.isNotEmpty() == true,
                )
                previousFrame = now
                canvas.drawColor(0xFF000000.toInt())
                val selectedTrack = if (previousProgress < 0) firstTrack else engine.videoTrackFor()
                // Capture the previous display selection and effects with the current decoded video.
                renderer.draw(canvas, W, H, engine, song, engine.framesRendered, videoClock.frame,
                    previewTrack = previousTrack, effectMask = previousFx, effectStep = previousStep,
                    effectEnvelope = previousEnvelope, effectFrame = previousVideo, watermark = true)
                output.video(bmp.readPixels())
                previousTrack = selectedTrack
                previousFx = engine.effectiveFxMask
                previousStep = engine.videoStepPosition
                previousEnvelope = engine.videoEnvelope
                previousVideo = videoClock.frame
                clock.videoWritten()
                val position = engine.sequenceProgress
                // The final image belongs to the first display update after the chain wraps.
                if (position < previousProgress) break
                previousProgress = position
                progress(.95f * position)
                while (clock.needsAudio) {
                    job.ensureActive()
                    engine.renderOffline(pcm, 128)
                    output.audio(pcm, 128)
                    clock.audioWritten(128)
                }
            }
            encoder = null
            output.close(true)
            job.ensureActive()
            val result = Gallery.save(file, "M-Operator_${currentTimeMillis()}.mp4") { saved = it; job.ensureActive() }
            progress(1f)
            return result
        } catch (e: Throwable) {
            saved?.let { runCatching { Gallery.delete(it) } }
            throw e
        } finally {
            runCatching { encoder?.close(false) }
            runCatching { renderer.close() }
            bitmap?.recycle()
            dir.deleteRecursively()
        }
    }
}
