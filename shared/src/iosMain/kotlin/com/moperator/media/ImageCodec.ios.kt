package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.platform.File
import com.moperator.platform.readBytes
import com.moperator.platform.writeBytes
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

actual object ImageCodec {
    actual val webp: Boolean get() = false

    actual fun write(bitmap: Bitmap, file: File, webp: Boolean) {
        val data = Image.makeFromBitmap(bitmap.native).encodeToData(EncodedImageFormat.PNG, 100)
            ?: throw IllegalStateException("Could not encode video frame")
        file.writeBytes(data.bytes)
    }

    actual fun read(file: File, sampleSize: Int): Bitmap? = runCatching {
        val codec = Codec.makeFromData(Data.makeFromBytes(file.readBytes()))
        val full = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(codec.width, codec.height, false) }
        codec.readPixels(full)
        if (sampleSize <= 1) Bitmap(full) else {
            val w = codec.width / sampleSize
            val h = codec.height / sampleSize
            val small = com.moperator.gfx.createBitmap(w, h)
            com.moperator.gfx.canvasFor(small).drawBitmap(Bitmap(full), null, com.moperator.gfx.RectF(0f, 0f, w.toFloat(), h.toFloat()), null)
            full.close()
            small
        }
    }.getOrNull()

    actual fun bounds(file: File): Pair<Int, Int>? = runCatching {
        val codec = Codec.makeFromData(Data.makeFromBytes(file.readBytes()))
        codec.width to codec.height
    }.getOrNull()
}
