package com.moperator.media

internal const val EVENT_COUNT = 521
internal const val WINDOW_SAMPLES = 15600
internal const val EMBEDDING_SIZE = 1024

/** One mono YAMNet window at 16 kHz, in AudioSet class order. */
expect class SoundModel(model: ByteArray) : AutoCloseable {
    /** True when the graph also outputs the 1024-value window embedding. */
    val hasEmbedding: Boolean
    fun run(input: FloatArray, scores: FloatArray)
    /** Like [run], also filling [embedding] when [hasEmbedding]. */
    fun run(input: FloatArray, scores: FloatArray, embedding: FloatArray)
    override fun close()
}
