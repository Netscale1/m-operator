package com.moperator.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tan

const val SR = 48000
const val TWO_PI = (2.0 * PI).toFloat()

fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Per-sample multiplier that decays to -60 dB in [seconds]. */
fun decayCoef(seconds: Float) = exp(-6.9f / (seconds * SR))

class Rng(seed: Int) {
    private var s = if (seed == 0) 0x1234567 else seed

    /** White noise in [-1, 1]. */
    fun next(): Float {
        s = s xor (s shl 13)
        s = s xor (s ushr 17)
        s = s xor (s shl 5)
        return s * 4.656613e-10f
    }
}

/** Topology-preserving state variable filter (Zavalishin). */
class Svf {
    private var ic1 = 0f
    private var ic2 = 0f
    var lp = 0f; private set
    var bp = 0f; private set
    var hp = 0f; private set

    /** [res] 0..1, where 1 is close to self-oscillation. */
    fun process(x: Float, cutoff: Float, res: Float) {
        val fc = cutoff.coerceIn(20f, SR * 0.45f)
        val g = tan(PI * fc / SR).toFloat()
        val k = 2f - 2f * res.coerceIn(0f, 0.98f)
        val a1 = 1f / (1f + g * (g + k))
        val a2 = g * a1
        val a3 = g * a2
        val v3 = x - ic2
        val v1 = a1 * ic1 + a2 * v3
        val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = 2f * v1 - ic1
        ic2 = 2f * v2 - ic2
        lp = v2
        bp = v1
        hp = x - k * v1 - v2
    }
}

/** RBJ bandpass biquad, transposed direct form II. */
class Biquad {
    private var b0 = 1f
    private var b1 = 0f
    private var b2 = 0f
    private var a1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f

    fun bandpass(f: Float, q: Float, gain: Float) = set(f, q) { _, a -> floatArrayOf(gain * a, 0f, -gain * a) }

    private inline fun set(f: Float, q: Float, b: (Float, Float) -> FloatArray) {
        val w = TWO_PI * f / SR
        val al = kotlin.math.sin(w) / (2 * q)
        val c = kotlin.math.cos(w)
        val a0 = 1 + al
        val bb = b(c, al)
        b0 = bb[0] / a0; b1 = bb[1] / a0; b2 = bb[2] / a0
        a1 = -2 * c / a0; a2 = (1 - al) / a0
    }

    fun reset() { z1 = 0f; z2 = 0f }

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

/** Stereo-linked peak control after the FX chain. */
class OutputLimiter {
    private var envelope = 0f
    var left = 0f; private set
    var right = 0f; private set

    fun process(l: Float, r: Float) {
        val peak = maxOf(kotlin.math.abs(l), kotlin.math.abs(r))
        val speed = 1f / (1f + SR * .15f) + if (peak > envelope) 1f / (1f + SR * .002f) else 0f
        envelope += speed * (peak - envelope)
        val gain = (1f + envelope) / (1f + envelope * (1f + envelope))
        left = (l * gain).coerceIn(-.999f, .999f)
        right = (r * gain).coerceIn(-.999f, .999f)
    }
}

/** In-place radix-2 complex FFT of size [n] (a power of two). */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val wr = cosT[k * step]
                    val wi = if (inverse) sinT[k * step] else -sinT[k * step]
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}

/** Shared overlap-add transform for the spectral gate, resonator and frequency-dependent delay. */
abstract class SpectralEffect(private val n: Int) {
    protected val half = n / 2
    private val hop = n / 4
    private val fft = Fft(n)
    private val window = FloatArray(n) { (.5 - .5 * cos(2 * PI * (it + .5) / n)).toFloat() }
    private val windowSum = window.sum()
    private val synthesisGain = hop * windowSum / window.sumOf { (it * it).toDouble() }.toFloat()
    private val input = FloatArray(n)
    private val output = FloatArray(n)
    private val queue = FloatArray(hop)
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private var position = 0
    private var queued = 0

    open fun reset() {
        input.fill(0f); output.fill(0f); queue.fill(0f)
        position = 0; queued = 0
    }

    fun process(x: Float): Float {
        input[position] = x
        position = (position + 1) % n
        val y = queue[queued]
        if (++queued == hop) {
            queued = 0
            for (i in 0 until n) { re[i] = input[(position + i) % n] * window[i] / windowSum; im[i] = 0f }
            fft.transform(re, im, false)
            transform(re, im)
            for (k in 1 until half) { re[n - k] = re[k]; im[n - k] = -im[k] }
            im[0] = 0f; im[half] = 0f
            fft.transform(re, im, true)
            output.copyInto(output, 0, hop, n)
            output.fill(0f, n - hop, n)
            for (i in 0 until n) output[i] += re[i] * window[i] * synthesisGain
            output.copyInto(queue, 0, 0, hop)
        }
        return y
    }

