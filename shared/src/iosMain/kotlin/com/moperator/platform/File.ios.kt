@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.moperator.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithBytes
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.memcpy

actual class File actual constructor(path: String) {
    val pathname = path

    actual constructor(parent: File, child: String) : this(parent.pathname.trimEnd('/') + "/" + child)

    private val fm get() = NSFileManager.defaultManager

    actual fun exists(): Boolean = fm.fileExistsAtPath(pathname)
    actual fun delete(): Boolean {
        if (!exists()) return false
        if (isDir() && (fm.contentsOfDirectoryAtPath(pathname, null)?.isNotEmpty() == true)) return false
        return fm.removeItemAtPath(pathname, null)
    }
    actual fun mkdirs(): Boolean =
        !exists() && fm.createDirectoryAtPath(pathname, withIntermediateDirectories = true, attributes = null, error = null)
    actual fun length(): Long = (fm.attributesOfItemAtPath(pathname, null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
    actual fun lastModified(): Long =
        ((fm.attributesOfItemAtPath(pathname, null)?.get(NSFileModificationDate) as? NSDate)?.timeIntervalSince1970 ?: 0.0).times(1000).toLong()
    actual fun renameTo(dest: File): Boolean {
        if (dest.exists() && !dest.isDir()) fm.removeItemAtPath(dest.pathname, null)
        return fm.moveItemAtPath(pathname, dest.pathname, null)
    }
    actual fun listFiles(): Array<File>? =
        if (!isDir()) null
        else fm.contentsOfDirectoryAtPath(pathname, null)?.map { File(this, it as String) }?.toTypedArray()

    internal fun isDir(): Boolean = memScoped {
        val dir = alloc<BooleanVar>()
        fm.fileExistsAtPath(pathname, dir.ptr) && dir.value
    }

    override fun equals(other: Any?) = other is File && other.pathname == pathname
    override fun hashCode() = pathname.hashCode()
    override fun toString() = pathname
}

actual val File.name: String get() = pathname.trimEnd('/').substringAfterLast('/')
actual val File.path: String get() = pathname
actual val File.isDirectory: Boolean get() = isDir()
actual val File.parentFile: File? get() = pathname.trimEnd('/').substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { File(it) }

actual fun File.readText(): String = readBytes().decodeToString()
actual fun File.writeText(text: String) = writeBytes(text.encodeToByteArray())

@OptIn(ExperimentalForeignApi::class)
actual fun File.readBytes(): ByteArray {
    val data = NSData.dataWithContentsOfFile(pathname) ?: throw IllegalStateException("Cannot read $pathname")
    val size = data.length.toInt()
    return ByteArray(size).apply { if (size > 0) usePinned { memcpy(it.addressOf(0), data.bytes, data.length) } }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun File.writeBytes(bytes: ByteArray) {
    val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) }
    check(data.writeToFile(pathname, atomically = false)) { "Cannot write $pathname" }
}

actual fun File.deleteRecursively(): Boolean =
    !exists() || platform.Foundation.NSFileManager.defaultManager.removeItemAtPath(pathname, null)

actual fun File.copyRecursively(target: File): Boolean {
    if (!exists()) throw IllegalStateException("Missing $pathname")
    if (target.exists()) {
        if (!isDir()) throw IllegalStateException("${target.pathname} already exists")
        return listFiles().orEmpty().all { it.copyRecursively(File(target, it.name)) }
    }
    target.parentFile?.mkdirs()
    return platform.Foundation.NSFileManager.defaultManager.copyItemAtPath(pathname, target.pathname, null)
}

actual fun File.copyTo(target: File, overwrite: Boolean): File {
    if (target.exists()) {
        check(overwrite) { "${target.pathname} already exists" }
        target.deleteRecursively()
    }
    check(platform.Foundation.NSFileManager.defaultManager.copyItemAtPath(pathname, target.pathname, null)) { "Cannot copy $pathname" }
    return target
}
