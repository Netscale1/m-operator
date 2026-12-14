package com.moperator.gfx

import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.RRect
import org.jetbrains.skia.TextBlob

/**
 * A Skia face; [fakeBold] is Android's synthetic bold for faces without a bold weight, and [metrics] the
 * advances Android gives the same font, when the app ships them.
 */
actual class Typeface(val skia: org.jetbrains.skia.Typeface, val fakeBold: Boolean = false, val metrics: AndroidMetrics? = null)

private fun face(bytes: ByteArray) = FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))!!

actual fun typefaceFrom(bytes: ByteArray, name: String): Typeface = Typeface(face(bytes), metrics = AndroidMetrics.of(name.substringBefore('.')))

/** Android's system faces, from the copies bundled with the app: Roboto (variable) and Droid Sans Mono. */
actual object Typefaces {
    private val roboto by lazy { face(com.moperator.platform.Assets.read("Roboto-Regular.ttf")) }
    private fun weight(w: Float) = Typeface(roboto.makeClone(arrayOf(
        org.jetbrains.skia.FontVariation("ital", 0f), org.jetbrains.skia.FontVariation("wdth", 100f), org.jetbrains.skia.FontVariation("wght", w))), metrics = AndroidMetrics.of("roboto${w.toInt()}"))

    actual val SANS_SERIF: Typeface by lazy { weight(400f) }
    actual val DEFAULT_BOLD: Typeface by lazy { weight(700f) }
    actual val SANS_SERIF_BOLD: Typeface get() = DEFAULT_BOLD
    actual val MONOSPACE_BOLD: Typeface by lazy { Typeface(face(com.moperator.platform.Assets.read("DroidSansMono.ttf")), fakeBold = true, metrics = AndroidMetrics.of("mono")) }
    actual fun bold(base: Typeface): Typeface =
        if (base === SANS_SERIF || base === DEFAULT_BOLD) DEFAULT_BOLD else Typeface(base.skia, fakeBold = true, metrics = base.metrics)
}

actual class Paint actual constructor(antiAlias: Boolean) {
    val native = org.jetbrains.skia.Paint().apply { isAntiAlias = antiAlias }
    actual var color: Int get() = native.color; set(v) { native.color = v }
    actual var alpha: Int get() = native.alpha; set(v) { native.alpha = v }
    actual var style: PaintStyle = PaintStyle.FILL
        set(v) {
            field = v
            native.mode = when (v) {
                PaintStyle.FILL -> PaintMode.FILL
                PaintStyle.STROKE -> PaintMode.STROKE
                PaintStyle.FILL_AND_STROKE -> PaintMode.STROKE_AND_FILL
            }
        }
    actual var strokeWidth: Float get() = native.strokeWidth; set(v) { native.strokeWidth = v }
    actual var strokeCap: PaintCap = PaintCap.BUTT
        set(v) { field = v; native.strokeCap = PaintStrokeCap.entries[v.ordinal] }
    actual var strokeJoin: PaintJoin = PaintJoin.MITER
        set(v) { field = v; native.strokeJoin = PaintStrokeJoin.entries[v.ordinal] }
    actual var textSize: Float = 12f
    actual var typeface: Typeface = Typefaces.SANS_SERIF
    actual var textAlign: PaintAlign = PaintAlign.LEFT
    actual var textScaleX: Float = 1f
    actual var letterSpacing: Float = 0f
    actual var isAntiAlias: Boolean get() = native.isAntiAlias; set(v) { native.isAntiAlias = v }
    actual var isFilterBitmap: Boolean = true
    actual var blend: Blend = Blend.SRC_OVER
        set(v) {
            field = v
            native.blendMode = when (v) {
                Blend.SRC_OVER -> BlendMode.SRC_OVER
                Blend.MULTIPLY -> BlendMode.MULTIPLY
                Blend.DST_OUT -> BlendMode.DST_OUT
            }
        }

    actual var colorMatrix: FloatArray? = null
        set(v) {
            field = v
            native.colorFilter = v?.let { m ->
                // Skia's offsets are in 0..1 where Android's are in 0..255.
                org.jetbrains.skia.ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(FloatArray(20) { i -> if (i % 5 == 4) m[i] / 255f else m[i] }))
            }
        }

    internal fun font() = Font(typeface.skia, textSize).apply {
        scaleX = textScaleX
        edging = if (native.isAntiAlias) FontEdging.ANTI_ALIAS else FontEdging.ALIAS
        isEmboldened = this@Paint.typeface.fakeBold
        // Android paints without SUBPIXEL_TEXT_FLAG, so glyphs sit on whole pixels.
        isSubpixel = false
    }

    /** The pen position of every glyph and the total advance, Android-style letter spacing included. */
    internal fun layout(text: String): Triple<Font, ShortArray, FloatArray> {
        val font = font()
        val glyphs = font.getStringGlyphs(text)
        // ...and advance as Android measures them: whole pixels at the floored size, kerned inside words.
        val metrics = typeface.metrics
        val ppem = metrics?.ppem(textSize, textScaleX) ?: 0
        val android = if (metrics != null && glyphs.size == text.length) metrics.advances(text, ppem) else null
        val own = font.getWidths(glyphs)
        val widths = own.mapIndexed { i, w ->
            android?.get(i)?.takeUnless { it.isNaN() } ?: kotlin.math.round(if (metrics != null) w * ppem / (textSize * textScaleX) else w)
        }
        val spacing = letterSpacing * kotlin.math.floor(textSize)
        val xs = FloatArray(glyphs.size + 1)
        var x = spacing / 2
        for (i in glyphs.indices) { xs[i] = x; x += widths[i] + spacing }
        xs[glyphs.size] = x - spacing / 2 + (if (glyphs.isEmpty()) -spacing / 2 else spacing / 2)
        return Triple(font, glyphs, xs)
    }

    /** Rounded up, as Android's Paint.measureText returns it. */
    actual fun measureText(text: String): Float =
        if (text.isEmpty()) 0f else kotlin.math.ceil(layout(text).third.last())

    actual fun getTextBounds(text: String, start: Int, end: Int, bounds: Rect) {
        val r = font().measureText(text.substring(start, end), native)
        bounds.set(kotlin.math.floor(r.left).toInt(), kotlin.math.floor(r.top).toInt(),
            kotlin.math.ceil(r.right).toInt(), kotlin.math.ceil(r.bottom).toInt())
    }
}

