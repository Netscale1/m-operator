package com.moperator.platform

import platform.Foundation.NSBundle

actual object Assets {
    actual fun read(name: String): ByteArray {
        val path = NSBundle.mainBundle.pathForResource(name.substringBeforeLast('.'), name.substringAfterLast('.'))
            ?: throw IllegalStateException("Missing asset $name")
        return File(path).readBytes()
    }
}
