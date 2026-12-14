package com.moperator.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.io.File

actual object ImageCodec {
    actual val webp: Boolean get() = Build.VERSION.SDK_INT >= 30

    actual fun write(bitmap: Bitmap, file: File, webp: Boolean) {
        val compression = if (Build.VERSION.SDK_INT >= 30 && webp)
            Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG
        // Lossless WebP quality controls encoding effort; zero keeps every pixel at minimum cost.
        file.outputStream().use { check(bitmap.compress(compression, 0, it)) }
    }

    actual fun read(file: File, sampleSize: Int): Bitmap? =
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sampleSize })

    actual fun bounds(file: File): Pair<Int, Int>? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) options.outWidth to options.outHeight else null
    }
}
