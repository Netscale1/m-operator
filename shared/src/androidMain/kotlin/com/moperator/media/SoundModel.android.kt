package com.moperator.media

import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

actual class SoundModel actual constructor(model: ByteArray) : AutoCloseable {
    private val interpreter = Interpreter(
        ByteBuffer.allocateDirect(model.size).order(ByteOrder.nativeOrder()).put(model).apply { rewind() },
        Interpreter.Options().setNumThreads(2))
    private val input = ByteBuffer.allocateDirect(WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())

    // Outputs are found by size, so graphs that add extra heads keep the same scores.
    private val sizes = IntArray(interpreter.outputTensorCount) { interpreter.getOutputTensor(it).numElements() }
    private val scoreIndex = sizes.indexOf(EVENT_COUNT).also { require(it >= 0) { "No event output" } }
    private val embeddingIndex = sizes.indexOf(EMBEDDING_SIZE)
    private val outputs = sizes.map { arrayOf(FloatArray(it)) }
    actual val hasEmbedding = embeddingIndex >= 0

    actual fun run(input: FloatArray, scores: FloatArray) = invoke(input, scores, null)

    actual fun run(input: FloatArray, scores: FloatArray, embedding: FloatArray) = invoke(input, scores, embedding)

    private fun invoke(input: FloatArray, scores: FloatArray, embedding: FloatArray?) {
        require(input.size == WINDOW_SAMPLES && scores.size == EVENT_COUNT)
        this.input.rewind()
        for (v in input) this.input.putFloat(v)
        this.input.rewind()
        if (outputs.size == 1) {
            interpreter.run(this.input, outputs[0])
        } else {
            interpreter.runForMultipleInputsOutputs(arrayOf(this.input), outputs.indices.associateWith { outputs[it] })
        }
        outputs[scoreIndex][0].copyInto(scores)
        if (embedding != null && hasEmbedding) {
            require(embedding.size == EMBEDDING_SIZE)
            outputs[embeddingIndex][0].copyInto(embedding)
        }
    }

    actual override fun close() = interpreter.close()
}
