package com.moperator.gfx

/**
 * The 2D drawing used by the pictograms, labels and video frames, shaped like android.graphics so the
 * drawing code is shared: on Android every call goes straight to android.graphics, on iOS to Skia (the
 * engine under Android's canvas).
 */
enum class PaintStyle { FILL, STROKE, FILL_AND_STROKE }
enum class PaintCap { BUTT, ROUND, SQUARE }
enum class PaintJoin { MITER, ROUND, BEVEL }
enum class PaintAlign { LEFT, CENTER, RIGHT }
enum class Blend { SRC_OVER, MULTIPLY, DST_OUT }

class RectF(var left: Float = 0f, var top: Float = 0f, var right: Float = 0f, var bottom: Float = 0f) {
    fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom
    }
    fun width() = right - left
    fun height() = bottom - top
    fun centerX() = (left + right) / 2
    fun centerY() = (top + bottom) / 2
}

class Rect(var left: Int = 0, var top: Int = 0, var right: Int = 0, var bottom: Int = 0) {
    fun set(left: Int, top: Int, right: Int, bottom: Int) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom
    }
    fun width() = right - left
    fun height() = bottom - top
}

expect class Typeface

/** A typeface from font file bytes. */
expect fun typefaceFrom(bytes: ByteArray, name: String): Typeface

expect object Typefaces {
    val SANS_SERIF: Typeface
    val DEFAULT_BOLD: Typeface
    val SANS_SERIF_BOLD: Typeface
    val MONOSPACE_BOLD: Typeface
    fun bold(base: Typeface): Typeface
}

expect class Paint(antiAlias: Boolean = false) {
    var color: Int
    var alpha: Int
    var style: PaintStyle
    var strokeWidth: Float
    var strokeCap: PaintCap
    var strokeJoin: PaintJoin
    var textSize: Float
    var typeface: Typeface
    var textAlign: PaintAlign
    var textScaleX: Float
    var letterSpacing: Float
    var isAntiAlias: Boolean
    var isFilterBitmap: Boolean
    var blend: Blend
    /** A 4x5 colour matrix as Android's ColorMatrix (offsets in 0..255), or null. */
    var colorMatrix: FloatArray?
    fun measureText(text: String): Float
    fun getTextBounds(text: String, start: Int, end: Int, bounds: Rect)
}

expect class Path() {
    fun moveTo(x: Float, y: Float)
    fun lineTo(x: Float, y: Float)
    fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)
    fun close()
    fun reset()
    fun arcTo(oval: RectF, startAngle: Float, sweepAngle: Float, forceMoveTo: Boolean)
}

/** A raster image in ARGB_8888 (android.graphics.Bitmap itself on Android, so frames pass to the platform as they are). */
expect class Bitmap

expect val Bitmap.width: Int
expect val Bitmap.height: Int
/** All pixels as unpremultiplied ARGB ints, row by row. */
expect fun Bitmap.readPixels(): IntArray
expect fun Bitmap.writePixels(pixels: IntArray)
expect fun Bitmap.recycle()
expect fun Bitmap.hasAlpha(): Boolean

expect fun createBitmap(width: Int, height: Int): Bitmap

expect class Canvas {
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, paint: Paint)
    fun drawPath(path: Path, paint: Paint)
    fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint)
    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint)
    fun drawRect(rect: RectF, paint: Paint)
    fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint)
    fun drawOval(rect: RectF, paint: Paint)
    fun drawArc(oval: RectF, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint)
    fun drawText(text: String, x: Float, y: Float, paint: Paint)
    fun drawColor(color: Int)
    fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?)
    fun save(): Int
    fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int
    fun restore()
    fun restoreToCount(count: Int)
    fun translate(dx: Float, dy: Float)
    fun scale(sx: Float, sy: Float)
    fun rotate(degrees: Float, px: Float, py: Float)
}

/** The image for Compose drawing. */
expect fun Bitmap.asImageBitmap(): androidx.compose.ui.graphics.ImageBitmap

/** A canvas that draws into [bitmap]. */
expect fun canvasFor(bitmap: Bitmap): Canvas

/** The shared canvas over a Compose canvas (drawIntoCanvas { it.gfx() }). */
expect fun androidx.compose.ui.graphics.Canvas.gfx(): Canvas

/** An opaque 16-bit (RGB_565) image, for frames drawn without transparency. */
expect fun createOpaqueBitmap(width: Int, height: Int): Bitmap
