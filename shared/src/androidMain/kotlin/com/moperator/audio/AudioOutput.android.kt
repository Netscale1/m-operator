package com.moperator.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

actual class AudioOutput actual constructor(private val block: Int, private val render: (FloatArray, Int) -> Unit) {
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    actual fun start() {
        if (running) return
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SR)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, block * 4 * 2 * 2))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        track = t
        running = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = FloatArray(block * 2)
            while (running) {
                render(buf, block)
                t.write(buf, 0, block * 2, AudioTrack.WRITE_BLOCKING)
            }
        }, "mo-audio").apply { start() }
    }

    actual fun stop() {
        if (!running) return
        running = false
        thread?.join(500)
        thread = null
        track?.run { stop(); release() }
        track = null
    }
}
