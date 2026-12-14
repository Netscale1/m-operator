package com.moperator.audio

import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

private val METAL = floatArrayOf(205.3f, 304.4f, 369.6f, 522.7f, 540f, 800f)
private val ARP = floatArrayOf(1f, 1.4983f, 2f, 2.9966f)
private val MINOR_THIRD = 2f.pow(3f / 12f)
private val FIFTH = 2f.pow(7f / 12f)

/** One monophonic synth voice. Each of the 16 sound slots owns exactly one. */
class Voice(private val type: Int) {
    var active = false
        private set

    private val def = Sounds.all[type]
    private val rng = Rng(type * 7919 + 17)
    private val svf = Svf()

    private var t = 0
    private var a = 0.5f
    private var b = 0.5f
    private var f0 = 110f
    private var env = 0f
    private var envCoef = 0f
    private var fenv = 0f
    private var fenvCoef = 0f
    private var p0 = 0f
    private var p1 = 0f
    private var p2 = 0f
    private val metal = FloatArray(6)

    // Karplus-Strong string for PLUCK.
    private val ks = FloatArray(SR / 20 + 2)
    private var ksLen = 2
    private var ksPos = 0
    private var ksDamp = 0.995f

    fun trigger(pa: Float, pb: Float) {
        a = pa
        b = pb
        t = 0
        env = 1f
        fenv = 1f
        active = true
        if (!def.melodic) {
            p0 = 0f; p1 = 0f; p2 = 0f
        }
        if (def.melodic) f0 = Sounds.freq(def.baseMidi, a)
        when (type) {
            0 -> envCoef = decayCoef(lerp(0.15f, 0.9f, b))
            1 -> { envCoef = decayCoef(lerp(0.08f, 0.35f, b)); fenvCoef = decayCoef(0.12f) }
            2 -> envCoef = decayCoef(lerp(0.02f, 0.12f, b))
            3 -> envCoef = decayCoef(lerp(0.15f, 0.7f, b))
            5 -> envCoef = decayCoef(lerp(0.1f, 0.6f, b))
            6 -> envCoef = decayCoef(lerp(0.05f, 0.4f, b))
            7 -> envCoef = decayCoef(0.25f)
            8 -> { envCoef = decayCoef(0.45f); fenvCoef = decayCoef(0.18f) }
            9 -> { envCoef = decayCoef(0.35f); fenvCoef = decayCoef(0.15f) }
            10 -> {
                envCoef = decayCoef(1.6f)
                ksLen = (SR / f0).toInt().coerceIn(2, ks.size - 1)
                for (i in 0 until ksLen) ks[i] = rng.next()
                ksPos = 0
                ksDamp = lerp(0.985f, 0.9995f, 1f - b)
            }
            11 -> { envCoef = decayCoef(0.7f); p2 = 0f }
            12 -> { envCoef = decayCoef(0.6f); fenvCoef = decayCoef(0.25f) }
            13 -> { envCoef = decayCoef(1.4f); fenvCoef = decayCoef(0.35f) }
            14 -> envCoef = decayCoef(0.15f)
            15 -> envCoef = decayCoef(0.45f)
        }
    }

    fun render(): Float {
        val attack = min(1f, t / 96f)
        val out = when (type) {
            0 -> kick()
            1 -> snare()
            2, 3 -> hat()
            4 -> clap()
            5 -> tom()
            6 -> cowbell()
            7 -> zap()
            8 -> bass() * attack
            9 -> acid() * attack
            10 -> pluck()
            11 -> lead() * attack
            12 -> chord() * attack
            13 -> bell() * attack
            14 -> sweep()
            else -> blip() * attack
        }
        t++
        if (env < 0.0003f && t > 256) active = false
        return out
    }

    private fun phase(p: Float, f: Float): Float {
        var n = p + f / SR
        if (n >= 1f) n -= 1f
        return n
    }

    private fun kick(): Float {
        val base = lerp(38f, 75f, a)
        p0 = phase(p0, base * (1f + 3.5f * exp(-t / (0.028f * SR))))
        env *= envCoef
        var s = sin(TWO_PI * p0) * env
        if (t < 48) s += rng.next() * 0.3f * (1f - t / 48f)
        return tanh(s * 1.6f) * 0.9f
    }

    private fun snare(): Float {
        p0 = phase(p0, lerp(150f, 260f, a) * (1f + 0.5f * exp(-t / (0.01f * SR))))
        fenv *= fenvCoef
        env *= envCoef
        val n = rng.next()
        svf.process(n, 1800f, 0.2f)
        return sin(TWO_PI * p0) * fenv * 0.6f + (svf.hp * 0.6f + n * 0.15f) * env
    }

    private fun hat(): Float {
        val scale = lerp(0.8f, 1.4f, a)
        var m = 0f
        for (i in 0 until 6) {
            metal[i] = phase(metal[i], METAL[i] * scale)
            m += if (metal[i] < 0.5f) 1f else -1f
        }
        svf.process(m * 0.12f + rng.next() * 0.5f, lerp(6000f, 10000f, a), 0.3f)
        env *= envCoef
        return svf.hp * env * 0.55f
    }

