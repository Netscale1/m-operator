package com.moperator.video

import kotlin.concurrent.Volatile

import com.moperator.audio.Fx

data class VideoFrame(
    val seconds: Float = 0f,
    val hue: Float = 0f,
    val chromaHue: Float = 0f,
    val tonalPhase: Float = 0f,
    val repeats: Int = 0,
)

/** Advance once per display frame, shared by every view of the video. */
class VideoClock {
    @Volatile var frame = VideoFrame(); private set
    private var elapsed = 0.0
    private var phase = 0f
    private var delayHeld = 0f

    fun advance(deltaSeconds: Float, mask: Int, bpm: Float, loaded: Boolean) {
        val delta = deltaSeconds.coerceIn(0f, .1f)
        elapsed += delta
        val seconds = elapsed.toFloat()
        if (!loaded) {
            frame = frame.copy(seconds = seconds)
            return
        }
        var chroma = 0f
        var tonal = 0f
        // Separate additions preserve the accumulated single-precision colour phase.
        repeat(16) { i ->
            phase += .00016f
            if (i == Fx.SPECTRAL_GATE) chroma = phase % 1f
            if (i == Fx.TONAL) tonal = phase
        }
        val delay = mask and (1 shl Fx.DELAY) != 0
        val repeats = if (delay) (bpm * (delayHeld * 4f) / 180f).toInt() % 9 else 0
        delayHeld = if (delay) delayHeld + delta else 0f
        frame = VideoFrame(seconds, phase % 1f, chroma, tonal, repeats)
    }
}
