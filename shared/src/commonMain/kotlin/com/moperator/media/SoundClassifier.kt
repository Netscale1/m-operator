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
        SoundModel(Assets.read("sound-events.tflite")).use { model ->
            for (frame in result.indices) {
                val start = frame * HOP - HOP / 2
                for (j in input.indices) input[j] = audio.getOrElse(start + j) { 0f }
                model.run(input, scores)
                result[frame] = rules.classify(scores)
            }
            // Several pads can share a context window. Audition each short drum slice
            // separately at most once, without changing its boundaries or saved PCM.
            for ((i, start) in starts.withIndex()) {
                val slice = slices[i] ?: continue
                val from = (start.toLong() * RATE / rate).toInt()
                val until = starts.getOrNull(i + 1)?.let { (it.toLong() * RATE / rate).toInt() } ?: audio.size
                val length = until - from
                if (length !in RATE / 25..HOP) continue
                val frame = ((from + length / 2) / HOP).coerceIn(result.indices)
                if (result[frame] !in SoundRules.rhythm) continue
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
