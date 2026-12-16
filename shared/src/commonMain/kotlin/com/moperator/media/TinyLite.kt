package com.moperator.media

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A float-only TensorFlow Lite interpreter covering the operators of the sound-event model, so iOS runs
 * the same graph as Android's LiteRT without a native runtime.
 */
class TinyLite(private val model: ByteArray, private val gemm: Gemm = Gemm.Plain) {
    /** C (m×n) = A (m×k) · Bᵀ, with B stored as n rows of k: fully connected and pointwise layers. */
    fun interface Gemm {
        fun multiply(a: FloatArray, b: FloatArray, c: FloatArray, m: Int, n: Int, k: Int)

        object Plain : Gemm {
            override fun multiply(a: FloatArray, b: FloatArray, c: FloatArray, m: Int, n: Int, k: Int) {
                for (r in 0 until m) for (u in 0 until n) {
                    var sum = 0f
                    val ao = r * k; val bo = u * k
                    for (i in 0 until k) sum += a[ao + i] * b[bo + i]
                    c[r * n + u] = sum
                }
            }
        }
    }

    private class Tensor(val shape: IntArray, val type: Int, val buffer: Int) {
        val size get() = shape.fold(1) { a, b -> a * b }
    }

    private class Op(val code: Int, val inputs: IntArray, val outputs: IntArray, val options: Int)

    private val tensors: List<Tensor>
    private val ops: List<Op>
    private val input: Int
    private val outputs: IntArray
    private val buffers: IntArray
    private val values = HashMap<Int, Any>()

    init {
        val root = u32(0)
        val codes = vector(root, 1).map { t ->
            max(field(t, 0)?.let { model[it].toInt() } ?: 0, field(t, 3)?.let { s32(it) } ?: 0)
        }
        val graph = vector(root, 2).first()
        buffers = vector(root, 4).toIntArray()
        tensors = vector(graph, 0).map { t ->
            Tensor(ints(t, 0), field(t, 1)?.let { model[it].toInt() } ?: 0, field(t, 2)?.let { s32(it) } ?: 0)
        }
        ops = vector(graph, 3).map { o ->
            Op(codes[field(o, 0)?.let { s32(it) } ?: 0], ints(o, 1), ints(o, 2), field(o, 4)?.let { it + s32(it) } ?: -1)
        }
        input = ints(graph, 1).single()
        outputs = ints(graph, 2)
        require(outputs.isNotEmpty())
        for (op in ops) require(op.code in SUPPORTED) { "Unsupported operator ${op.code}" }
        for (t in tensors) require(t.type == FLOAT32 || t.type == INT32) { "Unsupported tensor type ${t.type}" }
    }

    /** Number of graph outputs; [run] fills the first and, when given, the second. */
    val outputCount get() = outputs.size

    fun outputSize(index: Int) = tensors[outputs[index]].size

    fun run(data: FloatArray, out: FloatArray, second: FloatArray? = null) {
        require(data.size == tensors[input].size && out.size == tensors[outputs[0]].size)
        require(second == null || (outputs.size > 1 && second.size == tensors[outputs[1]].size))
        values.keys.retainAll { constant(it) }
        values[input] = data
        for (op in ops) execute(op)
        (values[outputs[0]] as FloatArray).copyInto(out)
        if (second != null) (values[outputs[1]] as FloatArray).copyInto(second)
    }

    // FlatBuffers access: tables hold a signed offset to their vtable.
    private fun u8(p: Int) = model[p].toInt() and 255
    private fun s32(p: Int) = u8(p) or (u8(p + 1) shl 8) or (u8(p + 2) shl 16) or (u8(p + 3) shl 24)
    private fun u32(p: Int) = s32(p)
    private fun u16(p: Int) = u8(p) or (u8(p + 1) shl 8)
    private fun field(table: Int, index: Int): Int? {
        val vtable = table - s32(table)
        if (4 + index * 2 >= u16(vtable)) return null
        val offset = u16(vtable + 4 + index * 2)
        return if (offset == 0) null else table + offset
    }
    private fun vectorAt(table: Int, index: Int): Int? = field(table, index)?.let { it + u32(it) }
    private fun vector(table: Int, index: Int): List<Int> {
        val v = vectorAt(table, index) ?: return emptyList()
        return (0 until u32(v)).map { v + 4 + it * 4 + u32(v + 4 + it * 4) }
    }
    private fun ints(table: Int, index: Int): IntArray {
        val v = vectorAt(table, index) ?: return IntArray(0)
        return IntArray(u32(v)) { s32(v + 4 + it * 4) }
    }
    /** A builtin option: enums and activations are bytes, sizes and axes are ints. */
    private fun option(op: Op, index: Int, default: Int, int: Boolean = false): Int {
        if (op.options < 0) return default
        val p = field(op.options, index) ?: return default
        return if (int) s32(p) else u8(p)
    }

