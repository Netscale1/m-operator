package com.moperator.media

import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

actual class SoundModel actual constructor(model: ByteArray) : AutoCloseable {
    private val interpreter = Interpreter(
        ByteBuffer.allocateDirect(model.size).order(ByteOrder.nativeOrder()).put(model).apply { rewind() },
        Interpreter.Options().setNumThreads(2))
    private val input = ByteBuffer.allocateDirect(WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())
    private val output = arrayOf(FloatArray(EVENT_COUNT))

    actual fun run(input: FloatArray, scores: FloatArray) {
        require(input.size == WINDOW_SAMPLES && scores.size == EVENT_COUNT)
        this.input.rewind()
        for (v in input) this.input.putFloat(v)
        this.input.rewind()
        interpreter.run(this.input, output)
        output[0].copyInto(scores)
    }

    actual override fun close() = interpreter.close()
}
