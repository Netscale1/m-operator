package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.gfx.createBitmap
import com.moperator.gfx.height
import com.moperator.gfx.readPixels
import com.moperator.gfx.recycle
import com.moperator.gfx.width
import com.moperator.gfx.writePixels
import com.moperator.media.Analyzer.DecodedAudio
import com.moperator.media.Analyzer.FRAME_W
import com.moperator.media.Analyzer.MAX_SEC
import kotlin.math.min
import kotlin.math.roundToInt

/** A demuxed track read packet by packet, the way Android's MediaExtractor walks it. */
internal interface Packets {
    /** The current packet's presentation time in µs, null past the last packet. */
    val time: Long?
    /** The current packet (Annex B for H.264), null past the last one. */
    fun read(): ByteArray?
    fun advance()
    fun rewind()
}

/** A track of a parsed MP4 or QuickTime file. */
internal class Mp4Packets(private val mp4: Mp4, private val track: Mp4.Track, private val annexB: Boolean) : Packets {
    private var i = 0
    override val time get() = if (i < track.count) track.timeUs(i) else null
    override fun read(): ByteArray? {
        if (i >= track.count) return null
        require(track.sizes[i] in 1..MAX_PACKET) { "Invalid packet size" }
        val sample = mp4.sample(track, i)
        return if (annexB) track.annexB(sample) else sample
    }
    override fun advance() { if (i < track.count) i++ }
    override fun rewind() { i = 0 }
}

internal const val MAX_PACKET = 16_777_216

/** FFmpeg's float AAC decoder through the native bridge (tools/aac-decoder). */
internal expect class AacDecoder(config: ByteArray) {
    fun decode(packet: ByteArray?): FloatArray
    val sampleRate: Int
    val channels: Int
    fun flush()
    fun close()
}

/** FFmpeg's H.264 decoder through the native bridge, converting and scaling to [width]×[height] ARGB itself. */
internal expect class AvcDecoder(config: ByteArray, width: Int, height: Int) {
    /** Sends one packet, or null to drain. */
    fun send(packet: ByteArray?, timeUs: Long)
    fun receive(pixels: IntArray): Boolean
    /** The last received frame's time in µs, Long.MIN_VALUE when it has none. */
    fun timestamp(): Long
    fun close()
}

/** The import paths that decode through FFmpeg on both platforms. */
internal object FfmpegMedia {
    /** The container's duration, when known, sets the length; otherwise the decoded samples after the encoder delay. */
    fun decodedAudio(pcm: FloatArray, rate: Int, channels: Int, durationUs: Long?, lead: Int, analysisStart: Int = 0): DecodedAudio {
        require(rate in 1..192000 && channels in 1..64)
        val frames = durationUs?.let { (it.coerceIn(0, MAX_SEC * 1_000_000L) * rate / 1_000_000).toInt() }
            ?: (pcm.size / channels - lead).coerceIn(0, rate * MAX_SEC)
        return DecodedAudio(pcm, rate, lead, channels, frames, analysisStart)
    }

    fun decodeAac(config: ByteArray, packets: Packets, sampleRate: Int, channelCount: Int, durationUs: Long?, lead: Int): DecodedAudio {
        val out = FloatBuf()
        var rate = sampleRate
        var channels = channelCount
        val decoder = AacDecoder(config)
        fun samples(us: Long) = ((us * rate + 500_000) / 1_000_000).toInt()
        // Packets before media time zero carry the encoder's priming.
        val priming = -(packets.time ?: 0).coerceAtMost(0)
        var resumed = 0L
        val opening = mutableListOf<Pair<Long, FloatArray>>()
        fun packet(): ByteArray? = packets.read()?.also { require(it.size in 1..1048576) { "Invalid AAC packet size" } }
        try {
            // Prime AAC noise synthesis before rewinding; flush keeps its random state.
            while (true) {
                val time = packets.time ?: 0
                opening += time to decoder.decode(packet() ?: break)
                if (time > 0) break
                packets.advance()
                if (packets.time == null) break
            }
            decoder.flush()
            packets.rewind()
            while ((packets.time ?: 0) < 0) packets.advance()
            resumed = packets.time ?: 0
            rate = decoder.sampleRate.takeIf { it > 0 } ?: rate
            channels = decoder.channels.takeIf { it > 0 } ?: channels
            // The first packet after a restart lacks its overlap: take the sound up to its end from the first pass.
            if (priming > 0) for ((time, samples) in opening) if (time <= resumed)
                out.add(samples, (samples(-time.coerceAtMost(0)) * channels).coerceAtMost(samples.size))
            var restored = out.size > 0
            while (true) {
                val packet = packet()
                val samples = decoder.decode(packet)
                rate = decoder.sampleRate.takeIf { it > 0 } ?: rate
                channels = decoder.channels.takeIf { it > 0 } ?: channels
                if (!restored) out.add(samples, 0)
                restored = false
                if (packet == null || out.size / channels >= rate * MAX_SEC) break
                packets.advance()
            }
        } finally {
            decoder.close()
        }
        if (priming == 0L) return decodedAudio(out.toArray(), rate, channels, durationUs, lead)
        // Analysis starts after the restarted packet's time plus the priming, which its thresholds are tuned for.
        return decodedAudio(out.toArray(), rate, channels, durationUs, 0, samples(resumed) + samples(priming))
    }

