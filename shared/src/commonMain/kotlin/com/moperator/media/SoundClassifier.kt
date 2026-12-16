package com.moperator.media

import com.moperator.platform.Assets
import kotlin.math.*

/** Runs YAMNet locally. No network or audio changes on the playback path. */
internal object SoundClassifier {
    private const val RATE = 16000
    private const val HOP = WINDOW_SAMPLES / 2

    fun analyze(pcm: FloatArray, rate: Int, starts: List<Int>, slices: Array<Slice?>): Array<SoundKind> {
        val rules = SoundRules(Assets.read("sound-events-labels.txt").decodeToString().trimEnd().lines())
        val audio = resample(pcm, rate)
        val input = FloatArray(WINDOW_SAMPLES)
        val scores = FloatArray(EVENT_COUNT)
        val result = Array(maxOf(1, (audio.size + HOP / 2) / HOP)) { SoundKind.UNKNOWN }
        val audition = BooleanArray(result.size)
        SoundModel(Assets.read("sound-events.tflite")).use { model ->
            for (frame in result.indices) {
                val start = frame * HOP - HOP / 2
                for (j in input.indices) input[j] = audio.getOrElse(start + j) { 0f }
                model.run(input, scores)
                val primary = rules.classify(scores)
                // A tentative role for a shared window must not trigger extra pad analysis.
                audition[frame] = primary in SoundRules.rhythm
                result[frame] = rules.refineMusic(primary, scores)
            }
            // Several pads can share a window. Audition at most once per eligible pad,
            // without changing its boundaries, saved PCM or the shared prediction.
            for ((i, start) in starts.withIndex()) {
                val slice = slices[i] ?: continue
                val from = (start.toLong() * RATE / rate).toInt()
                val until = starts.getOrNull(i + 1)?.let { (it.toLong() * RATE / rate).toInt() } ?: audio.size
                val length = until - from
                if (length > HOP) {
                    if (result[slice.soundFrame(result.indices)] != SoundKind.HIHAT) continue
                    if (!sustained(audio, from)) continue
                    repeatAttack(audio, from, input)
                    model.run(input, scores)
                    // Only an independently supported cymbal can replace a sustained hat.
                    if (rules.classify(scores) == SoundKind.CYMBAL) slice.sound = SoundKind.CYMBAL
                    continue
                }
                if (length < RATE / 25) continue
                val frame = ((from + length / 2) / HOP).coerceIn(result.indices)
                if (!audition[frame]) continue
                input.fill(0f)
                // At most four attacks in a window. Leave silence after short hits.
                for (offset in input.indices step maxOf(length, RATE / 4)) {
                    audio.copyInto(input, offset, from, minOf(until, from + input.size - offset))
                }
                normalize(input)
                model.run(input, scores)
                val kind = rules.classify(scores)
                // A loud neighbour is not evidence that the short pad contains the same hit.
                slice.sound = if (kind in SoundRules.rhythm) kind else SoundKind.PERCUSSION
            }
        }
        return result
    }

    // A sustained pad loses at most 10 dB between the first and third 100 ms.
    private fun sustained(audio: FloatArray, start: Int): Boolean {
        var attack = 0f
        var tail = 0f
        for (i in start until start + RATE / 10) {
            val late = audio[i + RATE / 5]
            attack += audio[i] * audio[i]
            tail += late * late
        }
        return attack > 0f && tail >= attack * 0.1f
    }

    // Tile only the first quarter second. Fade the seams in the scratch buffer.
    private fun repeatAttack(audio: FloatArray, start: Int, input: FloatArray) {
        val fade = RATE / 200
        for (offset in input.indices step RATE / 4) {
            val size = minOf(RATE / 4, input.size - offset)
            audio.copyInto(input, offset, start, start + size)
            for (i in 0 until fade) input[offset + size - 1 - i] *= i.toFloat() / fade
        }
        normalize(input)
    }

    /** Windowed sinc. Limit bandwidth to the destination Nyquist frequency before decimation. */
    internal fun resample(pcm: FloatArray, rate: Int): FloatArray {
        require(rate > 0)
        val out = FloatArray((pcm.size.toLong() * RATE / rate).toInt())
        val cutoff = minOf(1.0, RATE.toDouble() / rate)
        val radius = ceil(8 / cutoff).toInt().coerceAtMost(128)
        val kernels = Array(128) { phase ->
            FloatArray(2 * radius) { tap ->
                val t = tap - radius + 1 - phase / 128.0
                val x = PI * t * cutoff
                val window = 0.5 + 0.5 * cos(PI * t / radius)
                (if (x == 0.0) 1.0 else sin(x) / x * window).toFloat()
            }.apply { val sum = sum(); for (i in indices) this[i] /= sum }
        }
        for (i in out.indices) {
            val position = i.toLong() * rate
            val base = (position / RATE).toInt()
            val kernel = kernels[(position % RATE * 128 / RATE).toInt()]
            for (tap in kernel.indices) out[i] += pcm.getOrElse(base + tap - radius + 1) { 0f } * kernel[tap]
        }
        normalize(out)
        return out
    }

    private fun normalize(samples: FloatArray) {
        // Limit gain to 20 dB so residual energy cannot be promoted to full scale.
        var peak = 0.1f
        for (sample in samples) peak = max(peak, abs(sample))
        for (i in samples.indices) samples[i] /= peak
    }
}
