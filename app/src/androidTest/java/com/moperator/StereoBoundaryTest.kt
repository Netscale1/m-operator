package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.MODE_SLICE
import com.moperator.audio.MODE_KEYS
import com.moperator.audio.Song
import com.moperator.media.Analyzer
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice
import kotlin.math.abs
import kotlin.math.sin

class StereoBoundaryTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    private fun peak(rate: Int, high: Boolean): Float {
        val n = if (high) 512 else 4800
        val frames = n * rate / 48000
        val input = FloatArray((frames + 32) * 2) { i ->
            val t = i / 2
            if (high) .35f * sin(t * .06f) else if (t < frames) 0f else .7f
        }
        val mono = FloatArray(n) // The probe must be audible only via the stereo path.
        val decoded = Analyzer.DecodedAudio(input, rate, channels = 2)
        val song = Song()
        song.tracks[0].apply {
            mode = MODE_SLICE
            tune = if (high) 1f else .5f
            clip = Clip("edge", "edge", mono, emptyList(), 30f,
                listOf(Slice(0, n, Category.NOISE, Float.NaN)), videoAudio = decoded.videoAudio())
        }
        val engine = Engine(song)
        val block = FloatArray(384)
        repeat(24) { engine.renderOffline(block, 192) }
        engine.trigger(0, 0)
        var peak = 0f
        repeat(30) {
            engine.renderOffline(block, 192)
            peak = maxOf(peak, block.maxOf { abs(it) })
        }
        return peak
    }

    private fun retrigger(): Pair<Double, Float> {
        // MIDI 59 to 71 and +12 semitones of tuning give a 4x playback rate.
        // The second hit is silent for its first 80 output frames. During that
        // interval only the releasing first voice can contribute to the signal.
        val n = 1148
        val samples = FloatArray(n * 2) { i -> if (i / 2 < 340) 0f else .3f }
        val song = Song()
        song.tracks[0].apply {
            mode = MODE_KEYS
            tune = 1f
            clip = Clip("keys", "keys", FloatArray(n), emptyList(), 30f,
                listOf(Slice(0, n, Category.TONE, 59f)),
                videoAudio = Analyzer.DecodedAudio(samples, 48000, channels = 2).videoAudio())
        }
        val engine = Engine(song)
        val block = FloatArray(384)
        repeat(24) { engine.renderOffline(block, 192) }
        engine.trigger(0, 3)
        engine.renderOffline(block, 192)
        val cursor = checkNotNull(engine.videoPlayback.get(0)).position
        engine.trigger(0, 3)
        engine.renderOffline(block, 192)
        return cursor to (32 until 64).maxOf { abs(block[2 * it]) }
    }

    override fun onStart() {
        val out = StringBuilder()
        val result = runCatching {
            val short = peak(96000, true)
            val bleed = peak(8000, false)
            out.appendLine("Short transposed stereo peak=$short, next-slice bleed=$bleed")
            check(short > .02f && bleed < .0001f)
            val (cursor, tail) = retrigger()
            out.appendLine("Cursor before retrigger=$cursor, first voice tail=$tail")
            check(cursor in 765.0..771.0 && tail > .01f)
        }
        result.exceptionOrNull()?.let { out.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", out.toString()) })
    }
}
