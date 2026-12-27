@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.moperator

import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.gfx.canvasFor
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice
import com.moperator.video.VideoClock
import com.moperator.video.VideoRenderer

/** A display faster than the video draws the same picture again: nothing may show it, whatever the effects. */
class VideoReuseTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    private val log = StringBuilder()

    override fun onStart() {
        val result = runCatching { for (mask in listOf(0) + List(16) { 1 shl it } + listOf(0x8001, 0x0510, 0xffff)) run(mask) }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }

    private fun clip(id: String, tint: Int) = Clip(id, id, FloatArray(SR * 4) { .3f * ((it / 60) % 2) }, List(120) { n ->
        Bitmap.createBitmap(96, 80, Bitmap.Config.ARGB_8888).also { b ->
            b.setPixels(IntArray(96 * 80) { i -> (0xff shl 24) or (((i % 96) * 2 + n) shl 16) or (((i / 96) * 3) shl 8) or ((tint + n * 5) and 255) }, 0, 96, 0, 0, 96, 80)
        }
    }, 30f, List(16) { Slice(it * SR / 4, (it + 1) * SR / 4, Category.TONE, Float.NaN) })

    private fun run(mask: Int) {
        val song = Song().apply {
            bpm = 120f
            tracks[0].clip = clip("a", 0)
            tracks[1].clip = clip("b", 128)
            for (s in 0 until 16 step 2) set(0, s / 8, s, s, true)
        }
        // One view is drawn once for each tick of the video, the other as by a 120 Hz display.
        val engine = Engine(song); val other = Engine(song); val clocks = List(2) { VideoClock() }
        val views = List(2) { VideoRenderer(96) }
        val bmp = Bitmap.createBitmap(96, 80, Bitmap.Config.ARGB_8888); val canvas = canvasFor(bmp)
        val sound = FloatArray(1600); var hash = 1; var first = 0L; var again = 0L
        for (f in 0 until 100) {
            if (f == 10) { engine.transport(true); other.transport(true) }
            if (f == 80) { engine.transport(false); other.transport(false) }
            if (f == 50) song.videoFilter = .8f
            for (e in listOf(engine, other)) { e.setLiveFx(if (f >= 30) mask else 0, false); e.renderOffline(sound, 800) }
            val track = if (f in 60..69) 1 else 0
            fun draw(i: Int): IntArray {
                val e = if (i == 0) engine else other
                views[i].draw(canvas, 96, 80, e, song, e.framesRendered, clocks[i].frame, previewTrack = track)
                return IntArray(96 * 80).also { bmp.getPixels(it, 0, 96, 0, 0, 96, 80) }
            }
            for (c in clocks) c.advance(1 / 60f, engine.effectiveFxMask, song.bpm, true)
            val once = draw(0)
            var t = System.nanoTime(); val a = draw(1); first += System.nanoTime() - t
            t = System.nanoTime(); val b = draw(1); again += System.nanoTime() - t
            check(once.contentEquals(a) && once.contentEquals(b)) { "effects $mask, picture $f differs" }
            hash = hash * 31 + once.contentHashCode()
        }
        views.forEach { it.close() }
        log.appendLine("effects %5d hash %08x first %d us again %d us".format(mask, hash, first / 100_000, again / 100_000))
    }
}
