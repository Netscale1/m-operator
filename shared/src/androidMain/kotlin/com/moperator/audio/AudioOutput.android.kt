package com.moperator.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

/** Frames the device's audio hardware takes at a time; set before the output starts. */
object AudioHardware {
    var burst = 192
}

/**
 * Every tap waits for what is already in the buffer, and the size Android suggests can hold more than 100 ms.
 * It starts at two bursts and grows by one whenever the device runs out of sound.
 */
actual class AudioOutput actual constructor(private val block: Int, private val render: (FloatArray, Int) -> Unit) {
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    // Kept while the app lives, so that a slower device does not start over on every return.
    private var bufferFrames = 2 * maxOf(AudioHardware.burst, block)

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
        // Without the fast path (Bluetooth, some devices) Android needs the size it asked for.
        val fast = t.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
        if (fast) t.setBufferSizeInFrames(bufferFrames)
        t.play()
        track = t
        running = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = FloatArray(block * 2)
            var underruns = t.underrunCount
            var settle = 0
            while (running) {
                render(buf, block)
                t.write(buf, 0, block * 2, AudioTrack.WRITE_BLOCKING)
                if (!fast) continue
                val count = t.underrunCount
                if (settle > 0) {
                    settle -= block // Gaps before the new size takes effect belong to the same shortage.
                } else if (count != underruns && bufferFrames < t.bufferCapacityInFrames) {
                    bufferFrames = t.setBufferSizeInFrames(bufferFrames + AudioHardware.burst).coerceAtLeast(bufferFrames)
                    settle = bufferFrames
                }
                underruns = count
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