    /**
     * Decodes H.264 straight to the import size, before RGB conversion, so colour thresholds do not depend on
     * the platform's rounding. With [sampleByTime] (no frame count) each output frame takes the nearest decoded one.
     */
    fun extractAvc(config: ByteArray, width: Int, height: Int, rotation: Int, packets: Packets, wanted: Int,
                   sampleByTime: Boolean, frames: StoredFrames, progress: (Float) -> Unit) {
        require(width > 0 && height > 0)
        val scale = FRAME_W.toFloat() / min(width, height)
        val w = (width * scale).roundToInt()
        val h = (height * scale).roundToInt()
        val decoder = AvcDecoder(config, w, h)
        val image = createBitmap(w, h)
        try {
            var pixels = IntArray(w * h)
            var previous = if (sampleByTime) IntArray(w * h) else pixels
            var firstTime: Double? = null
            var previousTime = 0.0
            fun append(data: IntArray) {
                image.writePixels(data)
                val oriented = if (rotation % 360 == 0) image else rotated(image, rotation)
                try { frames.append(oriented) } finally { if (oriented !== image) oriented.recycle() }
                progress(frames.size.toFloat() / wanted)
            }
            var ended = false
            while (frames.size < wanted && !ended) {
                val time = packets.time
                val packet = packets.read()
                if (packet == null) {
                    decoder.send(null, 0)
                    ended = true
                } else {
                    decoder.send(packet, time!!)
                    packets.advance()
                }
                while (frames.size < wanted && decoder.receive(pixels)) {
                    if (!sampleByTime) append(pixels)
                    else {
                        val stamp = decoder.timestamp()
                        check(stamp != Long.MIN_VALUE) { "Missing video timestamp" }
                        val time = stamp.toDouble() / 1_000_000
                        val first = firstTime
                        if (first == null) firstTime = time
                        else {
                            val relative = time - first
                            check(relative >= previousTime) { "Unordered video timestamps" }
                            // Match the nearest-frame sampling used when the container has no frame count.
                            val midpoint = (previousTime + relative) / 2
                            while (frames.size < wanted && frames.size / frames.fps.toDouble() <= midpoint) append(previous)
                            previousTime = relative
                        }
                        val swap = previous
                        previous = pixels
                        pixels = swap
                    }
                }
            }
            if (sampleByTime && firstTime != null) while (frames.size < wanted) append(previous)
            check(frames.isNotEmpty()) { "No decoded video frames" }
        } finally {
            decoder.close()
            image.recycle()
        }
    }

    /** A quarter-turn rotation, as Android's Bitmap.createBitmap with a rotate matrix. */
    fun rotated(image: Bitmap, degrees: Int): Bitmap {
        val w = image.width
        val h = image.height
        val src = image.readPixels()
        val turn = ((degrees % 360) + 360) % 360
        val ow = if (turn == 180) w else h
        val oh = if (turn == 180) h else w
        val dst = IntArray(ow * oh)
        for (y in 0 until h) for (x in 0 until w) {
            val (nx, ny) = when (turn) {
                90 -> (h - 1 - y) to x
                180 -> (w - 1 - x) to (h - 1 - y)
                else -> y to (w - 1 - x)
            }
            dst[ny * ow + nx] = src[y * w + x]
        }
        return createBitmap(ow, oh).also { it.writePixels(dst) }
    }
}
