package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.MODE_KEYS
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice
import kotlin.math.sin

/** A note may alternate takes during playback. After STOP it starts from take one. */
class AutoRestartTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching {
            for (size in listOf(128, 192, 512)) {
                for (takes in 2..3) {
                    verify(size, takes, true)
                    verify(size, takes, false)
                    verifyManual(size, takes)
                }
            }
        }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString()
                ?: "PASS alternate takes, pattern and immediate pad after STOP")
        })
    }

    private fun verify(size: Int, takes: Int, restart: Boolean) {
        val song = Song().apply { bpm = 120f }
        val slices = List(takes) { i -> Slice(i * SR, (i + 1) * SR, Category.TONE, 60f) }
        val pcm = FloatArray(takes * SR) { i -> .15f * sin((i % SR) * (.02f + .01f * (i / SR))) }
        val clip = Clip("test", "test", pcm, emptyList(), 30f, slices)
        for (t in listOf(0, 2)) {
            song.tracks[t].clip = clip
            song.tracks[t].mode = MODE_KEYS
            for (s in 0..3) song.set(0, t, s, 4, true)
        }
        val engine = Engine(song)
        val out = FloatArray(size * 2)
        fun advanceTo(frame: Long) {
            while (engine.framesRendered < frame) engine.renderOffline(out, size)
        }
        fun checkSelection(index: Int, stage: String, earliest: Long) {
            for (t in listOf(0, 2)) {
                val event = checkNotNull(engine.videoPlayback.get(t))
                check(event.hitFrame >= earliest && event.hitFrame < engine.framesRendered) {
                    "$stage track=$t stale event at ${event.hitFrame}, expected at or after $earliest"
                }
                val selected = event.slice
                check(selected === slices[index]) {
                    "$stage track=$t takes=$takes block=$size expected=$index got=${slices.indexOfFirst { it === selected }}"
                }
            }
        }
        engine.transport(true)
        for (s in 0..takes) {
            advanceTo(s * 6000L + 960)
            checkSelection(s % takes, "during pattern", s * 6000L - 32)
        }
        val before = engine.framesRendered
        engine.transport(false)
        if (restart) engine.transport(true) else for (t in listOf(0, 2)) engine.trigger(t, 4)
        advanceTo(before + 1440)
        checkSelection(0, if (restart) "after PLAY" else "after pad", before)
        check(out.any { kotlin.math.abs(it) > 0.0001f })
    }

    private fun verifyManual(size: Int, takes: Int) {
        val song = Song().apply { bpm = 120f }
        val choices = List(takes) { i -> Slice(i * SR, (i + 1) * SR, Category.TONE, 60f) }
        song.tracks[0].clip = Clip("keys", "keys", FloatArray(takes * SR) { .1f * sin(.03f * it) },
            emptyList(), 30f, choices)
        song.tracks[0].mode = MODE_KEYS
        song.set(0, 0, 0, 4, true)
        val engine = Engine(song)
        val buf = FloatArray(size * 2)
        fun checkNote(expected: Int, start: () -> Unit) {
            val frame = engine.framesRendered
            start()
            while (engine.framesRendered < frame + 7200) engine.renderOffline(buf, size)
            val note = checkNotNull(engine.videoPlayback.get(0))
            check(note.hitFrame >= frame && note.slice === choices[expected])
        }
        checkNote(0) { engine.trigger(0, 4) }
        checkNote(1) { engine.transport(true) }
        engine.transport(false)
        engine.renderOffline(buf, size)
        checkNote(0) { engine.trigger(0, 4) }
        engine.transport(false)
        checkNote(0) { engine.trigger(0, 4) }
    }
}
