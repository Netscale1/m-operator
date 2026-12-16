package com.moperator.media

/** Row-major linear projection of the public audio embedding, followed by intercepts. */
internal class DrumFamily(bytes: ByteArray) {
    private val instruments = listOf(SoundKind.CLAP, SoundKind.CYMBAL, SoundKind.HIHAT,
        SoundKind.KICK, SoundKind.SNARE, SoundKind.TOM)
    private val columns = instruments.size
    private val coefficients = FloatArray(columns * (EMBEDDING_SIZE + 1))

    init {
        require(bytes.size == coefficients.size * Float.SIZE_BYTES)
        for (i in coefficients.indices) {
            var bits = 0
            repeat(4) { n -> bits = bits or ((bytes[4 * i + n].toInt() and 255) shl (8 * n)) }
            coefficients[i] = Float.fromBits(bits)
            require(coefficients[i].isFinite())
        }
    }

    fun predict(features: FloatArray): SoundKind {
        require(features.size == EMBEDDING_SIZE)
        val index = instruments.indices.maxBy { col ->
            var score = coefficients[columns * features.size + col]
            for (row in features.indices) score += features[row] * coefficients[row * columns + col]
            score
        }
        return instruments[index]
    }
}
