package com.moperator.platform

/** A path on the device's storage: java.io.File itself on Android, a Foundation-backed path on iOS. */
expect class File(path: String) {
    constructor(parent: File, child: String)
    fun exists(): Boolean
    fun delete(): Boolean
    fun mkdirs(): Boolean
    fun length(): Long
    fun lastModified(): Long
    fun renameTo(dest: File): Boolean
    fun listFiles(): Array<File>?
}

expect val File.name: String
expect val File.path: String
expect val File.isDirectory: Boolean
expect val File.parentFile: File?
expect fun File.readText(): String
expect fun File.writeText(text: String)
expect fun File.readBytes(): ByteArray
expect fun File.writeBytes(bytes: ByteArray)
expect fun File.deleteRecursively(): Boolean
expect fun File.copyRecursively(target: File): Boolean
expect fun File.copyTo(target: File, overwrite: Boolean = false): File

val File.nameWithoutExtension: String get() = name.substringBeforeLast(".")
val File.extension: String get() = name.substringAfterLast('.', "")