    protected abstract fun transform(re: FloatArray, im: FloatArray)
}

/** Smooth spectral contrast against a forward/backward estimate of the noise floor. */
class SpectralGate : SpectralEffect(512) {
    private val power = FloatArray(half + 1)
    private val background = FloatArray(half + 1)
    override fun transform(re: FloatArray, im: FloatArray) {
        var level = 0f
        for (k in power.indices) {
            power[k] = re[k] * re[k] + im[k] * im[k]
            level += (power[k] - level) / (k + 10f)
            background[k] = level
        }
        for (k in half downTo 0) {
            level += (background[k] - level) / (k + 10f)
            background[k] = level
        }
        for (k in 0 until half) {
            val ratio = power[k] / (background[k] + 1e-20f)
            val contrast = ratio * ratio
            val gain = contrast / (contrast + .66f)
            re[k] *= gain; im[k] *= gain
        }
        re[half] = 0f
    }
}

/** A complex resonator follows the inter-frame correlation of each frequency bin. */
class SpectralTonal : SpectralEffect(1024) {
    private val previousR = FloatArray(half)
    private val previousI = FloatArray(half)
    private val correlationR = FloatArray(half)
    private val correlationI = FloatArray(half)
    private val power = FloatArray(half)
    private val outputR = FloatArray(half)
    private val outputI = FloatArray(half)
    private val decay = FloatArray(half) { .5f / (it * .004f + 1.05f) + .5f }

    override fun reset() {
        super.reset()
        for (state in arrayOf(previousR, previousI, correlationR, correlationI, power, outputR, outputI)) state.fill(0f)
    }

    override fun transform(re: FloatArray, im: FloatArray) {
        for (k in 1 until half) {
            val r = re[k]; val i = im[k]
            val cr = decay[k] * correlationR[k] + previousR[k] * r + previousI[k] * i
            val ci = decay[k] * correlationI[k] + previousR[k] * i - previousI[k] * r
            val p = decay[k] * power[k] + r * r + i * i
            val magnitude = kotlin.math.sqrt(cr * cr + ci * ci)
            val gain = minOf(.95f * p, magnitude) / (p * magnitude + 1e-30f)
            val outR = gain * (cr * outputR[k] - ci * outputI[k]) + .2f * r
            val outI = gain * (cr * outputI[k] + ci * outputR[k]) + .2f * i
            previousR[k] = r; previousI[k] = i
            correlationR[k] = cr; correlationI[k] = ci; power[k] = p
            outputR[k] = outR; outputI[k] = outI
            re[k] = outR; im[k] = outI
        }
        re[0] = 0f; re[half] = 0f
    }
}

class SpectralDelay : SpectralEffect(512) {
    private val frames = 96
    private val real = Array(frames) { FloatArray(half) }
    private val imaginary = Array(frames) { FloatArray(half) }
    private val delay = IntArray(half) { it * (frames - 2) / half }
    private var frame = 0

    override fun reset() {
        super.reset()
        for (row in real) row.fill(0f)
        for (row in imaginary) row.fill(0f)
        frame = 0
    }

    override fun transform(re: FloatArray, im: FloatArray) {
        for (k in 0 until half) {
            real[frame][k] = re[k]; imaginary[frame][k] = im[k]
            val source = (frame - delay[k] + frames) % frames
            re[k] = real[source][k]; im[k] = imaginary[source][k]
        }
        frame = (frame + 1) % frames
    }
}

class FreezeFx {
    private val n = 1024
    private val h = 256
    private val half = n / 2
    private val frames = 96
    private val fft = Fft(n)
    private val anaWin = FloatArray(n)
    private val synWin = FloatArray(n)
    private val inRing = FloatArray(n)
    private var inPos = 0
    private val acc = FloatArray(n)
    private val outQ = FloatArray(h)
    private var op = 0
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val magH = Array(frames) { FloatArray(half) }
    private val phH = Array(frames) { FloatArray(half) }
    private val synPh = FloatArray(half)
    var writeFrame = 0
        private set
    private var heard = 0f
    /** The held sound is complete; what comes in from now on is no longer part of it. */
    val caught get() = writeFrame > HELD_FRAMES

