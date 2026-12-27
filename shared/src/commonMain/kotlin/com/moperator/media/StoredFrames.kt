package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.gfx.hasAlpha
import com.moperator.gfx.height
import com.moperator.gfx.readPixels
import com.moperator.gfx.width
import com.moperator.platform.File
import com.moperator.platform.Lock
import com.moperator.platform.copyTo
import com.moperator.platform.deleteRecursively
import com.moperator.platform.extension
import com.moperator.platform.name
import com.moperator.platform.withLock
import kotlin.random.Random

/**
 * The recently displayed images of every clip. A pattern shows the same ones at each turn, about sixty at 120 bpm,
 * and reading one from its file costs more than everything else done to it.
 */
internal object FrameMemory {
    private const val LIMIT = 64L shl 20
    private data class Key(val clip: Any, val index: Int)
    private val images = LinkedHashMap<Key, Bitmap>()
    private var bytes = 0L
    private val lock = Lock()

    private val Bitmap.size get() = width.toLong() * height * 4

    fun get(clip: Any, index: Int): Bitmap? = lock.withLock {
        val key = Key(clip, index)
        images.remove(key)?.also { images[key] = it }
    }

    fun put(clip: Any, index: Int, image: Bitmap): Unit = lock.withLock {
        images.put(Key(clip, index), image)?.let { bytes -= it.size }
        bytes += image.size
        while (bytes > LIMIT && images.size > 1) images.remove(images.keys.first())?.let { bytes -= it.size }
    }

    fun clear(): Unit = lock.withLock { images.clear(); bytes = 0 }
}

/** Video frames on disk, with only the recently displayed images in memory. */
internal class StoredFrames(
    private var directory: File,
    count: Int,
    val format: String = "png",
    private var temporary: Boolean = false,
    override val fps: Float = Analyzer.FPS,
    private val playbackLimit: Int = Int.MAX_VALUE,
) : AbstractList<Bitmap>(), FrameStore {
    override var size = count; private set
    override val playableFrames get() = playbackLimit.coerceIn(0, size)
    // This list compares by its images, so [FrameMemory] knows it by this instead.
    private val identity = Any()
    private val lock = Lock()

    private fun file(index: Int) = frameFile(directory, index, format)

    override fun get(index: Int): Bitmap = lock.withLock {
        if (index !in 0 until size) throw IndexOutOfBoundsException("Frame $index of $size")
        FrameMemory.get(identity, index) ?: checkNotNull(ImageCodec.read(file(index))) {
            "Could not read video frame $index"
        }.also { FrameMemory.put(identity, index, it) }
    }

    fun append(bitmap: Bitmap) {
        var webp = ImageCodec.webp && format == "webp"
        // Android's WebP decoder can round translucent pixels differently from PNG.
        if (webp && bitmap.hasAlpha()) webp = bitmap.readPixels().all { it ushr 24 == 255 }
        val suffix = if (format == "webp" && !webp) "png" else format
        ImageCodec.write(bitmap, File(directory, name(size, suffix)), webp)
        size++
    }

    fun saveTo(destination: File): Unit = lock.withLock {
        if (directory == destination) return
        for (i in indices) {
            val source = file(i)
            source.copyTo(File(destination, source.name), overwrite = true)
            if (format == "webp") {
                val other = File(destination, name(i, if (source.extension == "png") "webp" else "png"))
                check(!other.exists() || other.delete()) { "Could not replace video frame $i" }
            }
        }
        discardTemporary()
        directory = destination
    }

    fun discardTemporary() {
        if (temporary) directory.deleteRecursively()
        temporary = false
    }

    companion object {
        fun name(index: Int, format: String) = "f" + index.toString().padStart(3, '0') + "." + format

        fun frameFile(directory: File, index: Int, format: String): File {
            val preferred = File(directory, name(index, format))
            return if (format == "webp" && !preferred.exists()) File(directory, name(index, "png")) else preferred
        }

        fun temporary(parent: File, fps: Float = Analyzer.FPS, playbackLimit: Int = Int.MAX_VALUE): StoredFrames {
            var dir: File
            do dir = File(parent, "video-frames-" + Random.nextLong().toULong()) while (dir.exists())
            check(dir.mkdirs()) { "Could not create frame directory" }
            return StoredFrames(dir, 0, format = if (ImageCodec.webp) "webp" else "png", temporary = true, fps = fps, playbackLimit = playbackLimit)
        }

        fun load(directory: File, count: Int, format: String): StoredFrames {
            require(count >= 0 && format in listOf("png", "jpg", "webp"))
            val frames = StoredFrames(directory, count, format)
            for (i in frames.indices) checkNotNull(ImageCodec.bounds(frames.file(i))) { "Missing video frame $i" }
            return frames
        }
    }
}
