package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.*
import com.moperator.media.*
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** Check voice duration after short taps and sustained presses. */
class PadTailTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val scope = MainScope()
        val log = StringBuilder()
        val result = runCatching {
            for (rate in listOf(48000, 44100)) {
                val root = targetContext.cacheDir
                val song = Song()
                val engine = Engine(song)
                val state = AppState(engine, song, ClipStore(File(root, "pads")),
                    ProjectStore(File(root, "songs")), scope, Prefs(targetContext))
                val decoded = Analyzer.DecodedAudio(FloatArray(4 * rate) { i ->
                    if (i % 2 == 0) .35f * sin(i * .05f) else .18f * sin(i * .12f)
                }, rate, channels = 2)
                song.tracks[0].apply {
                    mode = MODE_SLICE
                    clip = Clip("stereo", "stereo", FloatArray(2 * SR), emptyList(), 30f,
                        List(16) { Slice(0, 2 * SR, Category.NOISE, Float.NaN) }, videoAudio = decoded.videoAudio())
                }
                val samples = FloatArray(384)
                fun render(n: Int): Float {
                    repeat(n) { engine.renderOffline(samples, 192) }
                    return minOf((0 until 192).maxOf { abs(samples[it * 2]) },
                        (0 until 192).maxOf { abs(samples[it * 2 + 1]) })
                }
                fun expectSilent() {
                    render(8) // allow the explicit fade to complete
                    repeat(25) {
                        engine.renderOffline(samples, 192)
                        check(samples.all { abs(it) < .001f }) { "Residual audio at $rate Hz" }
                    }
                }
                render(24)
                state.padDown(15)
                check(render(25) > .01f)
                state.padUp(15)
                check(render(275) > .01f) { "Stereo tail cut after tap at $rate Hz" }
                check(engine.videoPlayback.get(0)!!.position > SR)
                render(235)
                expectSilent()
                state.padDown(0)
                check(render(25) > .01f)
                state.padUp(0)
                check(render(90) > .01f) { "Reused voice was gated by first pad" }
                engine.release(0, 0)
                expectSilent()
                state.padDown(13)
                state.padUp(13)
                check(render(90) > .01f)
                state.transport(false)
                expectSilent()
                log.appendLine("PASS stereo tails and explicit stop at $rate Hz")
            }
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
