package com.moperator.audio

import kotlin.math.pow
import kotlin.math.roundToInt

data class SoundDef(
    val name: String,
    val melodic: Boolean,
    val baseMidi: Int,
    val defA: Float,
    val defB: Float,
)

object Sounds {
    val all = listOf(
        SoundDef("KICK", false, 0, 0.4f, 0.45f),
        SoundDef("SNARE", false, 0, 0.5f, 0.45f),
        SoundDef("C.HAT", false, 0, 0.55f, 0.3f),
        SoundDef("O.HAT", false, 0, 0.5f, 0.4f),
        SoundDef("CLAP", false, 0, 0.5f, 0.4f),
        SoundDef("TOM", false, 0, 0.35f, 0.4f),
        SoundDef("COW", false, 0, 0.5f, 0.3f),
        SoundDef("ZAP", false, 0, 0.5f, 0.4f),
        SoundDef("BASS", true, 24, 0.15f, 0.35f),
        SoundDef("ACID", true, 36, 0.0f, 0.6f),
        SoundDef("PLUCK", true, 48, 0.3f, 0.6f),
        SoundDef("LEAD", true, 60, 0.3f, 0.5f),
        SoundDef("CHORD", true, 48, 0.2f, 0.45f),
        SoundDef("BELL", true, 60, 0.4f, 0.4f),
        SoundDef("SWEEP", false, 0, 0.5f, 0.5f),
        SoundDef("BLIP", true, 60, 0.3f, 0.5f),
    )

    val fxNames = listOf(
        "TAPE STOP", "REVERSE", "HALF SPEED", "LOOP",
        "LOWPASS", "ENVELOPE", "HIPASS", "CHOP",
        "ANALOG", "DIGITAL", "SPECTRAL", "TONAL",
        "DELAY", "SLAP", "FREEZE", "PHASER",
    )

    /** Melodic sounds are quantised to a minor pentatonic scale across three octaves. */
    private val penta = intArrayOf(0, 3, 5, 7, 10)
    private const val NOTE_STEPS = 15

    fun noteIndex(a: Float) = (a.coerceIn(0f, 1f) * (NOTE_STEPS - 1)).roundToInt()

    fun semis(a: Float): Int {
        val i = noteIndex(a)
        return (i / 5) * 12 + penta[i % 5]
    }

    fun freq(baseMidi: Int, a: Float) = 440f * 2f.pow((baseMidi + semis(a) - 69) / 12f)
}
