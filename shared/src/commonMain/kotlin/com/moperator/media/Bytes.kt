package com.moperator.media

/** Little-endian packing for the clip store's binary files. */
internal class LeWriter(size: Int) {
    val array = ByteArray(size)
    private var p = 0
    fun putInt(v: Int): LeWriter {
        array[p++] = v.toByte(); array[p++] = (v shr 8).toByte(); array[p++] = (v shr 16).toByte(); array[p++] = (v shr 24).toByte()
        return this
    }
    fun putFloat(v: Float) = putInt(v.toRawBits())
}

internal class LeReader(private val array: ByteArray) {
    private var p = 0
    val remaining get() = array.size - p
    val int: Int get() {
        val v = (array[p].toInt() and 255) or ((array[p + 1].toInt() and 255) shl 8) or
            ((array[p + 2].toInt() and 255) shl 16) or ((array[p + 3].toInt() and 255) shl 24)
        p += 4
        return v
    }
    val float: Float get() = Float.fromBits(int)
}
