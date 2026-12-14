package com.moperator.media

/** Frames buffered by the source codec are not flushed during import. */
internal object VideoTail {
    fun playableFrames(mime: String?, csd0: ByteArray?, count: Int?, fps: Float): Int? = runCatching {
        if (mime == null || count == null || count <= 0) return null
        val type = when (mime) { "video/avc" -> 7; "video/hevc" -> 33; else -> return null }
        val data = csd0 ?: return null
        val start = data.indices.firstOrNull { i ->
            i >= 3 && data[i - 3] == 0.toByte() && data[i - 2] == 0.toByte() && data[i - 1] == 1.toByte() &&
                (if (type == 7) data[i].toInt() and 31 else (data[i].toInt() ushr 1) and 63) == type
        } ?: return null
        val rbsp = ArrayList<Byte>()
        var zeros = 0
        for (i in start + (if (type == 7) 1 else 2) until data.size) {
            val v = data[i].toInt() and 255
            if (zeros >= 2 && v == 3) { zeros = 0; continue }
            rbsp.add(data[i]); zeros = if (v == 0) zeros + 1 else 0
        }
        val bits = Bits(rbsp.toByteArray())
        val reorder = if (type == 7) avc(bits) else hevc(bits)
        require(reorder in 0..16)
        val decoded = (count - reorder).coerceAtLeast(0)
        // The MOV edit ends at the last PTS, rounded upward to a millisecond.
        val ntsc = (fps * 1001).toInt()
        val rate = if (ntsc > 0 && ntsc % 1000 == 0) ntsc / 1001.0 else fps.toDouble()
        val lastMs = (decoded - 1) * 1000.0 / rate
        val atEditEnd = decoded > 1 && kotlin.math.abs(lastMs - kotlin.math.round(lastMs)) < 1e-5
        (decoded - if (atEditEnd) 1 else 0).coerceAtLeast(0)
    }.getOrNull()

    private fun avc(b: Bits): Int {
        val profile = b.read(8); b.skip(16); b.ue()
        if (profile in intArrayOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            val chroma = b.ue(); require(chroma in 0..3)
            if (chroma == 3) b.skip(1)
            b.ue(); b.ue(); b.skip(1)
            if (b.flag()) repeat(if (chroma == 3) 12 else 8) { index ->
                if (b.flag()) {
                    var last = 8; var next = 8
                    repeat(if (index < 6) 16 else 64) {
                        if (next != 0) next = (last + b.se() + 256) and 255
                        if (next != 0) last = next
                    }
                }
            }
        }
        b.ue()
        when (b.ue()) {
            0 -> b.ue()
            1 -> { b.skip(1); b.se(); b.se(); val cycle = b.ue(); require(cycle <= 255); repeat(cycle) { b.se() } }
            2 -> Unit
            else -> error("Invalid POC")
        }
        b.ue(); b.skip(1); b.ue(); b.ue()
        if (!b.flag()) b.skip(1)
        b.skip(1)
        if (b.flag()) repeat(4) { b.ue() }
        check(b.flag())
        if (b.flag() && b.read(8) == 255) b.skip(32)
        if (b.flag()) b.skip(1)
        if (b.flag()) { b.skip(4); if (b.flag()) b.skip(24) }
        if (b.flag()) { b.ue(); b.ue() }
        if (b.flag()) b.skip(65)
        val nalHrd = b.flag(); if (nalHrd) hrd(b)
        val vclHrd = b.flag(); if (vclHrd) hrd(b)
        if (nalHrd || vclHrd) b.skip(1)
        b.skip(1)
        check(b.flag()); b.skip(1); repeat(4) { b.ue() }
        return b.ue()
    }

    private fun hrd(b: Bits) {
        val cpb = b.ue(); require(cpb <= 31); b.skip(8)
        repeat(cpb + 1) { b.ue(); b.ue(); b.skip(1) }
        b.skip(20)
    }

    private fun hevc(b: Bits): Int {
        b.skip(4); val layers = b.read(3); b.skip(1); b.skip(96)
        val profile = BooleanArray(layers); val level = BooleanArray(layers)
        repeat(layers) { profile[it] = b.flag(); level[it] = b.flag() }
        if (layers > 0) b.skip((8 - layers) * 2)
        repeat(layers) { if (profile[it]) b.skip(88); if (level[it]) b.skip(8) }
        b.ue(); if (b.ue() == 3) b.skip(1)
        b.ue(); b.ue(); if (b.flag()) repeat(4) { b.ue() }
        b.ue(); b.ue(); b.ue()
        val first = if (b.flag()) 0 else layers
        var reorder = 0
        for (i in first..layers) { b.ue(); reorder = maxOf(reorder, b.ue()); b.ue() }
        return reorder
    }

    private class Bits(private val data: ByteArray) {
        private var offset = 0
        fun read(n: Int): Int {
            require(n in 0..31 && offset + n <= data.size * 8)
            var value = 0
            repeat(n) { value = (value shl 1) or ((data[offset / 8].toInt() ushr (7 - offset % 8)) and 1); offset++ }
            return value
        }
        fun flag() = read(1) != 0
        fun skip(n: Int) { require(n >= 0 && offset + n <= data.size * 8); offset += n }
        fun ue(): Int { var zeros = 0; while (!flag()) { zeros++; require(zeros < 30) }; return (1 shl zeros) - 1 + read(zeros) }
        fun se(): Int { val v = ue(); return if (v and 1 == 1) (v + 1) / 2 else -v / 2 }
    }
}
