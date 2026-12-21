package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.media.Analyzer
import com.moperator.media.Mp4
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** An AAC track with priming keeps its first samples in playback, while analysis keeps its own start. */
class AudioStartTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val log = StringBuilder()
        val result = runCatching {
            for (rate in listOf(48000, 44100)) {
                val mp4 = Mp4(context.assets.open("start-$rate.m4a").use { it.readBytes() })
                val track = mp4.audio!!
                check(track.encoderDelay == 1024) { "Unexpected priming ${track.encoderDelay}" }
                // The shared decoder, fed by the shared demuxer: the same path on every Android version and on iOS.
                val packets = Class.forName("com.moperator.media.Mp4Packets").constructors.single().newInstance(mp4, track, false)
                val media = Class.forName("com.moperator.media.FfmpegMedia")
                val decoded = media.methods.single { it.name == "decodeAac" }.invoke(media.getField("INSTANCE").get(null),
                    track.audioConfig, packets, track.sampleRate, track.channels, track.durationUs, track.encoderDelay) as Analyzer.DecodedAudio
                val sound = decoded.mono()
                fun source(i: Int): Float {
                    val t = i.toDouble() / rate
                    return (.6 * sin(2 * PI * 330 * t) * exp(-90 * t)).toFloat()
                }
                val error = (0 until 4096).maxOf { abs(sound[it] - source(it)) }
                // AAC itself loses up to .19 on this attack; one missing packet costs at least .48.
                check(error < .25f) { "The start is wrong at $rate Hz: $error" }
                check(decoded.analysisStart == 1024) { "Analysis starts at ${decoded.analysisStart}" }
                val analysis = decoded.analysisPcm()
                check(analysis.size == sound.size)
                val gain = analysis[100] / sound[1124]
                check((0 until 8000).all { abs(analysis[it] - gain * sound[it + 1024]) < 1e-4f })
                log.appendLine("PASS audio start at $rate Hz, error $error")
            }
        }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