    private fun constant(index: Int): Boolean {
        val t = tensors[index]
        val b = buffers.getOrNull(t.buffer) ?: return false
        return t.buffer != 0 && vectorAt(b, 0)?.let { u32(it) > 0 } == true
    }

    private fun floats(index: Int): FloatArray = values.getOrPut(index) {
        val v = vectorAt(buffers[tensors[index].buffer], 0)!!
        FloatArray(u32(v) / 4) { Float.fromBits(s32(v + 4 + it * 4)) }
    } as FloatArray

    private fun integers(index: Int): IntArray = values.getOrPut(index) {
        val v = vectorAt(buffers[tensors[index].buffer], 0)!!
        IntArray(u32(v) / 4) { s32(v + 4 + it * 4) }
    } as IntArray

    private fun activate(x: Float, function: Int) = when (function) {
        RELU -> max(x, 0f)
        RELU_N1_TO_1 -> min(max(x, -1f), 1f)
        RELU6 -> min(max(x, 0f), 6f)
        else -> x
    }

    private fun execute(op: Op) {
        val o = op.outputs[0]
        val shape = tensors[o].shape
        values[o] = when (op.code) {
            RESHAPE -> floats(op.inputs[0])
            GATHER -> gather(op)
            MUL, ADD -> {
                val a = floats(op.inputs[0]); val b = floats(op.inputs[1])
                val function = option(op, 0, 0)
                val outer = tensors[o].size
                FloatArray(outer) { i ->
                    val x = a[i % a.size]; val y = b[i % b.size]
                    activate(if (op.code == MUL) x * y else x + y, function)
                }
            }
            PAD -> pad(op)
            SQRT -> floats(op.inputs[0]).let { a -> FloatArray(a.size) { sqrt(a[it]) } }
            LOG -> floats(op.inputs[0]).let { a -> FloatArray(a.size) { ln(a[it]) } }
            LOGISTIC -> floats(op.inputs[0]).let { a -> FloatArray(a.size) { 1f / (1f + exp(-a[it])) } }
            FULLY_CONNECTED -> fullyConnected(op)
            CONV_2D -> conv(op)
            DEPTHWISE_CONV_2D -> depthwise(op)
            MEAN -> mean(op)
            else -> error("Unsupported operator ${op.code}")
        }.also { require(it.size == shape.fold(1) { a, b -> a * b }) }
    }

    private fun gather(op: Op): FloatArray {
        val params = floats(op.inputs[0]); val indices = integers(op.inputs[1])
        require(option(op, 0, 0, int = true) == 0)
        val row = tensors[op.inputs[0]].shape.drop(1).fold(1) { a, b -> a * b }
        val out = FloatArray(indices.size * row)
        for ((k, i) in indices.withIndex()) params.copyInto(out, k * row, i * row, i * row + row)
        return out
    }

    private fun pad(op: Op): FloatArray {
        val a = floats(op.inputs[0]); val p = integers(op.inputs[1])
        val inShape = tensors[op.inputs[0]].shape; val outShape = tensors[op.outputs[0]].shape
        require(inShape.size == 2)
        val out = FloatArray(outShape[0] * outShape[1])
        for (r in 0 until inShape[0]) a.copyInto(out, (r + p[0]) * outShape[1] + p[2], r * inShape[1], (r + 1) * inShape[1])
        return out
    }

    private fun fullyConnected(op: Op): FloatArray {
        val x = floats(op.inputs[0]); val w = floats(op.inputs[1])
        val bias = op.inputs.getOrNull(2)?.takeIf { it >= 0 }?.let { floats(it) }
        val units = tensors[op.inputs[1]].shape[0]; val depth = tensors[op.inputs[1]].shape[1]
        val rows = x.size / depth
        val function = option(op, 0, 0)
        val out = FloatArray(rows * units)
        gemm.multiply(x, w, out, rows, units, depth)
        for (i in out.indices) out[i] = activate(out[i] + (bias?.get(i % units) ?: 0f), function)
        return out
    }

    private fun same(input: Int, kernel: Int, stride: Int, output: Int) = max((output - 1) * stride + kernel - input, 0) / 2

