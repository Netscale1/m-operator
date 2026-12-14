package com.moperator.platform

import android.content.res.AssetManager

actual object Assets {
    /** Set by the activity before anything is read. */
    lateinit var manager: AssetManager

    actual fun read(name: String): ByteArray = manager.open(name).use { it.readBytes() }
}
