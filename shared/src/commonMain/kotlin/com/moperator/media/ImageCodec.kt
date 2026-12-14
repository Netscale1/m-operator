package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.platform.File

/** Lossless image files for stored video frames. */
expect object ImageCodec {
    /** Whether lossless WebP can be written; otherwise frames are stored as PNG. */
    val webp: Boolean
    fun write(bitmap: Bitmap, file: File, webp: Boolean)
    fun read(file: File, sampleSize: Int = 1): Bitmap?
    /** Width and height without decoding the pixels, or null when the file is not an image. */
    fun bounds(file: File): Pair<Int, Int>?
}
