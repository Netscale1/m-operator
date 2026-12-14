package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice

class AutoSequenceTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val result = runCatching {
            val type = Class.forName("com.moperator.audio.AutoPatterns")
            val generate = type.getMethod("generate", Song::class.java, Int::class.javaPrimitiveType,
                Clip::class.java, Boolean::class.javaPrimitiveType)
            val clip = Clip("tone", "tone", FloatArray(SR), emptyList(), 30f,
                listOf(Slice(0, SR, Category.TONE, 60f)))
            repeat(2) {
                val choices = type.getConstructor().newInstance()
                fun phrase(): Map<Int, Int> {
                    type.getMethod("reset").invoke(choices)
                    val song = Song()
                    generate.invoke(choices, song, 0, clip, true)
                    return (1..64).mapNotNull { step ->
                        val bits = song.steps[(step - 1) / 16][0][(step - 1) % 16]
                        if (bits == 0) null else step to bits.countTrailingZeroBits() + 1
                    }.toMap()
                }
                // Independent process starts repeat. NEW advances the selection.
                val first = phrase()
                check(first.size == 16 && first[9] == 7 && first[11] == 6 &&
                    first[13] == 5 && first[17] == 7) { "First phrase $first" }
                val second = phrase()
                check(second[1] == 3 && second[3] == 1 && second[7] == 5 &&
                    second[8] == 8) { "Second phrase $second" }
            }
        }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS two projects across two starts")
        })
    }
}
