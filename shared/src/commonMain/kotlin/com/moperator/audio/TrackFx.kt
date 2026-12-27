package com.moperator.audio

import kotlin.math.abs
import kotlin.math.roundToInt

/** XY touches use 15 bits per axis; the high marker distinguishes older byte-packed automation. */
fun xyPack(x: Float, y: Float) = (1 shl 30) or
    ((x.coerceIn(0f, 1f) * 32767).roundToInt() shl 15) or (y.coerceIn(0f, 1f) * 32767).roundToInt()

fun xyX(v: Int) = if (v and (1 shl 30) != 0) ((v ushr 15) and 32767) / 32767f else ((v ushr 8) and 255) / 255f
fun xyY(v: Int) = if (v and (1 shl 30) != 0) (v and 32767) / 32767f else (v and 255) / 255f

/** Horizontal pitch bend: a quadratic curve from -12 to +12 semitones, centred on zero. */
fun xyPitch(v: Int): Float {
    if (v < 0) return 0f
    val d = xyX(v) - .5f
    return 48f * d * abs(d)
}

/** Vertical filter position: low pass below the centre, high pass above it. */
fun xyFilter(v: Int) = if (v < 0) .5f else xyY(v)

/** Four-pole resonant ladder with a continuous low-pass / dry / high-pass transition. */
class TrackFx {
    private val history = FloatArray(5)
    private var position = 0f

    private var p = 0f
    private var pole = 0f
    private var resonance = 0f
    private var pStep = 0f
    private var poleStep = 0f
    private var resonanceStep = 0f
    private var dryGain = 1f
    private var wetGain = 0f

    // With the filter centred the sound passes unchanged. The latest input is enough to refill the ladder,
    // which forgets older samples there, when a finger moves the filter again.
    private var bypass = false
    private val recent = FloatArray(32)
    private var recentAt = 0

    fun reset() {
        bypass = false
        history.fill(0f); position = 0f
        p = 0f; pole = 0f; resonance = 0f
    }

    internal fun copyTo(other: TrackFx) {
        history.copyInto(other.history)
        other.position = position
        other.p = p; other.pole = pole; other.resonance = resonance
        other.pStep = pStep; other.poleStep = poleStep; other.resonanceStep = resonanceStep
        other.dryGain = dryGain; other.wetGain = wetGain
        other.bypass = bypass; other.recentAt = recentAt
        recent.copyInto(other.recent)
    }

    fun process(x: Float, xy: Int): Float {
        if (bypass) refill()
        coefficients(1, xyFilter(xy), interpolate = false)
        return process(x)
    }

    /** Fixed punch-in filters ramp coefficients from the previous block, including after reset. */
    fun beginBlock(count: Int, target: Float) {
        if (target == .5f && position == .5f) {
            if (!bypass) recent.fill(0f)
            bypass = true
            return
        }
        if (bypass) refill()
        coefficients(count, target, interpolate = true)
    }

    private fun refill() {
        bypass = false
        history.fill(0f)
        coefficients(1, .5f, interpolate = false)
        for (i in recent.indices) process(recent[(recentAt + i) % recent.size])
    }

    private fun coefficients(count: Int, target: Float, interpolate: Boolean) {
        val slew = count / 4000f
        position += (target - position).coerceIn(-slew, slew)
        val transition = ((position - .45f) / .1f).coerceIn(0f, 1f)
        val cutoff = when {
            position < .45f -> position / .45f
            position > .55f -> (position - .55f) / .45f
            else -> 1f - transition * transition
        } * .95f
        val f = .005f + cutoff * cutoff * cutoff
        val complement = 1f - f
        val nextP = f + .8f * f * complement
        val nextPole = 2f * nextP - 1f
        val nextResonance = abs(transition - .5f) *
            (complement * .5f * ((1f - complement) + complement * 5.6f * complement) + 1f)
        if (!interpolate) { p = nextP; pole = nextPole; resonance = nextResonance }
        pStep = (nextP - p) / count
        poleStep = (nextPole - pole) / count
        resonanceStep = (nextResonance - resonance) / count
        dryGain = (2f * transition).coerceAtMost(1f)
        wetGain = 1f - 2f * transition
    }

    fun process(x: Float): Float {
        if (bypass) {
            recent[recentAt] = x
            recentAt = (recentAt + 1) % recent.size
            return x
        }
        val input = x - resonance * (history[4] / (1f + 4f * abs(history[4])))
        var previous = history[0]
        history[0] = input
        for (i in 1..4) {
            val old = history[i]
            history[i] = p * (history[i - 1] + previous) - pole * old
            previous = old
        }
        val output = input * dryGain + history[4] * wetGain
        p += pStep; pole += poleStep; resonance += resonanceStep
        return output
    }
}
