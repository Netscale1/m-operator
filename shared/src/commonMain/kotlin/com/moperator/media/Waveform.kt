package com.moperator.media

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max

/** Channel peaks retained before the playback downmix, with a multiresolution display pyramid. */
class Waveform(val frames: Int, val peaks: FloatArray) {
    private val levels = buildList {
        add(peaks)
        while (last().size > 8) {
            val previous = last()
            add(FloatArray((previous.size + 1) / 2) { i ->
                // The display repeats the middle bin for an unpaired tail.
                if (i * 2 + 1 < previous.size) max(previous[i * 2], previous[i * 2 + 1])
                else previous[previous.size / 2]
            })
        }
    }

    fun bars(low: Float, high: Float): FloatArray {
        val step = frames * (high - low) / 360
        val position = log2((step / 32).coerceAtLeast(Float.MIN_VALUE)) + .9f
        val level = position.toInt().coerceIn(0, (levels.size - 2).coerceAtLeast(0))
        val blend = (position - level).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val block = (32L shl level).toFloat()
        fun lookup(values: FloatArray, at: Float): Float {
            if (at < 0 || at >= values.lastIndex || !at.isFinite()) return 0f
            val index = at.toInt()
            return values[index] + (values[index + 1] - values[index]) * (at - index)
        }
        return FloatArray(360) { i ->
            val at = (low * frames + i * step) / block
            val fine = lookup(levels[level], at - .5f)
            val coarse = levels.getOrNull(level + 1)?.let { lookup(it, at * .5f - .5f) } ?: fine
            fine + (coarse - fine) * blend
        }
    }

    companion object {
        fun fromPcm(pcm: FloatArray, frames: Int = pcm.size, channels: Int = 1, lead: Int = 0, gain: Float = 1f): Waveform {
            val peaks = FloatArray(frames / 32 + 1)
            for (frame in 0 until frames) for (channel in 0 until channels) {
                val sample = abs(pcm.getOrElse((frame + lead) * channels + channel) { 0f }) * gain
                peaks[frame / 32] = max(peaks[frame / 32], sample)
            }
            return Waveform(frames, peaks)
        }
    }
}
