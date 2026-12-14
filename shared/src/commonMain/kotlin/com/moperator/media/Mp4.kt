package com.moperator.media

/**
 * A small ISO-BMFF reader that reports tracks and packets the way Android's MediaExtractor does, so the
 * iOS importer feeds the decoders the same packets, times, durations and codec configuration.
 */
class Mp4(private val data: ByteArray) {
    class Track(val handler: String, val trackId: Int) {
        var timescale = 0L
        var mediaDuration = 0L
        var movieTimescale = 1000L
        var rotation = 0
        var format = ""
        var width = 0
        var height = 0
        var channels = 0
        var sampleRate = 0
        /** AAC AudioSpecificConfig. */
        var audioConfig: ByteArray? = null
        /** Parameter sets with start codes, as Android's csd-0 and csd-1: SPS and PPS for H.264, all of them for HEVC. */
        var csd0: ByteArray? = null
        var csd1: ByteArray? = null
        var nalLength = 4
        var editShift = 0L
        var emptyEdit = 0L
        var hasEdit = false
        var editDuration = 0L
        var headerDuration = 0L
        val offsets = ArrayList<Long>()
        val sizes = ArrayList<Int>()
        val decodeTimes = ArrayList<Long>()
        val compositionOffsets = ArrayList<Long>()
        val sync = ArrayList<Boolean>()

        val count get() = sizes.size
        val isAudio get() = handler == "soun"
        val isVideo get() = handler == "vide"
        val mime get() = when (format) {
            "mp4a" -> "audio/mp4a-latm"
            "avc1", "avc3" -> "video/avc"
            "hvc1", "hev1" -> "video/hevc"
            else -> if (isAudio) "audio/$format" else "video/$format"
        }

        /** Presentation time in microseconds, edit list applied, truncated like MediaExtractor. */
        fun timeUs(i: Int): Long = (decodeTimes[i] + compositionOffsets[i] - editShift + emptyEdit) * 1_000_000 / timescale

        /** The track header's duration, which MediaExtractor reports as the track's. */
        val durationUs: Long get() = if (headerDuration > 0) headerDuration * 1_000_000 / movieTimescale
            else mediaDuration * 1_000_000 / timescale

        /** Samples per channel the encoder prepended, as Android's "encoder-delay". */
        val encoderDelay: Int get() = if (!hasEdit || sampleRate <= 0) 0 else (editShift * sampleRate / timescale).toInt()

        /** Media past the edit's end, as Android's "encoder-padding". */
        val encoderPadding: Int get() {
            if (!hasEdit || sampleRate <= 0) return 0
            val padding = ((mediaDuration - editShift) * movieTimescale - editDuration * timescale) / movieTimescale
            return (padding.coerceAtLeast(0) * sampleRate / timescale).toInt()
        }

        val frameRate: Int get() = if (durationUs <= 0) 0 else ((count * 1_000_000L + durationUs / 2) / durationUs).toInt()

        /** Converts a length-prefixed H.264 or HEVC sample to Annex B, as MediaExtractor returns it. */
        fun annexB(sample: ByteArray): ByteArray {
            if (format !in listOf("avc1", "avc3", "hvc1", "hev1")) return sample
            val out = ArrayList<Byte>(sample.size + 16)
            var p = 0
            while (p + nalLength <= sample.size) {
                var n = 0
                repeat(nalLength) { n = (n shl 8) or (sample[p + it].toInt() and 255) }
                p += nalLength
                if (n <= 0 || p + n > sample.size) break
                out.add(0); out.add(0); out.add(0); out.add(1)
                for (i in p until p + n) out.add(sample[i])
                p += n
            }
            return out.toByteArray()
        }
    }

    val tracks = ArrayList<Track>()
    var movieDurationMs = 0L

    init {
        boxes(0, data.size) { type, start, end -> if (type == "moov") moov(start, end) }
    }

    val audio get() = tracks.firstOrNull { it.isAudio }
    val video get() = tracks.firstOrNull { it.isVideo }
    /** The longest track, as MediaMetadataRetriever's duration. */
    val durationMs get() = tracks.maxOfOrNull { it.durationUs / 1000 } ?: movieDurationMs

    fun sample(track: Track, i: Int): ByteArray =
        data.copyOfRange(track.offsets[i].toInt(), track.offsets[i].toInt() + track.sizes[i])

    private fun u8(p: Int) = data[p].toInt() and 255
    private fun u16(p: Int) = (u8(p) shl 8) or u8(p + 1)
    private fun u32(p: Int) = (u8(p).toLong() shl 24) or (u8(p + 1).toLong() shl 16) or (u8(p + 2).toLong() shl 8) or u8(p + 3).toLong()
    private fun s32(p: Int) = u32(p).toInt()
    private fun u64(p: Int) = (u32(p) shl 32) or u32(p + 4)
    private fun fourcc(p: Int) = (0..3).map { u8(p + it).toChar() }.joinToString("")

