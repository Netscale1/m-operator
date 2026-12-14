package com.moperator.audio

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Stereo master bus. Modulated effects share clocks and feedback across the two channels. */
class MasterFx {
    private val mono = Array(2) { MonoFx() }
    internal val filtersSettled get() = mono[0].filtersSettled && mono[1].filtersSettled
    internal fun filterMemory() = mono.map { it.filters() }
    internal fun restoreFilters(memory: List<MonoFx.Filters>) {
        mono.forEachIndexed { index, channel -> channel.restore(memory[index]) }
    }

    private val echo = StereoDelay()
    private val phaser = StereoPhaser()
    private val analog = AnalogTape()
    private val fades = Array(3) { FxFade() }
    private val leftBlock = FloatArray(32)
    private val rightBlock = FloatArray(32)

    fun engage(n: Int, stepSamples: Double) = engageMask(if (n < 0) 0 else 1 shl n, stepSamples)

    fun engageMask(mask: Int, stepSamples: Double) {
        if (fades[1].engage(mask and (1 shl Fx.DELAY) != 0)) echo.reset()
        if (fades[2].engage(mask and (1 shl Fx.PHASER) != 0)) phaser.reset()
        if (fades[0].engage(mask and (1 shl Fx.LOFI_ANALOG) != 0)) analog.reset()
        mono.forEach { it.engageMask(mask, stepSamples) }
    }

    /** Each envelope measures the same block that its filter processes, including at punch-in. */
    fun processBlock(input: FloatArray, positions: DoubleArray, count: Int, output: FloatArray,
                     stepSamples: Double, swing: Float = 0f, rightInput: FloatArray = input) {
        require(count in 1..32)
        fades.forEach { it.begin(count) }
        if (fades[0].processing) analog.begin(count)
        input.copyInto(leftBlock, endIndex = count)
        rightInput.copyInto(rightBlock, endIndex = count)
        mono[0].filterBlock(leftBlock, count)
        mono[1].filterBlock(rightBlock, count)
        for (sample in 0 until count) {
            var l = mono[0].beforeAnalog(leftBlock[sample], positions[count - 1] + 1.0 / stepSamples)
            var r = mono[1].beforeAnalog(rightBlock[sample], positions[count - 1] + 1.0 / stepSamples)
            for (i in fades.indices) {
                if (fades[i].processing) {
                    when (i) {
                        0 -> analog.process(l, r)
                        1 -> echo.process(l, r, stepSamples, swing)
                        2 -> phaser.process(l, r)
                    }
                    val wl = when (i) { 0 -> analog.left; 1 -> echo.left; else -> phaser.left }
                    val wr = when (i) { 0 -> analog.right; 1 -> echo.right; else -> phaser.right }
                    l = fades[i].mix(l, wl)
                    r = fades[i].mix(r, wr)
                    fades[i].advance()
                }
                if (i == 0) { l = mono[0].beforeDelay(l); r = mono[1].beforeDelay(r) }
                if (i == 1) { l = mono[0].beforePhaser(l); r = mono[1].beforePhaser(r) }
            }

            output[2 * sample] = l
            output[2 * sample + 1] = r
        }
        fades.forEach { it.end() }
        mono.forEach { it.endBlock() }
    }
}

/** Cubic sample history; the reader changes speed smoothly instead of jumping between delays. */
internal class ModulatedLine(size: Int) {
    private val data = FloatArray(size)
    private var write = 0
    private var read = Float.NaN
    private var speed = 1f
    private var acceleration = 0f

    fun reset() { data.fill(0f); write = 0; read = Float.NaN; speed = 1f }
    fun begin(delay: Float, count: Int = 32) {
        val d = delay.coerceIn(3f, data.size - 40f)
        if (read.isNaN()) read = wrap(write - d)
        val distance = wrap(write - read)
        val correction = (distance - d) * .001f
        val target = 1f + correction / (1f + 2f * abs(correction))
        acceleration = ((target - speed) / count).coerceIn(-.0001f, .0001f)
    }
    private fun wrap(p: Float) = p - floor(p / data.size) * data.size
    fun read(): Float {
        if (read > data.size + 1) read -= data.size
        val y = cubic(data, read.toDouble())
        read += speed
        speed += acceleration
        return y
    }
    fun write(x: Float) { data[write] = x; write = (write + 1) % data.size }
}

private fun cubic(data: FloatArray, position: Double): Float {
    val p = position - floor(position / data.size) * data.size
    val i = p.toInt()
    val f = (p - i).toFloat()
    val a = data[(i + data.size - 1) % data.size]
    val b = data[i]
    val c = data[(i + 1) % data.size]
    val d = data[(i + 2) % data.size]
    return b + 0.5f * f * (c - a + f * (2f * a - 5f * b + 4f * c - d + f * (3f * (b - c) + d - a)))
}

