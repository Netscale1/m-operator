package com.moperator.media

import kotlin.concurrent.Volatile

import com.moperator.audio.SR
import kotlin.math.*

/** Analysis is clip-wide so moving a slice keeps the surrounding acoustic context. */
class AudioFeatures(
    val pitchRate: Float,
    val notes: FloatArray,
    val salience: FloatArray,
    val amplitude: FloatArray,
) {
    var sounds: Array<SoundKind> = emptyArray()
    /** Seconds of the clip before the analysis starts. */
    var soundOffset = 0f
    @Volatile var pitchCenter = Float.NaN
        private set

    init {
        require(pitchRate.isFinite() && pitchRate > 0)
        require(notes.size == salience.size && notes.size == amplitude.size)
    }

    // Keep individual pad decisions until that particular slice is edited.
    fun update(pcm: FloatArray, slices: Array<Slice?>, edited: Slice? = null) {
        for (slice in slices) {
            if (slice == null || slice.end <= slice.start) continue
            if (edited != null && slice !== edited) continue
            if (sounds.isEmpty()) {
                slice.category = Analyzer.classify(pcm, slice.start, slice.end).category
                if (slice.sound?.category != slice.category) slice.sound = null
            } else if (slice.sound == null || slice === edited) {
                val frame = slice.soundFrame(sounds.indices, soundOffset)
                slice.sound = sounds[frame]
                slice.category = sounds[frame].category
            }
        }
        updatePitch(slices)
        slices.forEach { slice -> slice?.resolvedSound?.let { slice.category = it.category } }
    }

    internal fun updatePitch(slices: Array<Slice?>) {
        val scores = FloatArray(slices.size)
        val window = (pitchRate * 0.5f + 0.5f).toInt()
        var weightedPitch = 0.0
        var weight = 0.0
        for ((i, slice) in slices.withIndex()) {
            if (slice == null || slice.end <= slice.start) continue
            val start = ((slice.start - soundOffset * SR) * (pitchRate / SR) + 0.5f).toInt().coerceAtLeast(0)
            val end = minOf(notes.size, start + window, ((slice.end - soundOffset * SR) * (pitchRate / SR)).toInt())
            var total = 1e-10
            var voiced = 0.0
            var sum = 0.0
            var squares = 0.0
            for (f in start until end) {
                val weight = sqrt(max(0f, amplitude[f])) * (1f - (f - start).toFloat() / (window + 1))
                total += weight
                if (notes[f] > 0) {
                    val w = weight * salience[f].coerceAtLeast(0f)
                    voiced += w
                    sum += w * notes[f]
                    squares += w * notes[f] * notes[f]
                }
            }
            val mean = sum / (voiced + 1e-10)
            val variance = max(0.0, squares / (voiced + 1e-10) - mean * mean)
            scores[i] = (voiced / (total * (variance + 1))).toFloat()
            slice.midi = if (mean > 0) mean.toFloat() else Float.NaN
            weightedPitch += scores[i] * mean
            weight += scores[i]
        }
        pitchCenter = if (weight > 0) (weightedPitch / weight).toFloat() else Float.NaN
        val threshold = max(0.05f, (scores.maxOrNull() ?: 0f) * 0.2f)
        slices.forEachIndexed { i, slice -> slice?.pitched = scores[i] > threshold }
        if (slices.none { it?.pitched == true }) slices.firstOrNull { it != null && it.length > 0 }?.pitched = true
    }
}

// Slice coordinates always use the playback clock, including high-rate sources.
internal fun Slice.soundFrame(frames: IntRange, offset: Float = 0f): Int {
    val time = (start + minOf(length * 0.5f, SR * 0.5f)) / SR - offset
    return frames.minBy { abs(time - (it * 7800 + 3900) / 16000f) }
}
