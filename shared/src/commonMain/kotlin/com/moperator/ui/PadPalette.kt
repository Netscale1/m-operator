package com.moperator.ui

import kotlin.random.Random

internal object PadPalette {
    fun create(random: Random = Random.Default): Array<IntArray> {
        var previous = 12
        return Array(4) {
            IntArray(16) {
                val picked = random.nextInt(12)
                (if (picked == previous) (previous + 2) % 12 else picked).also { previous = it }
            }
        }
    }
}
