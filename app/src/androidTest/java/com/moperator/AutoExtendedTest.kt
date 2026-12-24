package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Song
import com.moperator.media.Clip
import com.moperator.media.Slice
import com.moperator.media.SoundKind

/** Tests both the unchanged primary generation and the new complement policy. */
class AutoExtendedTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching { verify() }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS isolated, mixed, dense, baseline, melody, other-track preservation")
        })
    }

    private val type = Class.forName("com.moperator.audio.AutoPatterns")
    private fun generate(extended: Boolean, vararg kinds: SoundKind, melodic: Boolean = false): IntArray {
        val clip = Clip("fixture", "fixture", FloatArray(2400 * kinds.size), emptyList(), 30f,
            kinds.mapIndexed { i, k -> Slice(i * 2400, (i + 1) * 2400, k.category, Float.NaN).apply { sound = k } })
        val song = Song().apply { steps[0][1][5] = 4 }
        type.getMethod(if (extended) "generateExtended" else "generate", Song::class.java, Int::class.javaPrimitiveType,
            Clip::class.java, Boolean::class.javaPrimitiveType).invoke(type.getConstructor().newInstance(), song, 0, clip, melodic)
        check(song.steps[0][1][5] == 4) { "other track changed" }
        return IntArray(64) { song.steps[it / 16][0][it % 16] }
    }

    private fun verify() {
        val secondary = arrayOf(SoundKind.CYMBAL, SoundKind.SHAKER, SoundKind.TAMBOURINE, SoundKind.SWITCH)
        for (k in secondary) {
            val steps = generate(true, k)
            check(steps.any { it == 1 } && steps.all { it == 0 || it == 1 }) { "missing $k" }
            check(!steps.contentEquals(generate(false, k))) { "generic kick fallback remains $k" }
        }
        val unique = secondary.map { generate(true, it).toList() }.distinct()
        check(unique.size == 4) { "secondary classes should have distinct rhythms" }
        for (k in secondary) {
            val basic = generate(false, SoundKind.KICK, k)
            val rich = generate(true, SoundKind.KICK, k)
            check(basic.indices.all { basic[it] == 0 || basic[it] == rich[it] }) { "primary overwritten $k" }
            check(rich.any { it == 2 }) { "missing accompaniment $k" }
        }
        val core = arrayOf(SoundKind.KICK, SoundKind.SNARE, SoundKind.HIHAT, SoundKind.CLAP)
        val baseline = generate(false, *core)
        check(baseline.contentEquals(generate(true, *core))) { "primary-only changed" }
        val full = generate(true, *core, *secondary)
        check(baseline.indices.all { baseline[it] == 0 || baseline[it] == full[it] }) { "dense groove overwritten" }
        check(generate(false, SoundKind.INSTRUMENT, melodic = true).contentEquals(generate(true, SoundKind.INSTRUMENT, melodic = true)))
        check(generate(true).all { it == 0 })
        for (kinds in secondary.map { arrayOf(it) } + secondary.map { arrayOf(SoundKind.KICK, it) } + listOf(core + secondary)) {
            val clip = Clip("fixture", "fixture", FloatArray(2400 * kinds.size), emptyList(), 30f,
                kinds.mapIndexed { i, k -> Slice(i * 2400, (i + 1) * 2400, k.category, Float.NaN).apply { sound = k } })
            val choices = type.getConstructor().newInstance()
            val extended = type.getMethod("generateExtended", Song::class.java, Int::class.javaPrimitiveType,
                Clip::class.java, Boolean::class.javaPrimitiveType)
            repeat(16) { round ->
                val song = Song()
                extended.invoke(choices, song, 1, clip, false)
                val bars = List(4) { song.steps[it][1].toList() }.distinct()
                check(bars.size > 1 && (kinds.size == 1 || bars.size == 4)) { "${kinds.toList()} $round repeats: $bars" }
            }
        }
    }
}
