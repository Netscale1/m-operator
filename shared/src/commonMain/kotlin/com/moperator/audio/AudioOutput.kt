package com.moperator.audio

/**
 * The device's stereo output at [SR]: [render] fills interleaved blocks of [block] frames on the
 * platform's audio thread from [start] until [stop].
 */
expect class AudioOutput(block: Int, render: (FloatArray, Int) -> Unit) {
    fun start()
    fun stop()
}