    private fun boxes(start: Int, end: Int, visit: (String, Int, Int) -> Unit) {
        var p = start
        while (p + 8 <= end) {
            var size = u32(p)
            var header = 8
            if (size == 1L) { size = u64(p + 8); header = 16 }
            if (size == 0L) size = (end - p).toLong()
            if (size < header || p + size > end) break
            visit(fourcc(p + 4), p + header, (p + size).toInt())
            p += size.toInt()
        }
    }

    private var movieTimescale = 1000L

    private fun moov(start: Int, end: Int) = boxes(start, end) { type, s, e ->
        when (type) {
            "mvhd" -> {
                val v = u8(s)
                movieTimescale = if (v == 1) u32(s + 20) else u32(s + 12)
                val duration = if (v == 1) u64(s + 24) else u32(s + 16)
                movieDurationMs = duration * 1000 / movieTimescale
            }
            "trak" -> trak(s, e)?.let { tracks.add(it) }
        }
    }

    private fun trak(start: Int, end: Int): Track? {
        var handler = ""
        var tkhd = -1
        var edts = -1 to -1
        var mdia = -1 to -1
        boxes(start, end) { type, s, e ->
            when (type) {
                "tkhd" -> tkhd = s
                "edts" -> edts = s to e
                "mdia" -> { mdia = s to e; boxes(s, e) { t, hs, _ -> if (t == "hdlr") handler = fourcc(hs + 8) } }
            }
        }
        if (mdia.first < 0) return null
        val track = Track(handler, if (tkhd >= 0) s32(tkhd + if (u8(tkhd) == 1) 20 else 12) else 0)
        track.movieTimescale = movieTimescale
        if (tkhd >= 0) {
            track.headerDuration = if (u8(tkhd) == 1) u64(tkhd + 28) else u32(tkhd + 20)
            val matrix = tkhd + if (u8(tkhd) == 1) 52 else 40
            val a = s32(matrix); val b = s32(matrix + 4); val c = s32(matrix + 12); val d = s32(matrix + 16)
            track.rotation = when {
                a == 0 && b == 65536 && c == -65536 && d == 0 -> 90
                a == -65536 && b == 0 && c == 0 && d == -65536 -> 180
                a == 0 && b == -65536 && c == 65536 && d == 0 -> 270
                else -> 0
            }
        }
        boxes(mdia.first, mdia.second) { type, s, e ->
            when (type) {
                "mdhd" -> {
                    val v = u8(s)
                    track.timescale = if (v == 1) u32(s + 20) else u32(s + 12)
                    track.mediaDuration = if (v == 1) u64(s + 24) else u32(s + 16)
                }
                "minf" -> boxes(s, e) { t, ms, me -> if (t == "stbl") stbl(track, ms, me) }
            }
        }
        if (edts.first >= 0) boxes(edts.first, edts.second) { type, s, _ ->
            if (type == "elst") {
                val v = u8(s)
                val n = u32(s + 4).toInt()
                var p = s + 8
                for (i in 0 until n) {
                    val segment = if (v == 1) u64(p) else u32(p)
                    val mediaTime = if (v == 1) u64(p + 8) else s32(p + 4).toLong()
                    p += if (v == 1) 20 else 12
                    if (mediaTime == -1L || (v == 0 && mediaTime == 0xFFFFFFFFL)) {
                        track.emptyEdit += segment * track.timescale / movieTimescale
                    } else {
                        track.editShift = mediaTime
                        track.editDuration = segment
                        track.hasEdit = true
                        break
                    }
                }
            }
        }
        return track.takeIf { it.timescale > 0 }
    }

    private fun stbl(track: Track, start: Int, end: Int) {
        var chunkOffsets = LongArray(0)
        var stsc = ArrayList<IntArray>()
        var syncSamples: Set<Int>? = null
        boxes(start, end) { type, s, e ->
            when (type) {
                "stsd" -> sampleEntry(track, s + 8, e)
                "stts" -> {
                    var t = 0L
                    for (i in 0 until u32(s + 4).toInt()) {
                        val n = u32(s + 8 + i * 8); val d = u32(s + 12 + i * 8)
                        for (k in 0 until n) { track.decodeTimes.add(t); t += d }
                    }
                }
                "ctts" -> {
                    val v = u8(s)
                    var i = 0
                    for (k in 0 until u32(s + 4).toInt()) {
                        val n = u32(s + 8 + k * 8).toInt()
                        val off = if (v == 0) u32(s + 12 + k * 8) else s32(s + 12 + k * 8).toLong()
                        repeat(n) { track.compositionOffsets.add(off); i++ }
                    }
                }
                "stss" -> syncSamples = (0 until u32(s + 4).toInt()).map { u32(s + 8 + it * 4).toInt() - 1 }.toSet()
                "stsz" -> {
                    val fixed = u32(s + 4).toInt(); val n = u32(s + 8).toInt()
                    for (i in 0 until n) track.sizes.add(if (fixed != 0) fixed else u32(s + 12 + i * 4).toInt())
                }
                "stco" -> chunkOffsets = LongArray(u32(s + 4).toInt()) { u32(s + 8 + it * 4) }
                "co64" -> chunkOffsets = LongArray(u32(s + 4).toInt()) { u64(s + 8 + it * 8) }
                "stsc" -> stsc = ArrayList((0 until u32(s + 4).toInt()).map { i ->
                    intArrayOf(u32(s + 8 + i * 12).toInt(), u32(s + 12 + i * 12).toInt())
                })
            }
        }
        while (track.compositionOffsets.size < track.sizes.size) track.compositionOffsets.add(0)
        var sample = 0
        for (chunk in chunkOffsets.indices) {
            val entry = stsc.lastOrNull { it[0] <= chunk + 1 } ?: break
            var offset = chunkOffsets[chunk]
            repeat(entry[1]) {
                if (sample < track.sizes.size) {
                    track.offsets.add(offset)
                    offset += track.sizes[sample]
                    sample++
                }
            }
        }
        for (i in 0 until track.sizes.size) track.sync.add(syncSamples?.contains(i) ?: true)
    }

