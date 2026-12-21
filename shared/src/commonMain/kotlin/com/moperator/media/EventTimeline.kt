package com.moperator.media

import com.moperator.platform.Assets
import kotlin.math.*

/** Local import profile. Only the event detector uses this clock and interpolation. */
internal object EventTimeline {
    private const val RATE = 16_000
    private const val STEP = WINDOW_SAMPLES / 2
    private const val PHASES = 128
    private const val KIT_TABLE = "drum-family.bin"

    // Eight-point cardinal interpolation with a cosine taper. Phase zero reads tap three.
    private val taps = Array(PHASES) { phase ->
        FloatArray(8) { i ->
            val theta = PI * (i - 3 - phase.toDouble() / PHASES)
            if (theta == 0.0) 1f else (sin(theta) / theta * cos(theta / 8)).toFloat()
        }.apply {
            val scale = 1f / sum()
            for (i in indices) this[i] *= scale
        }
    }

    fun input(pcm: FloatArray, rate: Int): FloatArray {
        require(rate > 0)
        val stride = rate.toFloat() / RATE
        val samples = FloatArray((pcm.size.toLong() * RATE / rate).toInt())
        var peak = 0f
        for (i in samples.indices) {
            val position = i * stride
            val start = position.toInt()
            val phase = ((position - start) * PHASES).toInt()
            val kernel = taps[phase]
            var sample = 0f
            for (k in 0 until minOf(kernel.size, pcm.size - start)) {
                sample += pcm[start + k] * kernel[k]
            }
            samples[i] = sample
            peak = max(peak, abs(sample))
        }
        if (peak > 0f) for (i in samples.indices) samples[i] /= peak
        return samples
    }

    fun stabilize(events: Array<SoundKind>) {
        // The left neighbour has already been resolved. Endpoints remain anchors.
        for (i in 1 until events.lastIndex) {
            if (events[i - 1] == events[i + 1]) events[i] = events[i - 1]
        }
    }

    class Analysis(val sounds: Array<SoundKind>, private val hints: Array<SoundKind>?) {
        fun preferKeys(clip: Clip): Boolean {
            val votes = hints?.takeIf { it.isNotEmpty() } ?: return clip.mostlyMelodic
            var total = 0
            var melodic = 0
            for (slice in clip.slices) {
                if (slice == null || slice.length <= 0) continue
                total++
                val hint = votes[slice.soundFrame(votes.indices, clip.analysis?.soundOffset ?: 0f)]
                if (hint.melodic || (hint == SoundKind.UNKNOWN && slice.pitched)) melodic++
            }
            return 2 * melodic > total
        }
    }

    fun analyze(pcm: FloatArray, rate: Int, forArrangement: Boolean): Analysis {
        val audio = input(pcm, rate)
        val count = (audio.size + STEP / 2) / STEP
        if (count == 0) return Analysis(emptyArray(), null)
        val rules = SoundRules(Assets.read("sound-events-labels.txt").decodeToString().trimEnd().lines())
        val window = FloatArray(WINDOW_SAMPLES)
        val scores = FloatArray(EVENT_COUNT)
        val hints = if (forArrangement) Array(count) { SoundKind.UNKNOWN } else null
        val family = DrumFamily(Assets.read(KIT_TABLE))
        val embedding = FloatArray(EMBEDDING_SIZE)
        val events = SoundModel(Assets.read("sound-events.tflite")).use { model ->
            val choose = if (model.hasEmbedding) ({ family.predict(embedding) }) else null
            Array(count) { index ->
                val from = index * STEP - STEP / 2
                for (j in window.indices) window[j] = audio.getOrElse(from + j) { 0f }
                model.run(window, scores, embedding)
                val sound = rules.pad(scores, choose)
                if (hints != null) hints[index] = rules.arrangementHint(scores, sound)
                sound
            }
        }
        stabilize(events)
        if (hints != null) stabilize(hints)
        return Analysis(events, hints)
    }
}
