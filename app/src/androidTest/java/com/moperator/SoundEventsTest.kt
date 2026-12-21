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

    private fun verifyModeSelection() {
        fun pad(kind: SoundKind, pitched: Boolean) =
            Slice(0, SR, kind.category, if (pitched) 60f else Float.NaN).apply { sound = kind }
        fun melodic(vararg pads: Slice) =
            Clip("kit", "kit", FloatArray(0), emptyList(), 30f, pads.toList()).mostlyMelodic

        val hit = pad(SoundKind.INSTRUMENT, false)
        val note = pad(SoundKind.INSTRUMENT, true)
        val drum = pad(SoundKind.SNARE, true)
        check(melodic(hit, note, drum))
        check(hit.sound == SoundKind.INSTRUMENT && !hit.pitched)
        check(melodic(note, hit))
        check(!melodic(note, drum))
        val collapsed = pad(SoundKind.SINGING, true).apply { end = start }
        check(!melodic(note, drum, collapsed))
        check(melodic(note, pad(SoundKind.KICK, false).apply { end = start }))
        check(!melodic(collapsed))
        check(melodic(note, note, drum))
        check(melodic(pad(SoundKind.HORN, false), note, drum))
        check(melodic(Slice(0, SR, Category.TONE, 60f)))
    }

    private fun verify(): String {
        verifyModeSelection()
        val assets = targetContext.assets
        val names = assets.open("sound-events-labels.txt").bufferedReader().use { it.readLines() }
        check(names.size == 521)
        val type = Class.forName("com.moperator.media.SoundRules")
        val rules = type.getConstructor(List::class.java).newInstance(names)
        val ranked = type.getMethod("ranked", FloatArray::class.java)
        val arrange = type.getMethod("arrangementHint", FloatArray::class.java, SoundKind::class.java)
        fun hint(expected: SoundKind, vararg entries: Pair<String, Float>) {
            val x = FloatArray(names.size)
            for ((label, score) in entries) x[names.indexOf(label)] = score
            val original = x.copyOf()
            val pad = ranked.invoke(rules, x) as SoundKind
            check(arrange.invoke(rules, x, pad) == expected)
            check(original.contentEquals(x) && ranked.invoke(rules, x) == pad)
        }
        hint(SoundKind.INSTRUMENT, "Drum machine" to .6f, "Musical instrument" to .4f)
        hint(SoundKind.SNARE, "Drum kit" to .6f, "Musical instrument" to .4f, "Snare drum" to .2f)
        hint(SoundKind.KICK, "Drum" to .6f, "Musical instrument" to .4f, "Bass drum" to .05f)
        hint(SoundKind.INSTRUMENT, "Drum" to .6f, "Musical instrument" to .4f, "Bass drum" to .049f)
        hint(SoundKind.PERCUSSION, "Drum" to .6f, "Musical instrument" to .049f)
        hint(SoundKind.PERCUSSION, "Music" to .8f, "Drum kit" to .6f, "Musical instrument" to .4f)
        fun event(expected: SoundKind, vararg entries: Pair<String, Float>) {
            val scores = FloatArray(names.size)
            for ((name, value) in entries) scores[names.indexOf(name)] = value
            val original = scores.copyOf()
            check(ranked.invoke(rules, scores) == expected) { "Unexpected ranked family for ${entries.toList()}" }
            check(original.contentEquals(scores))
        }
        event(SoundKind.UNKNOWN)
        event(SoundKind.UNKNOWN, "Noise" to .8f, "Hammer" to .049f)
        event(SoundKind.HAMMER, "Noise" to .8f, "Hammer" to .05f)
        event(SoundKind.INSTRUMENT, "Music" to .9f)
        event(SoundKind.SPEECH, "Music" to .9f, "Speech" to .3f, "Piano" to .25f)
        event(SoundKind.INSTRUMENT, "Music" to .9f, "Speech" to .25f, "Piano" to .3f)
        event(SoundKind.SPEECH, "Music" to .9f, "Speech" to .3f, "Piano" to .3f)
        event(SoundKind.INSTRUMENT, "Music" to .9f, "Noise" to .6f, "Silence" to .5f,
            "Sampler" to .4f, "Synthesizer" to .3f, "Speech" to .2f)
        event(SoundKind.PERCUSSION, "Music" to .9f, "Drum" to .5f, "Rimshot" to .02f)
        event(SoundKind.SNARE, "Music" to .9f, "Drum" to .5f, "Rimshot" to .03f)
        event(SoundKind.KICK, "Drum" to .8f, "Bass drum" to .3f,
            "Snare drum" to .15f, "Rimshot" to .14f, "Cymbal" to .1f, "Hi-hat" to .09f)
        event(SoundKind.SNARE, "Percussion" to .75f, "Bass drum" to .1f, "Rimshot" to .2f)
        event(SoundKind.PERCUSSION, "Drum" to .8f, "Bass drum" to .25f,
            "Snare drum" to .125f, "Clapping" to .125f)
        event(SoundKind.PERCUSSION, "Drum" to .8f, "Bass drum" to .049f)
        event(SoundKind.KICK, "Drum" to .8f, "Bass drum" to .05f)
        event(SoundKind.KICK, "Music" to .9f, "Drum machine" to .8f,
            "Drum" to .1f, "Bass drum" to .01f, "Snare drum" to .002f)
        event(SoundKind.SNARE, "Music" to .9f, "Drum kit" to .7f,
            "Drum" to .1f, "Snare drum" to .006f, "Rimshot" to .005f)
        event(SoundKind.PERCUSSION, "Music" to .9f, "Drum machine" to .8f, "Bass drum" to .01f)
        event(SoundKind.PERCUSSION, "Music" to .9f, "Drum machine" to .8f,
            "Drum" to .2f, "Bass drum" to .009f)
        event(SoundKind.PERCUSSION, "Music" to .9f, "Drum machine" to .8f,
            "Drum" to .1f, "Bass drum" to .01f, "Snare drum" to .01f)
        event(SoundKind.KICK, "Music" to .9f, "Drum kit" to .6f, "Bass drum" to .3f)
        event(SoundKind.HIHAT, "Music" to .9f, "Hi-hat" to .45f, "Cymbal" to .4f)
        event(SoundKind.HIHAT, "Music" to .9f, "Hi-hat" to .4f, "Cymbal" to .45f)
        event(SoundKind.CYMBAL, "Music" to .9f, "Hi-hat" to .1f, "Cymbal" to .45f)
        event(SoundKind.CYMBAL, "Hi-hat" to .3f, "Cymbal" to .5f)
        event(SoundKind.HIHAT, "Hi-hat" to .3f, "Cymbal" to .5f, "Percussion" to .25f)
        event(SoundKind.CLAP, "Music" to .9f, "Clapping" to .4f)
        check(runCatching { ranked.invoke(rules, FloatArray(520)) }.isFailure)
        check(runCatching { ranked.invoke(rules, FloatArray(521) { Float.NaN }) }.isFailure)
        val classify = type.getMethod("classify", FloatArray::class.java)
        fun kind(scores: FloatArray) = classify.invoke(rules, scores) as SoundKind
        val refine = type.getMethod("refineMusic", SoundKind::class.java, FloatArray::class.java)
        fun checkRole(primary: SoundKind, context: SoundKind, values: Array<out Pair<String, Float>>) {
            val scores = FloatArray(names.size)
            for ((label, value) in values) scores[names.indexOf(label)] = value
            val detected = kind(scores)
            check(detected == primary) { "Unexpected mapping for ${values.toList()}" }
            check(refine.invoke(rules, detected, scores) == context) { "Unexpected context for ${values.toList()}" }
        }
        fun expect(expected: SoundKind, vararg values: Pair<String, Float>) =
            checkRole(expected, expected, values)
        fun music(primary: SoundKind, context: SoundKind, vararg values: Pair<String, Float>) =
            checkRole(primary, context, arrayOf("Music" to .9f, *values))

        music(SoundKind.INSTRUMENT, SoundKind.CYMBAL, "Cymbal" to .1f)
        music(SoundKind.INSTRUMENT, SoundKind.HIHAT, "Hi-hat" to .1f)
        music(SoundKind.INSTRUMENT, SoundKind.KICK, "Drum kit" to .15f, "Bass drum" to .06f)
        music(SoundKind.PERCUSSION, SoundKind.SNARE, "Drum" to .38f, "Snare drum" to .13f, "Rimshot" to .09f)
        music(SoundKind.PERCUSSION, SoundKind.HIHAT, "Percussion" to .3f, "Cymbal" to .08f, "Hi-hat" to .12f)
        music(SoundKind.PERCUSSION, SoundKind.CYMBAL, "Percussion" to .3f, "Cymbal" to .12f, "Hi-hat" to .08f)
        // Conflicting families, ties and weak parents retain the first decision.
        expect(SoundKind.PERCUSSION, "Music" to .9f, "Drum" to .3f, "Cymbal" to .08f, "Hi-hat" to .08f)
        expect(SoundKind.PERCUSSION, "Music" to .9f, "Drum" to .3f, "Bass drum" to .15f, "Snare drum" to .09f)
        expect(SoundKind.INSTRUMENT, "Music" to .9f, "Bass drum" to .1f, "Rimshot" to .1f)
        expect(SoundKind.INSTRUMENT, "Music" to .9f, "Drum machine" to .04f, "Bass drum" to .03f)
        expect(SoundKind.INSTRUMENT, "Music" to .9f, "Drum machine" to .4f, "Piano" to .3f, "Bass drum" to .1f)
        expect(SoundKind.INSTRUMENT, "Music" to .9f, "Piano" to .16f, "Bass drum" to .1f)
        expect(SoundKind.INSTRUMENT, "Music" to .9f, "Clapping" to .12f, "Bass drum" to .1f)
        expect(SoundKind.INSTRUMENT, "Musical instrument" to .9f, "Hi-hat" to .14f)
        expect(SoundKind.PERCUSSION, "Music" to .9f, "Drum kit" to .6f)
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
        checkSustainedPads()
        checkAuto()
        checkResampling()
        checkTimeline()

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

    private fun checkSustainedPads() {
        val type = Class.forName("com.moperator.media.SoundClassifier")
        val classifier = type.getField("INSTANCE").get(null)
        val sustained = type.getDeclaredMethod("sustained", FloatArray::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val repeat = type.getDeclaredMethod("repeatAttack", FloatArray::class.java, Int::class.javaPrimitiveType,
            FloatArray::class.java).apply { isAccessible = true }
        val start = 137
        val audio = FloatArray(start + 7801)
        fun hasTail() = sustained.invoke(classifier, audio, start) as Boolean
        check(!hasTail())
        audio.fill(1f, start, start + 1600)
        audio.fill(.31f, start + 3200, start + 4800)
        check(!hasTail())
        audio.fill(.32f, start + 3200, start + 4800)
        check(hasTail())

        val original = audio.copyOf()
        fun audition() = FloatArray(15600) { Float.NaN }.also { repeat.invoke(classifier, audio, start, it) }
        val first = audition()
        check(audio.contentEquals(original))
        check(first.all { it.isFinite() } && first[0] == 1f)
        for (i in intArrayOf(3999, 7999, 11999, 15599)) check(first[i] == 0f)
        audio.fill(-1f, start + 4000)
        check(first.contentEquals(audition()))
    }

    private fun checkTimeline() {
        val type = Class.forName("com.moperator.media.EventTimeline")
        val profile = type.getField("INSTANCE").get(null)
        val input = type.methods.single { it.name == "input" }
        fun signal(pcm: FloatArray, rate: Int) = input.invoke(profile, pcm, rate) as FloatArray
        val impulse = FloatArray(240)
        impulse[6] = -0.02f
        val original = impulse.copyOf()
        val out = signal(impulse, 48000)
        check(out.size == 80 && out[1] == -1f)
        check(out.indices.all { it == 1 || abs(out[it]) < 1e-6f })
        check(impulse.contentEquals(original))
        check(signal(FloatArray(441), 44100).all { it == 0f })
        val constant = signal(FloatArray(441) { .5f }, 44100)
        check(constant.size == 160 && constant.take(150).all { abs(it - constant[0]) < 1e-5f })

        val resolve = type.methods.single { it.name == "stabilize" }
        val a = SoundKind.HIHAT
        val b = SoundKind.CLAP
        val c = SoundKind.UNKNOWN
        fun resolve(vararg roles: SoundKind): List<SoundKind> {
            resolve.invoke(profile, roles as Any)
            return roles.toList()
        }
        check(resolve().isEmpty() && resolve(a, b) == listOf(a, b))
        check(resolve(a, b, a, b, a) == List(5) { a })
        check(resolve(a, b, c) == listOf(a, b, c))
        check(resolve(c, b, c) == listOf(c, c, c))
        val features = AudioFeatures(10f, FloatArray(0), FloatArray(0), FloatArray(0))
        features.sounds = arrayOf(a, b, c, a)
        val cut = Slice(70200 - 10, 70200 + 10, Category.HIT, Float.NaN)
        val pads = arrayOf<Slice?>(cut)
        fun select(): SoundKind? {
            features.update(FloatArray(0), pads, cut)
            return cut.sound
        }
        check(select() == c)
        cut.end++
        check(select() == a)
        cut.start = 0
        cut.end = SR * 3
        check(select() == b)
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
        check(importHits(0, List(16) { SoundKind.HIHAT }).isNotEmpty())
        repeat(17) {
            val notes = importHits(1, listOf(SoundKind.HIHAT, SoundKind.INSTRUMENT))
            check(notes.isNotEmpty() && notes.all { it == 1 }) {
                "Wrong AUTO pads after a full hi-hat bank on repeat $it: ${notes.distinct()}"
            }
        }
        for (role in listOf(SoundKind.PERCUSSION, SoundKind.SNARE, SoundKind.KICK)) {
            repeat(17) {
                val notes = importHits(2, listOf(role, SoundKind.INSTRUMENT))
                check(notes.isNotEmpty() && notes.all { it == 1 }) { "Exhausted $role at $it" }
            }
        }
        // A cymbal must not change the phrases of the other pads.
        fun fresh(vararg events: SoundKind): List<Int> {
            val hits = events.mapIndexed { i, e -> Slice(i * 1200, (i + 1) * 1200, e.category, Float.NaN).apply { sound = e } }
            val song = Song()
            generate.invoke(type.getConstructor().newInstance(), song, 0,
                Clip("kit", "kit", FloatArray(SR), emptyList(), 30f, hits), false)
            return (0..3).flatMap { song.steps[it][0].toList() }
        }
        check(fresh(SoundKind.HIHAT, SoundKind.SNARE, SoundKind.KICK, SoundKind.CYMBAL) ==
            fresh(SoundKind.HIHAT, SoundKind.SNARE, SoundKind.KICK))
        val tone = Slice(0, SR, Category.TONE, 60f).apply { sound = SoundKind.INSTRUMENT }
        val melody = Clip("tone", "tone", FloatArray(SR), emptyList(), 30f, listOf(tone))
        repeat(17) {
            generate.invoke(generator, project, 3, melody, true)
            check((0..3).any { bar -> project.steps[bar][3].any { it != 0 } }) { "Empty melody at $it" }
        }
        // Without a phrase of its own, the pad leaves the fallback to the last one.
        val silent = listOf(SoundKind.CYMBAL, SoundKind.SHAKER, SoundKind.TAMBOURINE, SoundKind.SWITCH)
        for (event in silent + listOf(SoundKind.HIHAT, SoundKind.PERCUSSION, SoundKind.KICK, SoundKind.CLAP,
            SoundKind.SNARE, SoundKind.TOM)) {
            val hit = Slice(0, SR / 2, event.category, Float.NaN).apply { sound = event }
            val other = Slice(SR / 2, SR, Category.TONE, 60f).apply { sound = SoundKind.INSTRUMENT }
            val clip = Clip("events", "events", FloatArray(SR), emptyList(), 30f, listOf(hit, other))
            val song = Song()
            generate.invoke(type.getConstructor().newInstance(), song, 0, clip, false)
            val pads = (0..3).flatMap { song.steps[it][0].toList() }.filter { it != 0 }
            val expected = if (event in silent) 2 else 1
            check(pads.isNotEmpty() && pads.all { it == expected }) { "Wrong AUTO pads for $event: $pads" }
            val features = AudioFeatures(10f, FloatArray(10), FloatArray(10), FloatArray(10))
            features.sounds = arrayOf(SoundKind.BELL, SoundKind.SPEECH)
            features.update(clip.pcm, clip.slices, other)
            check(hit.sound == event && other.sound == SoundKind.SPEECH)
        }
    }
}
