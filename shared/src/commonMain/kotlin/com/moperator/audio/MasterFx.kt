package com.moperator.audio


object Fx {
    const val TAPE_STOP = 0
    const val REVERSE = 1
    const val HALF_SPEED = 2
    const val LOOP = 3
    const val LOWPASS = 4
    const val ENVELOPE = 5
    const val HIGHPASS = 6
    const val GATE = 7
    const val LOFI_ANALOG = 8
    const val CRUSH = 9
    const val SPECTRAL_GATE = 10
    const val TONAL = 11
    const val DELAY = 12
    const val RISE = 13
    const val FREEZE = 14
    const val PHASER = 15
}

/** Bypass ramps finish at a block boundary, including the final partial ramp. */
internal class FxFade {
    var active = false; private set
    var dry = 1f; private set
    private var increment = 0f
    var processing = false; private set

    fun beginReleaseFrom(dryLevel: Float) {
        active = false
        dry = dryLevel
    }
    fun engage(on: Boolean): Boolean {
        val reset = on && !active && dry == 1f
        active = on
        return reset
    }
    fun begin(count: Int) {
        processing = active || dry < 1f
        increment = (((if (active) 0f else 1f) - dry) / count).coerceIn(-.001f, .001f)
    }
    fun mix(input: Float, wet: Float) = dry * input + (1f - dry) * wet
    fun advance() { dry += increment }
    fun end() {
        val target = if (active) 0f else 1f
        if (kotlin.math.abs(dry - target) < .00001f) dry = target
    }
}

/** Four-pole ladder, with RMS-driven cutoff and level-dependent output gain. */
internal class ResonantLowPass(private val envelopeAmount: Float) {
    private val history = FloatArray(5)
    private val fade = FxFade()
    private var position = 1f
    private var envelope = 0f
    private var p = .99792f
    private var resonance = 0f
    private var drive = 0f

    // A normal re-attack clears the delay line, but retains the control values.
    // Copy only those values. An export must never share running DSP buffers.
    data class Memory(val position: Float, val envelope: Float, val drive: Float)
    val settled get() = !fade.active && fade.dry == 1f
    fun releasedMemory(): Memory {
        if (settled) return Memory(position, envelope, drive)
        // If callbacks were suspended at STOP, finish only this filter on a
        // private copy. The live release and the song clock stay untouched.
        val tail = ResonantLowPass(envelopeAmount)
        tail.restore(Memory(position, envelope, drive))
        history.copyInto(tail.history)
        tail.fade.beginReleaseFrom(fade.dry)
        val silence = FloatArray(32)
        while (!tail.settled) {
            silence.fill(0f)
            tail.processBlock(silence, silence.size)
        }
        return Memory(tail.position, tail.envelope, tail.drive)
    }
    fun restore(memory: Memory) {
        fade.beginReleaseFrom(1f)
        position = memory.position
        envelope = memory.envelope
        drive = memory.drive
    }

    fun engage(on: Boolean) {
        if (fade.engage(on)) history.fill(0f)
    }

    fun processBlock(data: FloatArray, count: Int) {
        fade.begin(count)
        if (!fade.processing) return
        var power = 0f
        for (i in 0 until count) power += data[i] * data[i]
        val rms = kotlin.math.sqrt(power / count)
        envelope += (rms - envelope) * (count.toFloat() / SR) / if (rms > envelope) .14f else .02f
        val target = if (fade.active) minOf(1f, kotlin.math.sqrt(440f / SR) +
            envelopeAmount * (kotlin.math.sqrt(envelope + .0001f) - .01f)) else 1f
        val slew = count * 10f / SR
        position += (target - position).coerceIn(-slew, slew)
        val f = .99f * position * position
        val c = 1f - f
        p = f + .8f * f * c
        resonance = if (fade.active) .92f * (1f + .5f * c * (f + 5.6f * c * c)) else 0f
        for (sample in 0 until count) {
            val x = data[sample]
            val feedback = resonance * history[4]
            val input = x * (if (fade.active) 1.92f else 1f) - feedback / (1f + 2f * kotlin.math.abs(feedback))
            var previous = history[0]
            history[0] = input
            for (i in 1..4) {
                val old = history[i]
                history[i] = p * (history[i - 1] + previous) - (2f * p - 1f) * old
                previous = old
            }
            val wet = history[4]
            drive += .0005f * (kotlin.math.abs(wet) - drive)
            data[sample] = fade.mix(x, wet / (.2501f / .6f + .75f / .6f * drive))
            fade.advance()
        }
        fade.end()
    }
}