    private fun conv(op: Op): FloatArray {
        val x = floats(op.inputs[0]); val w = floats(op.inputs[1]); val bias = floats(op.inputs[2])
        val (_, ih, iw, ic) = tensors[op.inputs[0]].shape.toList()
        val (oc, kh, kw, _) = tensors[op.inputs[1]].shape.toList()
        val (_, oh, ow, _) = tensors[op.outputs[0]].shape.toList()
        val valid = option(op, 0, 0) == 1
        val sw = option(op, 1, 1, int = true); val sh = option(op, 2, 1, int = true); val function = option(op, 3, 0)
        val py = if (valid) 0 else same(ih, kh, sh, oh); val px = if (valid) 0 else same(iw, kw, sw, ow)
        val out = FloatArray(oh * ow * oc)
        if (kh == 1 && kw == 1 && sh == 1 && sw == 1 && oh == ih && ow == iw) {
            gemm.multiply(x, w, out, oh * ow, oc, ic)
            for (i in out.indices) out[i] = activate(out[i] + bias[i % oc], function)
            return out
        }
        for (y in 0 until oh) for (xx in 0 until ow) for (c in 0 until oc) {
            var sum = 0f
            for (ky in 0 until kh) {
                val sy = y * sh - py + ky
                if (sy !in 0 until ih) continue
                for (kx in 0 until kw) {
                    val sx = xx * sw - px + kx
                    if (sx !in 0 until iw) continue
                    val xo = (sy * iw + sx) * ic; val wo = ((c * kh + ky) * kw + kx) * ic
                    for (i in 0 until ic) sum += x[xo + i] * w[wo + i]
                }
            }
            out[(y * ow + xx) * oc + c] = activate(sum + bias[c], function)
        }
        return out
    }

    private fun depthwise(op: Op): FloatArray {
        val x = floats(op.inputs[0]); val w = floats(op.inputs[1]); val bias = floats(op.inputs[2])
        val (_, ih, iw, ic) = tensors[op.inputs[0]].shape.toList()
        val (_, kh, kw, oc) = tensors[op.inputs[1]].shape.toList()
        val (_, oh, ow, _) = tensors[op.outputs[0]].shape.toList()
        val valid = option(op, 0, 0) == 1
        val sw = option(op, 1, 1, int = true); val sh = option(op, 2, 1, int = true)
        val multiplier = option(op, 3, 1, int = true); val function = option(op, 4, 0)
        require(oc == ic * multiplier)
        val py = if (valid) 0 else same(ih, kh, sh, oh); val px = if (valid) 0 else same(iw, kw, sw, ow)
        val out = FloatArray(oh * ow * oc)
        for (y in 0 until oh) for (xx in 0 until ow) for (c in 0 until oc) {
            var sum = 0f
            val ci = c / multiplier
            for (ky in 0 until kh) {
                val sy = y * sh - py + ky
                if (sy !in 0 until ih) continue
                for (kx in 0 until kw) {
                    val sx = xx * sw - px + kx
                    if (sx !in 0 until iw) continue
                    sum += x[(sy * iw + sx) * ic + ci] * w[(ky * kw + kx) * oc + c]
                }
            }
            out[(y * ow + xx) * oc + c] = activate(sum + bias[c], function)
        }
        return out
    }

    private fun mean(op: Op): FloatArray {
        val x = floats(op.inputs[0])
        val shape = tensors[op.inputs[0]].shape
        require(shape.size == 4 && integers(op.inputs[1]).sorted() == listOf(1, 2))
        val c = shape[3]; val n = shape[1] * shape[2]
        return FloatArray(c) { ch -> var sum = 0f; for (p in 0 until n) sum += x[p * c + ch]; sum / n }
    }

    private companion object {
        const val FLOAT32 = 0
        const val INT32 = 2
        const val RELU = 1
        const val RELU_N1_TO_1 = 2
        const val RELU6 = 3
        const val ADD = 0
        const val CONV_2D = 3
        const val DEPTHWISE_CONV_2D = 4
        const val FULLY_CONNECTED = 9
        const val LOGISTIC = 14
        const val MUL = 18
        const val RESHAPE = 22
        const val PAD = 34
        const val GATHER = 36
        const val MEAN = 40
        const val LOG = 73
        const val SQRT = 75
        val SUPPORTED = intArrayOf(ADD, CONV_2D, DEPTHWISE_CONV_2D, FULLY_CONNECTED, LOGISTIC, MUL,
            RESHAPE, PAD, GATHER, MEAN, LOG, SQRT)
    }
}
