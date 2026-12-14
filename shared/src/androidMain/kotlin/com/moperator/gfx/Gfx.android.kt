package com.moperator.gfx

import androidx.compose.ui.graphics.asImageBitmap as composeImage
import androidx.compose.ui.graphics.nativeCanvas

actual typealias Typeface = android.graphics.Typeface

actual fun typefaceFrom(bytes: ByteArray, name: String): Typeface {
    // The temporary directory is the app's cache directory on Android.
    val file = java.io.File(System.getProperty("java.io.tmpdir"), name).apply { writeBytes(bytes) }
    return android.graphics.Typeface.createFromFile(file)
}

actual object Typefaces {
    actual val SANS_SERIF: Typeface = android.graphics.Typeface.SANS_SERIF
    actual val DEFAULT_BOLD: Typeface = android.graphics.Typeface.DEFAULT_BOLD
    actual val SANS_SERIF_BOLD: Typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
    actual val MONOSPACE_BOLD: Typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
    actual fun bold(base: Typeface): Typeface = android.graphics.Typeface.create(base, android.graphics.Typeface.BOLD)
}

actual class Paint actual constructor(antiAlias: Boolean) {
    val native = android.graphics.Paint(if (antiAlias) android.graphics.Paint.ANTI_ALIAS_FLAG else 0)
    actual var color: Int get() = native.color; set(v) { native.color = v }
    actual var alpha: Int get() = native.alpha; set(v) { native.alpha = v }
    actual var style: PaintStyle
        get() = PaintStyle.entries[native.style.ordinal]
        set(v) { native.style = android.graphics.Paint.Style.entries[v.ordinal] }
    actual var strokeWidth: Float get() = native.strokeWidth; set(v) { native.strokeWidth = v }
    actual var strokeCap: PaintCap
        get() = PaintCap.entries[native.strokeCap.ordinal]
        set(v) { native.strokeCap = android.graphics.Paint.Cap.entries[v.ordinal] }
    actual var strokeJoin: PaintJoin
        get() = PaintJoin.entries[native.strokeJoin.ordinal]
        set(v) { native.strokeJoin = android.graphics.Paint.Join.entries[v.ordinal] }
    actual var textSize: Float get() = native.textSize; set(v) { native.textSize = v }
    actual var typeface: Typeface get() = native.typeface ?: android.graphics.Typeface.DEFAULT; set(v) { native.typeface = v }
    actual var textAlign: PaintAlign
        get() = PaintAlign.entries[native.textAlign.ordinal]
        set(v) { native.textAlign = android.graphics.Paint.Align.entries[v.ordinal] }
    actual var textScaleX: Float get() = native.textScaleX; set(v) { native.textScaleX = v }
    actual var letterSpacing: Float get() = native.letterSpacing; set(v) { native.letterSpacing = v }
    actual var isAntiAlias: Boolean get() = native.isAntiAlias; set(v) { native.isAntiAlias = v }
    actual var isFilterBitmap: Boolean get() = native.isFilterBitmap; set(v) { native.isFilterBitmap = v }
    actual var blend: Blend = Blend.SRC_OVER
        set(v) {
            field = v
            native.blendMode = when (v) {
                Blend.SRC_OVER -> null
                Blend.MULTIPLY -> android.graphics.BlendMode.MULTIPLY
                Blend.DST_OUT -> android.graphics.BlendMode.DST_OUT
            }
        }
    actual var colorMatrix: FloatArray? = null
        set(v) { field = v; native.colorFilter = v?.let { android.graphics.ColorMatrixColorFilter(it) } }
    actual fun measureText(text: String): Float = native.measureText(text)
    actual fun getTextBounds(text: String, start: Int, end: Int, bounds: Rect) {
        val r = android.graphics.Rect()
        native.getTextBounds(text, start, end, r)
        bounds.set(r.left, r.top, r.right, r.bottom)
    }
}

actual class Path actual constructor() {
    val native = android.graphics.Path()
    actual fun moveTo(x: Float, y: Float) = native.moveTo(x, y)
    actual fun lineTo(x: Float, y: Float) = native.lineTo(x, y)
    actual fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) = native.quadTo(x1, y1, x2, y2)
    actual fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = native.cubicTo(x1, y1, x2, y2, x3, y3)
    actual fun close() = native.close()
    actual fun reset() = native.reset()
    actual fun arcTo(oval: RectF, startAngle: Float, sweepAngle: Float, forceMoveTo: Boolean) =
        native.arcTo(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, forceMoveTo)
}

actual typealias Bitmap = android.graphics.Bitmap

@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
actual val Bitmap.width: Int get() = getWidth()
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
actual val Bitmap.height: Int get() = getHeight()
actual fun Bitmap.readPixels(): IntArray = IntArray(getWidth() * getHeight()).also { getPixels(it, 0, getWidth(), 0, 0, getWidth(), getHeight()) }
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
actual fun Bitmap.recycle() = recycle()
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
actual fun Bitmap.hasAlpha(): Boolean = hasAlpha()
actual fun Bitmap.writePixels(pixels: IntArray) = setPixels(pixels, 0, getWidth(), 0, 0, getWidth(), getHeight())

actual fun createBitmap(width: Int, height: Int): Bitmap =
    android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)

private fun RectF.n() = android.graphics.RectF(left, top, right, bottom)

actual class Canvas(val native: android.graphics.Canvas) {
    actual fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, paint: Paint) = native.drawLine(x0, y0, x1, y1, paint.native)
    actual fun drawPath(path: Path, paint: Paint) = native.drawPath(path.native, paint.native)
    actual fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) = native.drawCircle(cx, cy, radius, paint.native)
    actual fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = native.drawRect(left, top, right, bottom, paint.native)
    actual fun drawRect(rect: RectF, paint: Paint) = native.drawRect(rect.left, rect.top, rect.right, rect.bottom, paint.native)
    actual fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) =
        native.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint.native)
    actual fun drawOval(rect: RectF, paint: Paint) = native.drawOval(rect.left, rect.top, rect.right, rect.bottom, paint.native)
    actual fun drawArc(oval: RectF, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) =
        native.drawArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, useCenter, paint.native)
    actual fun drawText(text: String, x: Float, y: Float, paint: Paint) = native.drawText(text, x, y, paint.native)
    actual fun drawColor(color: Int) = native.drawColor(color)
    actual fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) =
        native.drawBitmap(bitmap, src?.let { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }, dst.n(), paint?.native)
    actual fun save(): Int = native.save()
    actual fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int = native.saveLayer(left, top, right, bottom, paint?.native)
    actual fun restore() = native.restore()
    actual fun restoreToCount(count: Int) = native.restoreToCount(count)
    actual fun translate(dx: Float, dy: Float) = native.translate(dx, dy)
    actual fun scale(sx: Float, sy: Float) = native.scale(sx, sy)
    actual fun rotate(degrees: Float, px: Float, py: Float) = native.rotate(degrees, px, py)
}

actual fun Bitmap.asImageBitmap(): androidx.compose.ui.graphics.ImageBitmap = composeImage()

actual fun canvasFor(bitmap: Bitmap): Canvas = Canvas(android.graphics.Canvas(bitmap))

actual fun androidx.compose.ui.graphics.Canvas.gfx(): Canvas = Canvas(nativeCanvas)

actual fun createOpaqueBitmap(width: Int, height: Int): Bitmap =
    android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.RGB_565)
