package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice

class AutoSequenceTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching {
            val type = Class.forName("com.moperator.audio.AutoPatterns")
            val generate = type.getMethod("generate", Song::class.java, Int::class.javaPrimitiveType,
                Clip::class.java, Boolean::class.javaPrimitiveType)
            val clip = Clip("tone", "tone", FloatArray(SR), emptyList(), 30f,
                listOf(Slice(0, SR, Category.TONE, 60f)))
            repeat(2) {
                val choices = type.getConstructor().newInstance()
                fun phrase(): Map<Int, Int> {
                    type.getMethod("reset").invoke(choices)
                    val song = Song()
                    generate.invoke(choices, song, 0, clip, true)
                    return (1..64).mapNotNull { step ->
                        val bits = song.steps[(step - 1) / 16][0][(step - 1) % 16]
                        if (bits == 0) null else step to bits.countTrailingZeroBits() + 1
                    }.toMap()
                }
                // Independent process starts repeat. NEW advances the selection.
                val first = phrase()
                check(first.size == 16 && first[9] == 7 && first[11] == 6 &&
                    first[13] == 5 && first[17] == 7) { "First phrase $first" }
                val second = phrase()
                check(second[1] == 3 && second[3] == 1 && second[7] == 5 &&
                    second[8] == 8) { "Second phrase $second" }
            }
            drums(type, generate)
            picture(clip)
        }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS two projects across two starts, four different drum patterns, pictures shared by step")
        })
    }

    /** Every drum phrase of every role: four different bars, with the beats and the pads of the first. */
    private fun drums(type: Class<*>, generate: java.lang.reflect.Method) {
        val kinds = listOf(listOf(Category.HIGH), listOf(Category.HIT), listOf(Category.LOW),
            listOf(Category.HIGH, Category.HIT, Category.LOW))
        for (kind in kinds) {
            val clip = Clip("drum", "drum", FloatArray(SR), emptyList(), 30f,
                kind.mapIndexed { i, category -> Slice(i * 1000, (i + 1) * 1000, category, 0f) })
            val choices = type.getConstructor().newInstance()
            repeat(16) { round ->
                val song = Song()
                generate.invoke(choices, song, 1, clip, false)
                val bars = List(4) { song.steps[it][1].toList() }
                check(bars.toSet().size == 4) { "$kind $round repeats a pattern: $bars" }
                check(bars.drop(1).all { bar -> bar.indices.count { bar[it] != bars[0][it] } in 1..6 }) { "$kind $round $bars" }
                val beats = listOf(0, 4, 8, 12)
                check(bars.all { bar -> beats.all { bar[it] == bars[0][it] } }) { "$kind $round moved a beat: $bars" }
                check(bars.flatten().all { it == 0 || it.countOneBits() == 1 && it < (1 shl kind.size) })
            }
        }
    }

    /** The preview follows the written steps and returns to the selected track on the others. */
    private fun picture(clip: Clip) {
        fun shown(song: Song, selected: Int): List<Int> {
            val engine = com.moperator.audio.Engine(song)
            engine.setChain(intArrayOf(0))
            engine.transport(true)
            val pcm = FloatArray(256)
            val seen = IntArray(16) { -1 }
            repeat((SR * 60.0 / song.bpm * 4 * .98 / 128).toInt()) {
                engine.renderOffline(pcm, 128)
                seen[engine.uiStep] = engine.videoTrackFor(selected)
            }
            return seen.toList()
        }
        val both = Song().apply {
            for (t in 0..1) { tracks[t].clip = clip; for (s in t * 4 until t * 4 + 4) videoSteps[0][s] = t }
        }
        check(shown(both, 0) == List(16) { if (it in 4..7) 1 else 0 }) { "Track 1 selected: ${shown(both, 0)}" }
        check(shown(both, 1) == List(16) { if (it < 4) 0 else 1 }) { "Track 2 selected: ${shown(both, 1)}" }
        both.videoSteps[0].fill(-1, 4)
        check(shown(both, 1) == List(16) { if (it < 4) 0 else 1 }) { "Only track 1 written: ${shown(both, 1)}" }
        val second = Song().apply { tracks[1].clip = clip; for (s in 4..7) videoSteps[0][s] = 1 }
        check(shown(second, 0).all { it == 1 }) { "Empty track shown: ${shown(second, 0)}" }
    }
}
