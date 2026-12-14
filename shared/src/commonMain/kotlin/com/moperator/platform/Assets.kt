package com.moperator.platform

/** Files shipped inside the app (the sound model and its labels). */
expect object Assets {
    fun read(name: String): ByteArray
}
