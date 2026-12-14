package com.moperator.media

import com.moperator.audio.Fft
import com.moperator.audio.SR
import kotlin.math.*

/** Attacks are increases in perceptual energy across 16 overlapping frequency bands. */
internal object Onsets {
    internal fun windowSize(sampleRate: Int) = 1 shl log2(sampleRate * .01f).roundToInt().coerceAtLeast(1)

    fun cuts(pcm: FloatArray, sampleRate: Int = SR): List<Pair<Int, Int>> {
        require(sampleRate > 0)
        if (pcm.isEmpty()) return emptyList()
        val n = windowSize(sampleRate)
        val hop = n / 2
        val window = FloatArray(n) { ((1 - cos(2 * PI * (it + 0.5) / n)) / n).toFloat() }
        val centers = FloatArray(16) { (200 * 75.0.pow(it / 15.0) * n / sampleRate).toFloat() }
        val widths = FloatArray(16) { centers[it] * (75.0.pow(2.0 / 15) - 1).toFloat() }
        val bandWeights = Array(16) { band ->
            FloatArray(n / 2 + 1) { bin ->
                val x = (bin - centers[band]) / widths[band]
                if (abs(x) < 1 && bin > 0) (1 - x * x).pow(3) else 0f
            }
        }
        val count = pcm.size / hop
        val fft = Fft(n)
        val re = FloatArray(n)
        val im = FloatArray(n)
        val energy = Array(count) { FloatArray(16) }
        for (frame in 0 until count) {
            val start = (frame + 1) * hop - n
            for (i in 0 until n) { re[i] = pcm.getOrElse(start + i) { 0f } * window[i]; im[i] = 0f }
            fft.transform(re, im, false)
            for (k in 1..n / 2) re[k] = re[k] * re[k] + im[k] * im[k]
            val e = energy[frame]
            for (b in 0 until 16) for (k in 1..n / 2) e[b] += re[k] * bandWeights[b][k]
            for (b in 1 until 16) e[b] = 0.67f * e[b] + 0.33f * e[b - 1]
            for (b in 14 downTo 0) e[b] = 0.67f * e[b] + 0.33f * e[b + 1]
            for (b in 0 until 16) e[b] = sqrt(sqrt(e[b] + 1e-8f)) - 0.01f
        }
        val rate = sampleRate.toFloat() / hop
        val radius = (rate * 0.15f + 0.7f).toInt()
        val weights = FloatArray(radius) { 1f - (it.toFloat() / radius).pow(2) }
        val novelty = FloatArray(count)
        for (frame in 0 until count - radius) for (b in 0 until 16) {
            var before = 0f
            var after = 0f
            for (j in 1 until radius) {
                val weight = weights[j]
                after += weight * energy[frame + j][b]
                before += weight * (if (frame < j) 0.5f else 1f) * energy[abs(frame - j)][b]
            }
            novelty[frame] += max(0f, after - (1.33f + 1f / widths[b]) * before)
        }
        val starts = peaks(novelty, rate).take(16).map { ((it + 0.1f) * hop).toInt().coerceIn(0, pcm.lastIndex) }.distinct()
        return starts.mapIndexed { i, start -> start to (starts.getOrNull(i + 1) ?: pcm.size) }
    }

    internal fun peaks(values: FloatArray, rate: Float): List<Float> {
        val threshold = (values.maxOrNull() ?: 0f) * 0.05f
        if (threshold <= 0f) return emptyList()
        val minSide = (rate * 0.08f + 0.7f).toInt()
        val meanSide = rate * 0.15f + 0.7f
        val horizon = (2 * meanSide - minSide + 1).toInt()
        val result = ArrayList<Float>()
        var i = 0
        while (i < values.size) {
            if (values[i] < threshold) { i++; continue }
            fun extent(direction: Int): Int {
                for (j in 1..horizon) {
                    val at = i + direction * j
                    if (at !in values.indices) return horizon
                    if (values[at] >= values[i]) return j - 1
                }
                return horizon
            }
            val left = extent(-1)
            val right = extent(1)
            if (left >= minSide && right >= minSide && left + right >= 2 * meanSide) {
                var offset = 0f
                if (i > 0 && i < values.lastIndex) {
                    val curve = values[i - 1] - 2 * values[i] + values[i + 1]
                    if (curve != 0f) offset = 0.5f * (values[i - 1] - values[i + 1]) / curve
                }
                result += i + offset
            }
            i += minOf(right + 1, minSide).coerceAtLeast(1)
        }
        return result
    }
}
