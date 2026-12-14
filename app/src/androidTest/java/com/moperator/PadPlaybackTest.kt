package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.MODE_KEYS
import com.moperator.audio.MODE_SLICE
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.media.Slice
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** Manual touches drive the same offline mixer used for sequencing. */
class PadPlaybackTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val scope = MainScope()
        val log = StringBuilder()
        val result = runCatching {
            for (mode in listOf(MODE_SLICE, MODE_KEYS)) {
                val root = targetContext.cacheDir
                val song = Song()
                val engine = Engine(song)
                val state = AppState(engine, song, ClipStore(File(root, "pad-clips")),
                    ProjectStore(File(root, "pad-projects")), scope, Prefs(targetContext))
                val pcm = FloatArray(SR) { .3f * sin(it * .05f) }
                song.tracks[0].apply {
                    this.mode = mode
                    clip = Clip("tone", "tone", pcm, emptyList(), 30f,
                        List(2) { Slice(0, pcm.size, Category.TONE, 60f) })
                }
                val buf = FloatArray(384)
                fun render(blocks: Int): Boolean {
                    repeat(blocks) { engine.renderOffline(buf, 192) }
                    return buf.any { abs(it) > .01f }
                }
                fun expectSilence() {
                    repeat(25) { check(!render(1)) { "Unexpected audio after STOP in mode $mode" } }
                }
                val first = if (mode == MODE_KEYS) 12 else 0
                render(24)
                state.padDown(first)
                check(render(25))
                state.padUp(first)
                check(!render(25)) { "Initial voice did not release in mode $mode" }
                state.padDown(first)
                check(render(25))
                state.padUp(first)
                check(render(25)) { "Reused voice was cut in mode $mode" }
                if (mode == MODE_SLICE) {
                    // The newly allocated second voice has its own initial release.
                    state.padDown(first)
                    check(render(25))
                    state.padUp(first)
                    check(!render(25)) { "Overlapping attack did not release" }
                }
                render(600)
                state.padDown(0)
                check(render(25))
                state.padUp(0)
                check(state.heldPads.isEmpty())
                check(render(25)) { "Finger up cut the sample in mode $mode" }
                check(!render(600)) { "Sample outlived its end in mode $mode" }
                state.padDown(0)
                state.padUp(0)
                check(render(25)) { "A tap between audio blocks was lost in mode $mode" }
                state.transport(false)
                check(!render(25)) { "Stop did not silence the track in mode $mode" }
                for (record in listOf(false, true)) {
                    state.transport(true)
                    render(10)
                    if (record) state.recButton()
                    val prior = engine.padHitFrame[0][0]
                    state.padDown(0)
                    state.padUp(0)
                    state.transport(false)
                    if (record) state.transport(true)
                    expectSilence()
                    check(engine.padHitFrame[0][0] == prior) { "Queued attack escaped STOP, mode $mode, REC $record" }
                    check(song.steps[0][0].all { it == 0 })
                }
                state.transport(false)
                state.padDown(0)
                state.padUp(0)
                check(render(25)) { "STOP swallowed a later manual tap in mode $mode" }
                state.transport(false)
                check(!render(25))
                state.transport(true)
                if (!state.liveRec) state.recButton()
                state.padDown(0)
                check(render(10))
                state.padUp(0)
                state.transport(false)
                render(25)
                check(song.steps[0][0].any { it != 0 }) { "STOP erased a rendered hit" }
                log.appendLine("PASS mode $mode")
            }
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
