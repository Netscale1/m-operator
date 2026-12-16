package com.moperator.media

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Accelerate.CblasNoTrans
import platform.Accelerate.CblasRowMajor
import platform.Accelerate.CblasTrans
import platform.Accelerate.cblas_sgemm

/** The same graph as Android's LiteRT model, run by the shared float interpreter with Accelerate's BLAS. */
@OptIn(ExperimentalForeignApi::class)
actual class SoundModel actual constructor(model: ByteArray) : AutoCloseable {
    private val graph = TinyLite(model) { a, b, c, m, n, k ->
        a.usePinned { pa -> b.usePinned { pb -> c.usePinned { pc ->
            cblas_sgemm(CblasRowMajor, CblasNoTrans, CblasTrans, m, n, k, 1f, pa.addressOf(0), k, pb.addressOf(0), k, 0f, pc.addressOf(0), n)
        } } }
    }

    actual val hasEmbedding = graph.outputCount > 1 && graph.outputSize(1) == EMBEDDING_SIZE

    actual fun run(input: FloatArray, scores: FloatArray) = graph.run(input, scores)

    actual fun run(input: FloatArray, scores: FloatArray, embedding: FloatArray) =
        graph.run(input, scores, embedding.takeIf { hasEmbedding })

    actual override fun close() {}
}