actual class Path actual constructor() {
    private val builder = org.jetbrains.skia.PathBuilder()
    private var built: org.jetbrains.skia.Path? = null
    /** The immutable Skia path for the commands so far. */
    val native: org.jetbrains.skia.Path get() = built ?: builder.snapshot().also { built = it }
    actual fun moveTo(x: Float, y: Float) { built = null; builder.moveTo(x, y) }
    actual fun lineTo(x: Float, y: Float) { built = null; builder.lineTo(x, y) }
    actual fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) { built = null; builder.quadTo(x1, y1, x2, y2) }
    actual fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) { built = null; builder.cubicTo(x1, y1, x2, y2, x3, y3) }
    actual fun close() { built = null; builder.closePath() }
    actual fun reset() { built = null; builder.reset() }
    actual fun arcTo(oval: RectF, startAngle: Float, sweepAngle: Float, forceMoveTo: Boolean) {
        built = null; builder.arcTo(oval.n(), startAngle, sweepAngle, forceMoveTo)
    }
}

private fun RectF.n() = org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom)

/** Pixels laid out as Android's ARGB_8888 ints (BGRA bytes on little-endian iOS), unpremultiplied at the edges. */
actual class Bitmap(val native: org.jetbrains.skia.Bitmap) {
    private val info get() = ImageInfo(native.width, native.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)

    fun getPixels(): IntArray {
        val bytes = native.readPixels(info, width * 4, 0, 0) ?: return IntArray(width * height)
        return IntArray(width * height) { i ->
            val o = i * 4
            (bytes[o].toInt() and 255) or ((bytes[o + 1].toInt() and 255) shl 8) or
                ((bytes[o + 2].toInt() and 255) shl 16) or ((bytes[o + 3].toInt() and 255) shl 24)
        }
    }

    fun setPixels(pixels: IntArray) {
        val bytes = ByteArray(pixels.size * 4)
        for (i in pixels.indices) {
            val p = pixels[i]; val o = i * 4
            bytes[o] = p.toByte(); bytes[o + 1] = (p shr 8).toByte(); bytes[o + 2] = (p shr 16).toByte(); bytes[o + 3] = (p ushr 24).toByte()
        }
        val tmp = org.jetbrains.skia.Bitmap()
        tmp.installPixels(info, bytes, width * 4)
        org.jetbrains.skia.Canvas(native).apply {
            drawImage(Image.makeFromBitmap(tmp.apply { setImmutable() }), 0f, 0f,
                org.jetbrains.skia.Paint().apply { blendMode = BlendMode.SRC })
            close()
        }
        native.notifyPixelsChanged()
    }

    internal var image: Image? = null
    internal fun asImage(): Image = image ?: Image.makeFromBitmap(native).also { if (native.isImmutable) image = it }
}