internal class StereoDelay {
    private val lines = Array(2) { ModulatedLine(SR) }
    private val filters = Array(2) { Biquad().apply { bandpass(if (it == 0) 600f else 1000f, 0.5f, 1.5f) } }
    private var phase = 0f
    private var sample = 0
    var left = 0f; private set
    var right = 0f; private set
    fun reset() { lines.forEach { it.reset() }; filters.forEach { it.reset() }; sample = 0 }
    fun process(l: Float, r: Float, step: Double, swing: Float) {
        if (sample == 0) {
            phase = (phase + 32f * (.3f / SR)) % 1f
            val base = step * 4 * (0.75 - swing * 0.08333331 / 0.666)
            for (ch in 0..1) {
                val t = phase + (ch - .5f) * .2f
                val wobble = 22.4f * t * (t - .5f) * (t - 1f)
                lines[ch].begin((base + SR * .001f * wobble).toFloat())
            }
        }
        val a = filters[0].process(lines[0].read())
        val b = filters[1].process(lines[1].read())
        lines[0].write(l - 0.4f * a + 0.1f * b)
        lines[1].write(r - 0.4f * b + 0.1f * a)
        left = l + 0.8f * a
        right = r + 0.8f * b
        sample = (sample + 1) % 32
    }
}

internal class StereoPhaser {
    private val history = Array(2) { FloatArray(4096) }
    private val stages = Array(2) { FloatArray(4) }
    private val delay = DoubleArray(2)
    private val coefficient = FloatArray(2)
    private var sharedCoefficient = 0f
    private var position = 0
    private var phase = 0f
    private var mix = 0f
    var left = 0f; private set
    var right = 0f; private set
    fun reset() { stages.forEach { it.fill(0f) } }
    fun process(l: Float, r: Float) {
        if (position % 16 == 0) {
            phase = (phase + 16f / SR * 0.25f) % 1f
            mix = minOf(0.85f, mix + 0.01f)
            for (ch in 0..1) {
                val lag = SR / 2000f * (1f + 0.325f * cos((phase - ch / 18f) * 6.2831855f))
                delay[ch] = floor(lag * 0.5 * 64) / 64
                val target = (2.0 / (lag * 0.5 / 4 + 1) - 1).toFloat().coerceIn(-0.997f, 0.99f)
                sharedCoefficient += (target - sharedCoefficient).coerceIn(-0.002f, 0.002f)
                coefficient[ch] = sharedCoefficient
            }
        }
        left = channel(l, 0)
        right = channel(r, 1)
        position = (position + 1) % history[0].size
    }
    private fun channel(x: Float, ch: Int): Float {
        val wetGain = 0.6f * mix
        history[ch][position] = wetGain * x
        var y = cubic(history[ch], position - delay[ch])
        val g = coefficient[ch]
        for (i in stages[ch].indices) {
            val v = y - g * stages[ch][i]
            y = g * v + stages[ch][i]
            stages[ch][i] = v
        }
        history[ch][position] -= 0.92f * y
        return 0.6f * (1f - wetGain) * x + y
    }
}

internal class AnalogTape {
    private val lines = Array(2) { ModulatedLine(SR / 10) }
    private val wow = FloatArray(2)
    private val color = FloatArray(2)
    private val colorStep = FloatArray(2)
    private val previous = FloatArray(2)
    private val envelope = FloatArray(2)
    private val noise = FloatArray(2)
    private var random = 0
    private val noiseBlock = Array(2) { FloatArray(32) }
    private var sample = 0
    var left = 0f; private set
    var right = 0f; private set
    private fun noise(): Float { random = random * 1664525 + 1013904223; return random * 4.656613e-10f }
    private fun decay(seconds: Float, count: Int): Float { val x = count.toFloat() / SR / seconds; return 1f / (1f + x + x * x * 0.5f) }

    fun reset() {
        lines.forEach { it.reset() }
        sample = 0
    }
    fun begin(count: Int) {
        sample = 0
        val a = decay(0.25f, count)
        val b = decay(0.4f, count)
        for (ch in 0..1) { val n = noise(); wow[ch] = a * wow[ch] + sqrt(1f - a * a) * n * n * n }
        for (ch in 0..1) {
            val d = SR * 0.003f * (wow[0] + (1 - 2 * ch) * 0.2f * wow[1])
            lines[ch].begin(4f + if (d >= 1f) d else 1f / (1f - d), count)
            val n = noise()
            colorStep[ch] = ((b - 1f) * color[ch] + sqrt(1f - b * b) * n * n * n) / count
            for (i in 0 until count) noiseBlock[ch][i] = noise()
        }
    }
    fun process(l: Float, r: Float) {
        left = channel(l, 0)
        right = channel(r, 1)
        sample++
    }
    private fun channel(x: Float, ch: Int): Float {
        lines[ch].write(x)
        val delayed = lines[ch].read()
        val v = delayed + (color[ch] + 0.2f) * previous[ch]
        val level = abs(v)
        envelope[ch] += (if (level > envelope[ch]) 0.0505f else 0.0005f) * (level - envelope[ch])
        noise[ch] = 0.9f * noise[ch] + noiseBlock[ch][sample]
        previous[ch] = delayed
        color[ch] += colorStep[ch]
        return 0.3f / (envelope[ch] + 0.2f) * (v + (envelope[ch] * 0.02f + 0.0002f) * noise[ch])
    }
}
