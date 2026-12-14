@file:OptIn(ExperimentalForeignApi::class)

package com.moperator.media

import com.moperator.ffmpeg.mo_aac_channels
import com.moperator.ffmpeg.mo_aac_close
import com.moperator.ffmpeg.mo_aac_decode
import com.moperator.ffmpeg.mo_aac_flush
import com.moperator.ffmpeg.mo_aac_open
import com.moperator.ffmpeg.mo_aac_sample_rate
import com.moperator.ffmpeg.mo_free
import com.moperator.ffmpeg.mo_video_close
import com.moperator.ffmpeg.mo_video_open
import com.moperator.ffmpeg.mo_video_receive
import com.moperator.ffmpeg.mo_video_send
import com.moperator.ffmpeg.mo_video_timestamp
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

internal actual class AacDecoder actual constructor(config: ByteArray) {
    private val handle = config.usePinned { mo_aac_open(it.addressOf(0).reinterpret(), config.size) }
        ?: throw IllegalStateException("Could not open the AAC decoder")

    actual fun decode(packet: ByteArray?): FloatArray = memScoped {
        val out = alloc<CPointerVar<FloatVar>>()
        val n = if (packet == null) mo_aac_decode(handle, null, 0, out.ptr)
            else packet.usePinned { mo_aac_decode(handle, it.addressOf(0).reinterpret<UByteVar>(), packet.size, out.ptr) }
        if (n < 0) throw IllegalStateException("AAC decoding failed")
        val samples = out.value
        try { FloatArray(n) { samples!![it] } } finally { mo_free(samples) }
    }
    actual val sampleRate: Int get() = mo_aac_sample_rate(handle)
    actual val channels: Int get() = mo_aac_channels(handle)
    actual fun flush() = mo_aac_flush(handle)
    actual fun close() = mo_aac_close(handle)
}

internal actual class AvcDecoder actual constructor(config: ByteArray, width: Int, height: Int) {
    private val handle = config.usePinned { mo_video_open(it.addressOf(0).reinterpret(), config.size, width, height) }
        ?: throw IllegalStateException("Could not open the video decoder")

    actual fun send(packet: ByteArray?, timeUs: Long) {
        val sent = if (packet == null) mo_video_send(handle, null, 0, 0)
            else packet.usePinned { mo_video_send(handle, it.addressOf(0).reinterpret(), packet.size, timeUs) }
        check(sent >= 0) { "Video decoding failed" }
    }
    actual fun receive(pixels: IntArray): Boolean = pixels.usePinned {
        when (mo_video_receive(handle, it.addressOf(0).reinterpret<UIntVar>())) {
            1 -> true
            0 -> false
            else -> throw IllegalStateException("Video decoding failed")
        }
    }
    actual fun timestamp(): Long = mo_video_timestamp(handle)
    actual fun close() = mo_video_close(handle)
}
