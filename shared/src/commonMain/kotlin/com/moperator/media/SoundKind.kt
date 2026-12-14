package com.moperator.media

/** Stable names are persisted; the six broad categories remain compatible with older projects. */
enum class SoundKind(val category: Int, val melodic: Boolean = false) {
    UNKNOWN(Category.NOISE), INSTRUMENT(Category.TONE, true),
    CLAP(Category.HIT), CYMBAL(Category.HIGH), HIHAT(Category.HIGH), KICK(Category.LOW),
    SNARE(Category.HIT), TOM(Category.HIT), EXPLOSION(Category.LOW),
    WHISTLE(Category.TONE, true), HORN(Category.TONE, true), SINGING(Category.VOICE, true),
    ANIMAL(Category.NOISE), BELL(Category.TONE, true), SCRATCH(Category.NOISE), VEHICLE(Category.NOISE),
    SPEECH(Category.VOICE, true), CHOIR(Category.VOICE, true), TRUMPET(Category.TONE, true),
    SHAKER(Category.HIGH), TAMBOURINE(Category.HIGH), SAW(Category.NOISE), HAMMER(Category.HIT),
    TRAFFIC(Category.NOISE), PING(Category.NOISE), BUZZ(Category.NOISE), SWITCH(Category.NOISE),
    BEEP(Category.NOISE), POP(Category.HIT), PERCUSSION(Category.HIT);
}
