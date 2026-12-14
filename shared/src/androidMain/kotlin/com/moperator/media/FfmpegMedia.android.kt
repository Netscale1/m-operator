package com.moperator.media

import android.media.MediaExtractor
import java.nio.ByteBuffer

/** Float AAC avoids the platform decoder's 16-bit quantization before sound analysis. */
internal object FloatAac {
    init { System.loadLibrary("moperator-aac") }
    external fun open(config: ByteArray): Long
    external fun decode(handle: Long, packet: ByteArray?): FloatArray
    external fun channels(handle: Long): Int
    external fun sampleRate(handle: Long): Int
    external fun flush(handle: Long)
    external fun close(handle: Long)
}

/** The JNI side of the H.264 decoder; the names are bound in tools/aac-decoder/bridge.c. */
internal object VideoDecoder {
    init { System.loadLibrary("moperator-aac") }
    external fun open(config: ByteArray, width: Int, height: Int): Long
    external fun send(handle: Long, packet: ByteBuffer?, size: Int, timeUs: Long)
    external fun receive(handle: Long, pixels: IntArray): Boolean
    external fun timestamp(handle: Long): Long
    external fun close(handle: Long)
}

internal actual class AacDecoder actual constructor(config: ByteArray) {
    private val handle = FloatAac.open(config)
    actual fun decode(packet: ByteArray?): FloatArray = FloatAac.decode(handle, packet)
    actual val sampleRate: Int get() = FloatAac.sampleRate(handle)
    actual val channels: Int get() = FloatAac.channels(handle)
    actual fun flush() = FloatAac.flush(handle)
    actual fun close() = FloatAac.close(handle)
}

internal actual class AvcDecoder actual constructor(config: ByteArray, width: Int, height: Int) {
    private val handle = VideoDecoder.open(config, width, height)
    private var buffer = ByteBuffer.allocateDirect(4096)
    actual fun send(packet: ByteArray?, timeUs: Long) {
        if (packet == null) return VideoDecoder.send(handle, null, 0, 0)
        if (buffer.capacity() < packet.size) buffer = ByteBuffer.allocateDirect(packet.size)
        buffer.clear()
        buffer.put(packet)
        VideoDecoder.send(handle, buffer, packet.size, timeUs)
    }
    actual fun receive(pixels: IntArray): Boolean = VideoDecoder.receive(handle, pixels)
    actual fun timestamp(): Long = VideoDecoder.timestamp(handle)
    actual fun close() = VideoDecoder.close(handle)
}

/** The selected track of [ex]; MediaExtractor already hands out H.264 as Annex B. */
internal class ExtractorPackets(private val ex: MediaExtractor) : Packets {
    private var buffer = ByteBuffer.allocateDirect(4096)
    override val time: Long? get() = if (ex.sampleSize >= 0) ex.sampleTime else null
    override fun read(): ByteArray? {
        val size = ex.sampleSize
        if (size < 0) return null
        require(size in 1..MAX_PACKET) { "Invalid packet size" }
        if (buffer.capacity() < size) buffer = ByteBuffer.allocateDirect(size.toInt())
        buffer.clear()
        check(ex.readSampleData(buffer, 0) == size.toInt())
        return ByteArray(size.toInt()).also { buffer.get(it) }
    }
    override fun advance() { ex.advance() }
    override fun rewind() = ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
}
