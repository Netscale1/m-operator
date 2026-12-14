package com.moperator.media

import com.moperator.audio.Fft
import com.moperator.audio.SR
import kotlin.math.*

/** Frame pitch from frequency-weighted autocorrelation, with a continuous path through candidates. */
internal object PitchTrack {
    private data class Candidate(val note: Float, val salience: Float, var score: Float = 0f, var previous: Int = 0)

    fun analyze(pcm: FloatArray, sampleRate: Int = SR): AudioFeatures {
        require(sampleRate > 0)
        val n = Onsets.windowSize(sampleRate) * 8
        val hop = n / 2
        val fft = Fft(n)
        val re = FloatArray(n)
        val im = FloatArray(n)
        val window = FloatArray(n) { ((1 - cos(2 * PI * (it + 0.5) / n)) / n).toFloat() }
        val frames = pcm.size / hop
        val amplitude = FloatArray(frames)
        val candidates = Array(frames) { frame ->
            val start = (frame + 1) * hop - n
            for (i in 0 until n) { re[i] = pcm.getOrElse(start + i) { 0f } * window[i]; im[i] = 0f }
            fft.transform(re, im, false)
            for (k in 0..n / 2) {
                val f = k * sampleRate.toFloat() / n / 1000
                val power = (re[k] * re[k] + im[k] * im[k]) * f / (f * (f * f + 1) + 0.2f)
                re[k] = power; im[k] = 0f
                if (k > 0 && k < n / 2) { re[n - k] = power; im[n - k] = 0f }
            }
            fft.transform(re, im, true)
            amplitude[frame] = sqrt(max(0f, re[0]))
            candidates(re, sampleRate)
        }
        for (frame in candidates.indices) for (candidate in candidates[frame]) {
            if (frame == 0) { candidate.score = candidate.salience; continue }
            var best = Float.NEGATIVE_INFINITY
            candidates[frame - 1].forEachIndexed { index, prev ->
                val cost = if ((candidate.note > 0) != (prev.note > 0)) 1.5f else {
                    val distance = (candidate.note - prev.note) / 12
                    2 * (sqrt(distance * distance + 1f / 144) - 1f / 12)
                }
                val score = prev.score + candidate.salience - cost
                if (score > best) { best = score; candidate.previous = index }
            }
            candidate.score = best
        }
        val notes = FloatArray(frames)
        val salience = FloatArray(frames)
        var selected = candidates.lastOrNull()?.indices?.maxByOrNull { candidates.last()[it].score } ?: 0
        for (frame in frames - 1 downTo 0) {
            val c = candidates[frame][selected]
            notes[frame] = c.note
            salience[frame] = if (c.note > 0) c.salience else 0f
            selected = c.previous
        }
        return AudioFeatures(sampleRate.toFloat() / hop, notes, salience, amplitude)
    }

    private fun candidates(ac: FloatArray, sampleRate: Int): List<Candidate> {
        val n = ac.size
        val result = arrayListOf(Candidate(0f, Float.fromBits(0x3eaa7efa)))
        if (ac[0] <= 1e-20f) return result
        val end = minOf(n / 2 - 8, sampleRate / 40)
        var lag = maxOf(10, sampleRate / 3500)
        var sum = 0.0
        for (i in 0 until n / 2) sum += ac[i]
        val mean = (sum / (n / 2)).toFloat()
        while (lag < end && ac[lag] > mean) lag++
        if (lag >= end) return result
        val peak = (lag until end).maxOf { ac[it] }
        var threshold = ac[0] * 0.01f
        while (lag < end && result.size < 16) {
            if (ac[lag] < peak * 0.5f) { lag++; continue }
            var span = 1
            while (span < 8 && ac[lag] > max(ac[lag - span], ac[lag + span])) span++
            if (span == 8) {
                val curve = ac[lag - 1] - 2 * ac[lag] + ac[lag + 1]
                val offset = if (curve != 0f) 0.5f * (ac[lag - 1] - ac[lag + 1]) / curve else 0f
                val height = ac[lag] - 0.25f * (ac[lag - 1] - ac[lag + 1]) * offset
                if (height > threshold) {
                    val period = lag + offset
                    val weight = min(1f, (period / (n / 6) + 1) * 0.5f)
                    val quality = if (weight < 1) weight * height + (1 - weight) * ac[(2 * period + 0.5f).toInt()] else height
                    result += Candidate(69f + 12 * log2(sampleRate / period / 440), quality / ac[0])
                    threshold = max(threshold, height * 0.5f)
                }
            }
            lag += span
        }
        return result
    }
}