    private fun sampleEntry(track: Track, start: Int, end: Int) = boxes(start, end) { type, s, e ->
        track.format = type
        if (track.isAudio) {
            track.channels = u16(s + 16)
            track.sampleRate = (u32(s + 24) shr 16).toInt()
            val extra = when (u16(s + 8)) { 1 -> 16; 2 -> 36; else -> 0 }
            audioConfig(track, s + 28 + extra, e)
            if (track.format == "mp4a") track.audioConfig?.let { asc -> ascRate(asc)?.let { track.sampleRate = it.first; if (it.second > 0) track.channels = it.second } }
        } else if (track.isVideo) {
            track.width = u16(s + 24)
            track.height = u16(s + 26)
            boxes(s + 78, e) { t, bs, _ ->
                if (t == "avcC") {
                    track.nalLength = (u8(bs + 4) and 3) + 1
                    var p = bs + 5
                    track.csd0 = nalUnits(p, u8(p) and 31).also { p = it.second }.first
                    track.csd1 = nalUnits(p, u8(p)).first
                } else if (t == "hvcC") {
                    track.nalLength = (u8(bs + 21) and 3) + 1
                    var p = bs + 23
                    val all = ArrayList<Byte>()
                    repeat(u8(bs + 22)) {
                        val (units, end) = nalUnits(p + 1, u16(p + 1), countBytes = 2)
                        all.addAll(units.asList())
                        p = end
                    }
                    track.csd0 = all.toByteArray()
                }
            }
        }
    }

    /** The codec configuration, directly in the sample entry or inside QuickTime's 'wave' box. */
    private fun audioConfig(track: Track, start: Int, end: Int): Unit = boxes(start, end) { t, bs, be ->
        when (t) {
            "esds" -> track.audioConfig = esds(bs + 4, be)
            "alac" -> if (be - bs > 4) track.audioConfig = data.copyOfRange(bs + 4, be)
            "wave" -> audioConfig(track, bs, be)
        }
    }

    /** [count] length-prefixed parameter sets at [start], each given a start code; returns them and the end offset. */
    private fun nalUnits(start: Int, count: Int, countBytes: Int = 1): Pair<ByteArray, Int> {
        var p = start + countBytes
        val out = ArrayList<Byte>()
        repeat(count) {
            val n = u16(p)
            out.addAll(listOf<Byte>(0, 0, 0, 1))
            for (i in 0 until n) out.add(data[p + 2 + i])
            p += 2 + n
        }
        return out.toByteArray() to p
    }

    /** The DecoderSpecificInfo inside an ES descriptor. */
    private fun esds(start: Int, end: Int): ByteArray? {
        var p = start
        fun length(): Int { var n = 0; repeat(4) { val b = u8(p++); n = (n shl 7) or (b and 127); if (b and 128 == 0) return n }; return n }
        while (p < end) {
            val tag = u8(p++)
            val n = length()
            when (tag) {
                3 -> { val flags = u8(p + 2); p += 3; if (flags and 128 != 0) p += 2; if (flags and 64 != 0) p += 1 + u8(p); if (flags and 32 != 0) p += 2 }
                4 -> p += 13
                5 -> return data.copyOfRange(p, p + n)
                else -> p += n
            }
        }
        return null
    }

    /** Sample rate and channel count from an AudioSpecificConfig. */
    private fun ascRate(asc: ByteArray): Pair<Int, Int>? {
        if (asc.size < 2) return null
        val rates = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
        val bits = ((asc[0].toInt() and 255) shl 8) or (asc[1].toInt() and 255)
        val index = (bits shr 7) and 15
        val channels = (bits shr 3) and 15
        if (index == 15 || index >= rates.size) return null
        return rates[index] to channels
    }
}
