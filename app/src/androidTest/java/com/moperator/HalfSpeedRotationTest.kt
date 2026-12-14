package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.Fx
import com.moperator.audio.MODE_KEYS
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

/** Half Speed bends the reading position. Only notes actually reached advance take selection. */
class HalfSpeedRotationTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = runCatching {
            for (block in listOf(128, 192, 512)) {
                verify(block, downMs = null, expectedHits = 6)
                verify(block, downMs = 5, expectedHits = 3)
                verify(block, downMs = 140, expectedHits = 4)
                val filters = (1 shl Fx.LOWPASS) or (1 shl Fx.ENVELOPE)
                for (lane in listOf(0, filters)) {
                    verify(block, downMs = null, expectedHits = 6, lane = lane)
                    verify(block, downMs = 5, expectedHits = 3, lane = lane)
                    verify(block, downMs = 140, expectedHits = 4, lane = lane)
                }
            }
        }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString()
                ?: "PASS Half Speed early and late release, dry and paired filters, three render sizes")
        })
    }

    private fun verify(block: Int, downMs: Int?, expectedHits: Int, lane: Int? = null) {
        val scope = MainScope()
        try {
            val song = Song().apply { bpm = 120f }
            val engine = Engine(song)
            val root = targetContext.cacheDir
            val state = AppState(engine, song, ClipStore(File(root, "fx-clips")),
                ProjectStore(File(root, "fx-projects")), scope, Prefs(targetContext))
            // Equal pitch makes each of the five takes eligible at every attack.
            val takes = List(5) { Slice(it * SR, (it + 1) * SR, Category.TONE, 60f) }
            val pcm = FloatArray(takes.size * SR) { .1f * sin((it % SR) * (.02f + .01f * (it / SR))) }
            song.tracks[0].clip = Clip("keys", "keys", pcm, emptyList(), 30f, takes)
            song.tracks[0].mode = MODE_KEYS
            // Repeat the downbeat pattern after releasing the filters.
            val pattern = if (lane == null) listOf(2, 4, 6, 7, 9, 10) else listOf(0, 2, 6, 7, 9, 10)
            for (step in pattern) song.set(0, 0, step, 4, true)
            if (lane != null) for (bar in 0..1) song.fxSteps[bar].fill(lane, 0, 8)
            val original = song.fxSteps.map { it.copyOf() }
            val next = if (lane == null) listOf(0, 2) else pattern
            for (step in next) song.set(1, 0, step, 4, true)
            engine.setChain(intArrayOf(0, 1))
            val buf = FloatArray(block * 2)
            val hits = mutableListOf<Long>()
            fun renderUntil(ms: Int): Boolean {
                var audible = false
                val end = ms * SR / 1000
                while (engine.framesRendered < end) {
                    val frames = minOf(block, end - engine.framesRendered.toInt())
                    engine.renderOffline(buf, frames)
                    val hit = engine.videoPlayback.get(0)?.hitFrame
                    if (hit != null && hit != hits.lastOrNull()) hits += hit
                    // Check only newly rendered frames near the end of the observation window.
                    if (engine.framesRendered > end - SR / 100) {
                        for (i in 0 until 2 * frames) {
                            if (abs(buf[i]) > .0001f) audible = true
                        }
                    }
                }
                return audible
            }
            val context = "block=$block down=$downMs lane=$lane"
            state.toggleFxPanel()
            state.transport(true)
            val half = 1 shl Fx.HALF_SPEED
            if (downMs != null) {
                renderUntil(downMs)
                state.padDown(Fx.HALF_SPEED)
            }
            if (lane != null) {
                val live = if (downMs == null) 0 else half
                renderUntil(960)
                check(engine.effectiveFxMask == (lane or live)) { "$context overlap" }
                renderUntil(1040)
                check(engine.effectiveFxMask == live) { "$context end of filters" }
            }
            if (downMs != null) {
                renderUntil(downMs + 1620)
                check(engine.fxHeldMask == half)
                check(hits.size == expectedHits) { "$context at release hits=$hits" }
                // The seventh step starts near 1.43 s or 1.29 s. Only the later
                // press also reaches the eighth step, a half-speed sixteenth later.
                val thirdMs = hits[2] * 1000.0 / SR
                check(abs(thirdMs - (1434 - downMs)) < 8) { "$context third=$thirdMs" }
                if (expectedHits == 4) {
                    check(abs(hits[3] - hits[2] - SR / 4) <= 32) { "$context spacing=$hits" }
                }
                state.padUp(Fx.HALF_SPEED)
                check(engine.fxHeldMask == 0)
                engine.renderOffline(buf, 32)
                check(engine.effectiveFxMask == 0) { "$context FX still active after UP" }
            }
            for ((i, step) in next.withIndex()) {
                val attackMs = 2000 + step * 125
                val audible = renderUntil(attackMs + 40)
                val event = checkNotNull(engine.videoPlayback.get(0))
                val index = takes.indexOfFirst { it === event.slice }
                val expectedMask = if (step < 8) lane ?: 0 else 0
                check(engine.effectiveFxMask == expectedMask) { "$context step=$step" }
                check(abs(event.hitFrame - attackMs * SR / 1000L) <= 32) { "$context at frame ${event.hitFrame}" }
                check(index == (expectedHits + i) % takes.size) { "$context selected take $index" }
                check(hits.size == expectedHits + i + 1) { "$context hits=$hits" }
                check(engine.playing && audible) { "$context no playback" }
            }
            state.transport(false)
            check(original.indices.all { song.fxSteps[it].contentEquals(original[it]) }) {
                "$context changed grid with REC off"
            }
        } finally {
            scope.cancel()
        }
    }
}
