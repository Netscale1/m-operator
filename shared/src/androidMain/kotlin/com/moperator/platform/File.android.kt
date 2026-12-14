@file:Suppress("EXTENSION_SHADOWED_BY_MEMBER")

package com.moperator.platform

import kotlin.io.copyRecursively as ioCopyRecursively
import kotlin.io.copyTo as ioCopyTo
import kotlin.io.deleteRecursively as ioDeleteRecursively
import kotlin.io.readBytes as ioReadBytes
import kotlin.io.readText as ioReadText
import kotlin.io.writeBytes as ioWriteBytes
import kotlin.io.writeText as ioWriteText

actual typealias File = java.io.File

actual val File.name: String get() = getName()
actual val File.path: String get() = getPath()
actual val File.isDirectory: Boolean get() = isDirectory()
actual val File.parentFile: File? get() = getParentFile()
actual fun File.readText(): String = ioReadText()
actual fun File.writeText(text: String) = ioWriteText(text)
actual fun File.readBytes(): ByteArray = ioReadBytes()
actual fun File.writeBytes(bytes: ByteArray) = ioWriteBytes(bytes)
actual fun File.deleteRecursively(): Boolean = ioDeleteRecursively()
actual fun File.copyRecursively(target: File): Boolean = ioCopyRecursively(target)
actual fun File.copyTo(target: File, overwrite: Boolean): File = ioCopyTo(target, overwrite)