/** Effects that process each channel independently; paired by [MasterFx]. */
internal class MonoFx {
    private var activeMask = 0
    private fun on(fx: Int) = activeMask and (1 shl fx) != 0
    private val highpass = TrackFx()
    private val crush = BitReducer()
    private val fades = Array(16) { FxFade() }
    private val lowpass = ResonantLowPass(.03f)
    private val envelope = ResonantLowPass(.6f)
    data class Filters(val lowpass: ResonantLowPass.Memory, val envelope: ResonantLowPass.Memory)
    val filtersSettled get() = lowpass.settled && envelope.settled
    fun filters() = Filters(lowpass.releasedMemory(), envelope.releasedMemory())
    fun restore(filters: Filters) {
        lowpass.restore(filters.lowpass)
        envelope.restore(filters.envelope)
    }

    private var gate = 1f
    private val sGate = SpectralGate()
    private val tonal = SpectralTonal()

    private val frz = FreezeFx()
    private val smear = SpectralDelay()
    fun engage(n: Int, stepSamples: Double) = engageMask(if (n < 0) 0 else 1 shl n, stepSamples)

    fun engageMask(mask: Int, stepSamples: Double) {
        activeMask = mask
        lowpass.engage(on(Fx.LOWPASS))
        envelope.engage(on(Fx.ENVELOPE))
        for (fx in fades.indices) if (fades[fx].engage(on(fx))) when (fx) {
            Fx.HIGHPASS -> highpass.reset()
            Fx.GATE -> gate = 1f
            Fx.CRUSH -> crush.reset()
            Fx.FREEZE -> frz.reset()
            Fx.RISE -> smear.reset()
            Fx.SPECTRAL_GATE -> sGate.reset()
            Fx.TONAL -> tonal.reset()
        }
    }

    fun endBlock() { fades.forEach { it.end() } }

    fun filterBlock(data: FloatArray, count: Int) {
        fades.forEach { it.begin(count) }
        if (fades[Fx.HIGHPASS].processing) highpass.beginBlock(count, .8f)
        lowpass.processBlock(data, count)
        envelope.processBlock(data, count)
    }

    /** Speed and note repeats are handled by the sample sequencer before this bus. */
    fun beforeAnalog(x: Float, pos: Double): Float {
        var y = x

        if (fades[Fx.HIGHPASS].processing) {
            y = fades[Fx.HIGHPASS].mix(y, highpass.process(y))
            fades[Fx.HIGHPASS].advance()
        }
        if (fades[Fx.GATE].processing) {
            val phase = (pos + .05) % 1.0
            val target = if (phase < .6) 1.4f else .1f
            gate += (target - gate) * .01f
            y = fades[Fx.GATE].mix(y, gate * y)
            fades[Fx.GATE].advance()
        }
        return y
    }

    fun beforeDelay(x: Float): Float {
        var y = x
        if (fades[Fx.CRUSH].processing) {
            y = fades[Fx.CRUSH].mix(y, crush.process(y))
            fades[Fx.CRUSH].advance()
        }
        if (fades[Fx.SPECTRAL_GATE].processing) {
            y = fades[Fx.SPECTRAL_GATE].mix(y, sGate.process(y))
            fades[Fx.SPECTRAL_GATE].advance()
        }
        if (fades[Fx.TONAL].processing) {
            y = fades[Fx.TONAL].mix(y, tonal.process(y))
            fades[Fx.TONAL].advance()
        }
        return y
    }

    fun beforePhaser(x: Float): Float {
        var y = x
        if (fades[Fx.RISE].processing) {
            y = fades[Fx.RISE].mix(y, smear.process(y))
            fades[Fx.RISE].advance()
        }
        if (fades[Fx.FREEZE].processing) {
            val fw = frz.process(y)
            y = fades[Fx.FREEZE].mix(y, fw)
            fades[Fx.FREEZE].advance()
        }
        return y
    }
}


/** Fractional sample-and-hold at 3333 Hz followed by six-bit amplitude quantization. */
private class BitReducer {
    private var remaining = 0f
    private var previous = 0f
    private var last = 0f
    private var held = 0f

    fun reset() { remaining = 0f }

    fun process(x: Float): Float {
        if (remaining < 1f) {
            val sampled = previous * (1f - remaining) + last * remaining
            held = kotlin.math.floor(sampled * 64f + .5f) / 64f
            remaining += SR / 3333f
        }
        previous = last
        last = x
        remaining -= 1f
        return held
    }
}