    private fun clap(): Float {
        val ts = t.toFloat() / SR
        val burst = if (ts < 0.03f) exp(-(ts % 0.01f) / 0.0025f) else 0f
        val tail = if (ts >= 0.02f) exp(-(ts - 0.02f) / lerp(0.08f, 0.4f, b)) else 0f
        env = maxOf(burst, tail * 0.8f)
        svf.process(rng.next(), lerp(900f, 1800f, a), 0.5f)
        return svf.bp * env * 1.4f
    }

    private fun tom(): Float {
        p0 = phase(p0, lerp(70f, 220f, a) * (1f + 0.6f * exp(-t / (0.05f * SR))))
        env *= envCoef
        return tanh((sin(TWO_PI * p0) * 0.9f + rng.next() * 0.04f) * env * 1.3f)
    }

    private fun cowbell(): Float {
        val sc = lerp(0.6f, 1.4f, a)
        p0 = phase(p0, 587f * sc)
        p1 = phase(p1, 845f * sc)
        val sq = (if (p0 < 0.5f) 1f else -1f) + (if (p1 < 0.5f) 1f else -1f)
        svf.process(sq * 0.4f, 2640f * sc, 0.6f)
        env *= envCoef
        return svf.bp * env * 0.9f
    }

    private fun zap(): Float {
        val f = 50f + lerp(600f, 4000f, a) * exp(-t / (lerp(0.008f, 0.08f, b) * SR))
        p0 = phase(p0, f)
        env *= envCoef
        return sin(TWO_PI * p0) * env * 0.6f
    }

    private fun bass(): Float {
        p0 = phase(p0, f0)
        p1 = phase(p1, f0)
        fenv *= fenvCoef
        val cut = 80f + lerp(150f, 2500f, b) * (0.25f + 0.75f * fenv)
        svf.process((2f * p0 - 1f) * 0.6f + sin(TWO_PI * p1) * 0.5f, cut, 0.3f)
        env *= envCoef
        return tanh(svf.lp * 1.4f) * env * 0.8f
    }

    private fun acid(): Float {
        p0 = phase(p0, f0)
        fenv *= fenvCoef
        val cut = 120f + lerp(400f, 5000f, b) * fenv * fenv
        svf.process(2f * p0 - 1f, cut, 0.88f)
        env *= envCoef
        return tanh(svf.lp * 2.5f) * 0.45f * env
    }

    private fun pluck(): Float {
        val next = if (ksPos + 1 >= ksLen) 0 else ksPos + 1
        val y = ks[ksPos]
        ks[ksPos] = (ks[ksPos] + ks[next]) * 0.5f * ksDamp
        ksPos = next
        env *= envCoef
        return y * 0.7f * env
    }

    private fun lead(): Float {
        p2 = phase(p2, 5.5f)
        val vib = if (t > 0.15f * SR) sin(TWO_PI * p2) * 0.006f else 0f
        p0 = phase(p0, f0 * (1f + vib))
        val sq = if (p0 < lerp(0.1f, 0.5f, b)) 1f else -1f
        svf.process(sq, 3200f, 0.2f)
        env *= envCoef
        return svf.lp * env * 0.32f
    }

    private fun chord(): Float {
        p0 = phase(p0, f0)
        p1 = phase(p1, f0 * MINOR_THIRD)
        p2 = phase(p2, f0 * FIFTH)
        fenv *= fenvCoef
        val s = (2f * p0 - 1f) + (2f * p1 - 1f) + (2f * p2 - 1f)
        svf.process(s * 0.33f, lerp(400f, 5000f, b) * (0.3f + 0.7f * fenv), 0.25f)
        env *= envCoef
        return svf.lp * env * 0.6f
    }

    private fun bell(): Float {
        fenv *= fenvCoef
        p1 = phase(p1, f0 * 3.5f)
        p0 = phase(p0, f0)
        val mod = sin(TWO_PI * p1) * lerp(0.5f, 8f, b) * fenv
        env *= envCoef
        return sin(TWO_PI * p0 + mod) * env * 0.35f
    }

    private fun sweep(): Float {
        val len = lerp(1.2f, 0.1f, a) * SR
        val x = min(t / len, 1f)
        val amp = if (t < len) x else { env *= envCoef; env }
        svf.process(rng.next(), 200f * 40f.pow(x), lerp(0.3f, 0.95f, b))
        return svf.bp * amp * 0.6f
    }

    private fun blip(): Float {
        val stepLen = lerp(0.09f, 0.02f, b) * SR
        val k = (t / stepLen).toInt() % 4
        p0 = phase(p0, f0 * ARP[k])
        env *= envCoef
        val sq = if (p0 < 0.5f) env else -env
        return (sq * 4f).roundToInt() / 4f * 0.3f
    }
}