    init {
        var sumW = 0f
        var sumW2 = 0f
        val w = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * (it + 0.5) / n)).toFloat() }
        for (v in w) { sumW += v; sumW2 += v * v }
        for (i in 0 until n) {
            anaWin[i] = w[i] / sumW
            synWin[i] = w[i] * h * sumW / (n * sumW2)
        }
    }

    /** Called when the effect comes in from full bypass: the recording starts again from here. */
    fun reset() {
        inRing.fill(0f); inPos = 0
        acc.fill(0f); outQ.fill(0f); op = 0
        synPh.fill(0f)
        writeFrame = 0
        heard = 0f
    }

    fun process(x: Float): Float {
        inRing[inPos] = x
        inPos = (inPos + 1) % n
        val y = outQ[op]
        if (++op == h) { op = 0; hop() }
        return y
    }

    private fun hop() {
        // analysis, the windowed frame rotated by half a frame (centred on time zero)
        for (i in 0 until n) {
            re[(i + half) % n] = inRing[(inPos + i) % n] * anaWin[i]
            im[i] = 0f
        }
        fft.transform(re, im, false)
        var peak = 0f
        for (v in inRing) peak = maxOf(peak, kotlin.math.abs(v))
        // The held sound comes from the first frames. If they were a rest, or effects that had not
        // started to answer yet, holding them would silence everything: take the next sound instead.
        if (writeFrame > HELD_FRAMES && heard < AUDIBLE && peak >= AUDIBLE) { writeFrame = 0; heard = 0f }
        if (writeFrame <= HELD_FRAMES) heard = maxOf(heard, peak)
        val wf = writeFrame
        var recorded = false
        if (wf < frames) {
            val m = magH[wf]
            val p = phH[wf]
            for (k in 0 until half) {
                m[k] = kotlin.math.sqrt(re[k] * re[k] + im[k] * im[k])
                p[k] = fastPhase(re[k], im[k])
            }
            recorded = true
        }
        val rf = readFrame(wf)
        if (rf == wf.toFloat()) {
            for (k in 1 until half) synPh[k] = phH[wf][k]
        } else {
            val a = rf.toInt()
            val b = a + 1
            val f = rf - a
            // DC and Nyquist are cleared
            re[0] = 0f; im[0] = 0f; re[half] = 0f; im[half] = 0f
            for (k in 1 until half) {
                val mag = (1f - f) * magH[a][k] + f * magH[b][k]
                var ph = synPh[k] + (phH[b][k] - phH[a][k]) + k * 0.001f * randomSigned()
                ph -= kotlin.math.floor(ph)
                synPh[k] = ph
                val t = ph - 0.5f
                val t2 = t * t
                val q = 1f - 4f * t2
                re[k] = mag * (1f - q * q * (0.86f * q + 1.14f))
                im[k] = mag * ph * t * (ph - 1f) * (24.7478f - 53.15193f * t2)
                re[n - k] = re[k]; im[n - k] = -im[k]
            }
        }
        fft.transform(re, im, true)
        acc.copyInto(acc, 0, h, n)
        acc.fill(0f, n - h, n)

        for (i in 0 until n) acc[i] += re[(i + half) % n] * n * synWin[i]
        acc.copyInto(outQ, 0, 0, h)
        if (recorded) writeFrame++
    }

    companion object {
        /** The last frame that [readFrame] can reach, and the level below which a frame counts as a rest. */
        private const val HELD_FRAMES = 21
        private const val AUDIBLE = .003f

        /** The read position for a given number of recorded frames: straight through 4, then slowing towards ~20.4. */
        fun readFrame(writeFrame: Int): Float {
            val w = writeFrame.toFloat()
            if (w < 4f) return w
            val t = w - 4f
            return 4f + 20f * t / (20f + t)
        }

        fun fastPhase(re: Float, im: Float): Float {
            val a = (if (re > 0f) 1f else 0f) - 0.5f
            val b = 1f - (if (im < 0f) 1f else 0f) * 2f
            val u = -(re / (kotlin.math.abs(re) + kotlin.math.abs(im) + 1e-35f) - a) * b
            return ((0.31f - u * 0.24f * u) * u + 0.5f) - b * 0.25f * (a + 1f)
        }

        private var rng = 123456
        private val RNG_SCALE = Float.fromBits(0x2fffffd2)

        /** 32-bit LCG, about -1..1. */
        fun randomSigned(): Float {
            rng = rng * 1664525 + 1013904223
            return rng.toFloat() * RNG_SCALE
        }
    }
}