actual val Bitmap.width: Int get() = native.width
actual val Bitmap.height: Int get() = native.height
actual fun Bitmap.readPixels(): IntArray = getPixels()
actual fun Bitmap.hasAlpha(): Boolean = native.alphaType != ColorAlphaType.OPAQUE
actual fun Bitmap.recycle() { image?.close(); image = null; native.close() }
actual fun Bitmap.writePixels(pixels: IntArray) = setPixels(pixels)

actual fun createBitmap(width: Int, height: Int): Bitmap =
    Bitmap(org.jetbrains.skia.Bitmap().apply { allocN32Pixels(width, height, false) })

actual class Canvas(val native: org.jetbrains.skia.Canvas) {
    actual fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, paint: Paint) { native.drawLine(x0, y0, x1, y1, paint.native) }
    actual fun drawPath(path: Path, paint: Paint) { native.drawPath(path.native, paint.native) }
    actual fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) { native.drawCircle(cx, cy, radius, paint.native) }
    actual fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        native.drawRect(org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom), paint.native)
    }
    actual fun drawRect(rect: RectF, paint: Paint) { native.drawRect(rect.n(), paint.native) }
    actual fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
        native.drawRRect(RRect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom, rx, ry), paint.native)
    }
    actual fun drawOval(rect: RectF, paint: Paint) { native.drawOval(rect.n(), paint.native) }
    actual fun drawArc(oval: RectF, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) {
        native.drawArc(oval.left, oval.top, oval.right, oval.bottom, startAngle, sweepAngle, useCenter, paint.native)
    }
    actual fun drawText(text: String, x: Float, y: Float, paint: Paint) {
        if (text.isEmpty()) return
        val (font, glyphs, xs) = paint.layout(text)
        val width = xs.last()
        val x0 = when (paint.textAlign) {
            PaintAlign.LEFT -> x
            PaintAlign.CENTER -> x - width / 2
            PaintAlign.RIGHT -> x - width
        }
        if (paint.typeface.fakeBold) {
            // Android emboldens with FreeType; draw the outlines grown its way, on whole-pixel origins.
            font.isEmboldened = false
            val strength = AndroidEmbolden.strength(paint.textSize)
            val baseline = kotlin.math.floor(y + .5f)
            for (i in glyphs.indices) {
                val outline = font.getPath(glyphs[i]) ?: continue
                val bold = AndroidEmbolden.embolden(outline, strength)
                native.save()
                native.translate(kotlin.math.floor(x0 + xs[i] + .5f), baseline)
                native.drawPath(bold, paint.native)
                native.restore()
            }
            return
        }
        val blob = TextBlob.makeFromPosH(glyphs, xs.copyOf(glyphs.size), 0f, font) ?: return
        native.drawTextBlob(blob, x0, y, paint.native)
    }
    actual fun drawColor(color: Int) { native.drawPaint(org.jetbrains.skia.Paint().apply { this.color = color }) }
    actual fun drawBitmap(bitmap: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
        val image = bitmap.asImage()
        val s = src?.let { org.jetbrains.skia.Rect.makeLTRB(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
            ?: org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat())
        native.drawImageRect(image, s, dst.n(), FilterMipmap(if (paint?.isFilterBitmap != false) FilterMode.LINEAR else FilterMode.NEAREST, MipmapMode.NONE), paint?.native, false)
    }
    actual fun save(): Int = native.save()
    actual fun saveLayer(left: Float, top: Float, right: Float, bottom: Float, paint: Paint?): Int =
        native.saveLayer(left, top, right, bottom, paint?.native)
    actual fun restore() { native.restore() }
    actual fun restoreToCount(count: Int) { native.restoreToCount(count) }
    actual fun translate(dx: Float, dy: Float) { native.translate(dx, dy) }
    actual fun scale(sx: Float, sy: Float) { native.scale(sx, sy) }
    actual fun rotate(degrees: Float, px: Float, py: Float) {
        native.translate(px, py); native.rotate(degrees); native.translate(-px, -py)
    }
}

actual fun Bitmap.asImageBitmap(): androidx.compose.ui.graphics.ImageBitmap = native.asComposeImageBitmap()

actual fun canvasFor(bitmap: Bitmap): Canvas = Canvas(org.jetbrains.skia.Canvas(bitmap.native))

actual fun androidx.compose.ui.graphics.Canvas.gfx(): Canvas = Canvas(skiaCanvas)

actual fun createOpaqueBitmap(width: Int, height: Int): Bitmap = Bitmap(org.jetbrains.skia.Bitmap().apply {
    allocPixels(ImageInfo(width, height, ColorType.RGB_565, ColorAlphaType.OPAQUE))
})
