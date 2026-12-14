package com.moperator.media

internal const val EVENT_COUNT = 521
internal const val WINDOW_SAMPLES = 15600

/** One mono YAMNet window at 16 kHz, in AudioSet class order. */
expect class SoundModel(model: ByteArray) : AutoCloseable {
    fun run(input: FloatArray, scores: FloatArray)
    override fun close()
}
