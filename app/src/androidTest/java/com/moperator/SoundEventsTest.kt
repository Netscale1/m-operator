package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.*
import org.json.JSONObject

/** Device regression suite. Optional recordings stay in the test device's cache directory. */
class SoundEventsTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = runCatching { verify() }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: result.getOrThrow())
        })
    }

    private fun verify(): String {
        val assets = targetContext.assets
        val names = assets.open("sound-events-labels.txt").bufferedReader().use { it.readLines() }
        check(names.size == 521)
        val type = Class.forName("com.moperator.media.SoundRules")
        val rules = type.getConstructor(List::class.java).newInstance(names)
        val classify = type.getMethod("classify", FloatArray::class.java)
        fun kind(scores: FloatArray) = classify.invoke(rules, scores) as SoundKind
        fun expect(expected: SoundKind, vararg values: Pair<String, Float>) {
            val scores = FloatArray(names.size)
            for ((label, value) in values) scores[names.indexOf(label)] = value
            check(kind(scores) == expected) { "Unexpected mapping for ${values.toList()}" }
        }
        expect(SoundKind.UNKNOWN)
        expect(SoundKind.UNKNOWN, "Silence" to .8f, "Clapping" to .24f)
        expect(SoundKind.UNKNOWN, "Snare drum" to .049f)
        expect(SoundKind.KICK, "Music" to .9f, "Drum" to .6f, "Bass drum" to .35f)
        expect(SoundKind.SNARE, "Snare drum" to .5f)
        expect(SoundKind.SNARE, "Rimshot" to .5f)
        expect(SoundKind.CYMBAL, "Cymbal" to .7f, "Hi-hat" to .1f)
        // The middle band needs supporting context. Either event can supply it.
        expect(SoundKind.CYMBAL, "Cymbal" to .7f, "Hi-hat" to .4f)
        expect(SoundKind.HIHAT, "Cymbal" to .7f, "Hi-hat" to .4f, "Percussion" to .3f)
        expect(SoundKind.HIHAT, "Cymbal" to .7f, "Hi-hat" to .4f, "Drum" to .05f)
        expect(SoundKind.CYMBAL, "Cymbal" to .6f, "Hi-hat" to .299f, "Percussion" to .5f)
        expect(SoundKind.HIHAT, "Cymbal" to .6f, "Hi-hat" to .30f, "Percussion" to .25f)
        expect(SoundKind.CYMBAL, "Cymbal" to .5f, "Hi-hat" to .349f)
        expect(SoundKind.HIHAT, "Cymbal" to .5f, "Hi-hat" to .35f)
        expect(SoundKind.HIHAT, "Cymbal" to .4f, "Hi-hat" to .7f)
        expect(SoundKind.CYMBAL, "Cymbal" to .08f, "Hi-hat" to .049f, "Drum" to .2f)
        expect(SoundKind.KICK, "Cymbal" to .6f, "Hi-hat" to .5f, "Bass drum" to .8f)
        expect(SoundKind.CLAP, "Clapping" to .5f)
        expect(SoundKind.PERCUSSION, "Music" to .8f, "Percussion" to .45f, "Bass drum" to .05f)
        expect(SoundKind.PERCUSSION, "Drum" to .5f)
        expect(SoundKind.INSTRUMENT, "Music" to .8f, "Drum kit" to .01f)
        expect(SoundKind.SPEECH, "Speech" to .8f, "Clapping" to .02f)
        check(runCatching { kind(FloatArray(520)) }.isFailure)
        check(runCatching { kind(FloatArray(521) { Float.NaN }) }.isFailure)
        checkAuto()
        checkResampling()

        val model = assets.open("sound-events.tflite").use { it.readBytes() }
        val graph = TinyLite(model)
        var windows = 0
        var maxDelta = 0f
        SoundModel(model).use { runtime ->
            val x = FloatArray(15600)
            val actual = FloatArray(521)
            val portable = FloatArray(521)
            fun run(compare: Boolean): SoundKind {
                runtime.run(x, actual)
                check(actual.all { it in 0f..1f })
                if (compare) {
                    graph.run(x, portable)
                    val err = actual.indices.maxOf { abs(actual[it] - portable[it]) }
                    maxDelta = max(maxDelta, err)
                    check(err < .002f && kind(portable) == kind(actual)) { "Graph delta $err" }
                }
                return kind(actual)
            }
            check(run(true) == SoundKind.UNKNOWN)
            for (i in x.indices) x[i] = sin(2 * PI * 440 * i / 16000).toFloat()
            run(true)
            val dir = File(targetContext.cacheDir, "sound-events-test")
            if (dir.isDirectory) {
                val cases = JSONObject(File(dir, "cases.json").readText())
                val report = File(dir, "results.tsv")
                report.bufferedWriter().use { writer ->
                    for (id in cases.keys().asSequence().sorted()) {
                        require(id.matches(Regex("[a-z0-9_]+")))
                        val bytes = File(dir, "$id.f32").readBytes()
                        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                            .joinToString("") { "%02x".format(it) }
                        check(bytes.size == 4 * x.size && digest == cases.getJSONObject(id).getString("sha256"))
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(x)
                        val chosen = run(id == "kick_hard_single" || id == "groove_4")
                        val top = actual.indices.sortedByDescending { actual[it] }.take(8)
                        writer.appendLine("$id\t$chosen\t" + top.joinToString("|") { "${names[it]}=${actual[it]}" })
                        windows++
                    }
                }
                check(windows == cases.length() && windows > 0)
            }
        }
        return "PASS YAMNet mapping, AUTO, resampling, graph delta $maxDelta, optional windows $windows"
    }

    private fun checkResampling() {
        val type = Class.forName("com.moperator.media.SoundClassifier")
        val classifier = type.getField("INSTANCE").get(null)
        val resample = type.methods.single { it.name.substringBefore('$') == "resample" && it.parameterCount == 2 }
        fun signal(hz: Int) = FloatArray(48000) { sin(2 * PI * hz * it / 48000).toFloat() }
        fun level(hz: Int): Float {
            val y = resample.invoke(classifier, signal(hz), 48000) as FloatArray
            check(y.size == 16000)
            return (100 until y.size - 100).maxOf { abs(y[it]) }
        }
        check(level(1000) > .9f && level(12000) < .02f)
    }

    private fun checkAuto() {
        val type = Class.forName("com.moperator.audio.AutoPatterns")
        val generate = type.getMethod("generate", Song::class.java, Int::class.javaPrimitiveType,
            Clip::class.java, Boolean::class.javaPrimitiveType)
        // A project reuses the same generator across imports, even on different tracks.
        val generator = type.getConstructor().newInstance()
        val project = Song()
        fun importHits(track: Int, events: List<SoundKind>): List<Int> {
            val hits = events.mapIndexed { index, event ->
                Slice(index * 1200, (index + 1) * 1200, event.category, Float.NaN).apply { sound = event }
            }
            val clip = Clip("kit", "kit", FloatArray(SR), emptyList(), 30f, hits)
            check(!clip.mostlyMelodic)
            generate.invoke(generator, project, track, clip, false)
            return (0..3).flatMap { project.steps[it][track].toList() }.filter { it != 0 }
        }
        check(importHits(0, List(16) { SoundKind.CYMBAL }).isNotEmpty())
        repeat(17) {
            val notes = importHits(1, listOf(SoundKind.HIHAT, SoundKind.INSTRUMENT))
            check(notes.isNotEmpty() && notes.all { it == 1 }) {
                "Wrong AUTO pads after a full cymbal bank on repeat $it: ${notes.distinct()}"
            }
        }
        for (role in listOf(SoundKind.PERCUSSION, SoundKind.SNARE, SoundKind.KICK)) {
            repeat(17) {
                val notes = importHits(2, listOf(role, SoundKind.INSTRUMENT))
                check(notes.isNotEmpty() && notes.all { it == 1 }) { "Exhausted $role at $it" }
            }
        }
        val tone = Slice(0, SR, Category.TONE, 60f).apply { sound = SoundKind.INSTRUMENT }
        val melody = Clip("tone", "tone", FloatArray(SR), emptyList(), 30f, listOf(tone))
        repeat(17) {
            generate.invoke(generator, project, 3, melody, true)
            check((0..3).any { bar -> project.steps[bar][3].any { it != 0 } }) { "Empty melody at $it" }
        }
        for (event in listOf(SoundKind.HIHAT, SoundKind.CYMBAL, SoundKind.SHAKER, SoundKind.TAMBOURINE,
            SoundKind.PERCUSSION, SoundKind.KICK, SoundKind.CLAP, SoundKind.SNARE, SoundKind.TOM)) {
            val hit = Slice(0, SR / 2, event.category, Float.NaN).apply { sound = event }
            val other = Slice(SR / 2, SR, Category.TONE, 60f).apply { sound = SoundKind.INSTRUMENT }
            val clip = Clip("events", "events", FloatArray(SR), emptyList(), 30f, listOf(hit, other))
            val song = Song()
            generate.invoke(type.getConstructor().newInstance(), song, 0, clip, false)
            val pads = (0..3).flatMap { song.steps[it][0].toList() }.filter { it != 0 }
            check(pads.isNotEmpty() && pads.all { it == 1 }) { "$event was skipped by AUTO" }
            val features = AudioFeatures(10f, FloatArray(10), FloatArray(10), FloatArray(10))
            features.sounds = arrayOf(SoundKind.BELL, SoundKind.SPEECH)
            features.update(clip.pcm, clip.slices, other)
            check(hit.sound == event && other.sound == SoundKind.SPEECH)
        }
    }
}
