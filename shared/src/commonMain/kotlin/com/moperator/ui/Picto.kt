package com.moperator.ui

import com.moperator.gfx.Blend
import com.moperator.gfx.Canvas
import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import com.moperator.gfx.PaintCap
import com.moperator.gfx.PaintJoin
import com.moperator.gfx.PaintStyle
import com.moperator.gfx.Path
import com.moperator.gfx.RectF
import com.moperator.gfx.Typeface
import com.moperator.gfx.Typefaces
import com.moperator.media.Slice
import com.moperator.media.SoundKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Flat print-style palette. */
object Pal {
    const val CREAM = 0xFFE9E5DC.toInt()
    const val INK = 0xFF15151A.toInt()
    const val MUSTARD = 0xFFC29E32.toInt()
    const val ORANGE = 0xFFD9502A.toInt()
    const val CRIMSON = 0xFF93203F.toInt()
    const val NAVY = 0xFF1F255C.toInt()
    const val TEAL = 0xFF3D7FA3.toInt()
    const val GREEN = 0xFF17654A.toInt()
    const val GREY = 0xFF8E9092.toInt()
    const val BROWN = 0xFF6D5149.toInt()
    const val HATCH = 0xFFB3BAB4.toInt()
    val TRACK = intArrayOf(CRIMSON, ORANGE, TEAL, MUSTARD)
}

object Picto {
    private const val DISC = 0
    private const val TARGET = 1
    private const val ZIGBALL = 2
    private const val DOTS = 3
    private const val HAMMER = 4
    private const val NOTE = 5
    private const val BUBBLE = 6
    private const val STAR = 7
    private const val BOLT = 8
    private const val WAVE = 9
    private const val SNOW = 10
    private const val BARCODE = 11
    private const val BRICKS = 12
    private const val CONE = 13
    private const val BELL = 14
    private const val CLOCK = 15
    private const val DROP = 16
    private const val EYE = 17
    private const val SPEAKER = 18
    private const val KEYS = 19
    private const val PERSON = 20
    private const val SAW = 21
    private const val BUTTON = 22; private const val BASSHEAD = 23; private const val HAND = 24; private const val TNT = 25
    private const val PLUNGER = 26; private const val TRDISC = 27; private const val HORN = 28; private const val FOOTBALL = 29
    private const val CYMBAL = 30; private const val TO220 = 31
    private const val SCRATCH_DISC = 32; private const val MOTORBIKE = 33; private const val CHOIR = 34
    private const val MARACA = 35; private const val TAMBOURINE = 36; private const val TRAFFIC = 37
    private const val PNP_DISC = 38; private const val DIODE_DISC = 39; private const val TRUMPET = 40
    private const val BLACK = 0xFF000005.toInt()
    private const val IN_NAVY = 0xFF1A1F4D.toInt()

    private val FAMILIES = arrayOf(
        intArrayOf(BASSHEAD, ZIGBALL, DISC, TNT, TARGET),          // LOW
        intArrayOf(HAND, HAMMER, TNT, BASSHEAD, CYMBAL),           // HIT
        intArrayOf(CYMBAL, BUTTON, EYE, FOOTBALL, TRDISC),         // HIGH
        intArrayOf(CONE, HORN, PLUNGER, BASSHEAD, TO220),          // TONE
        intArrayOf(FOOTBALL, BUTTON, EYE, HAND, TRDISC),           // NOISE
        intArrayOf(BUBBLE),                                       // VOICE: always the speech bubble
    )

    private const val NV = 0; private const val OR = 1; private const val RD = 2; private const val CR = 3
    private const val GN = 4; private const val BL = 5; private const val LB = 6
    private const val BR = 8; private const val DR = 10; private const val G2 = 11
    private const val IN = 12
    /** The pale page colour, for lines drawn through an icon. */
    private const val PALE = 0xFFDAD4CC.toInt()
    private val TINTS = intArrayOf(
        0xFF1A1F4D.toInt(), 0xFFB2441B.toInt(), 0xFF8B1419.toInt(), 0xFF861C41.toInt(), 0xFF0F4E35.toInt(),
        0xFF285373.toInt(), 0xFF427C94.toInt(), 0xFFB08900.toInt(), 0xFF584743.toInt(), 0xFF97969B.toInt(),
        0xFF63121C.toInt(), 0xFF977D2A.toInt(), Pal.INK,
    )

    /** A fresh palette per UI session, shared by pads and sequencer steps. */
    private val PAD_TINT = PadPalette.create()

    val KEY_RINGS = arrayOf(
        intArrayOf(0xFF1A1F4D.toInt(), 0xFFAF3F18.toInt()),
        intArrayOf(0xFF8B1419.toInt(), 0xFF831A3F.toInt()),
        intArrayOf(0xFF0D4A35.toInt(), 0xFF274F70.toInt()),
        intArrayOf(0xFF6E6F75.toInt(), 0xFF969097.toInt()),
    )

    private val fill = Paint(true)
    private val stroke = Paint(true).apply {
        style = PaintStyle.STROKE
        strokeCap = PaintCap.ROUND
        strokeJoin = PaintJoin.ROUND
    }
    private val text = Paint(true).apply {
        typeface = Typefaces.DEFAULT_BOLD
        textAlign = PaintAlign.CENTER
    }
    private val path = Path()
    private val rect = RectF()

    /** A pad keeps its session colour when a new clip is loaded. */
    fun padColor(track: Int, pad: Int): Int = TINTS[PAD_TINT[track.coerceIn(0, 3)][pad % 16]]

    private val FX_TINT = intArrayOf(8, 0, 3, 0, 1, 4, 3, 2, 5, 2, 3, 9, 6, 0, 0, 2)
    fun fxColor(fx: Int): Int = TINTS[FX_TINT[fx]]

    fun iconFor(s: Slice, index: Int, track: Int): Int {
        val family = FAMILIES[s.category.coerceIn(0, FAMILIES.lastIndex)]
        val icon = when (s.resolvedSound) {
            SoundKind.INSTRUMENT -> BASSHEAD
            SoundKind.CLAP -> HAND
            SoundKind.CYMBAL -> TARGET
            SoundKind.HIHAT -> CYMBAL
            SoundKind.KICK -> PLUNGER
            SoundKind.SNARE -> DISC
            SoundKind.TOM, SoundKind.PERCUSSION -> DOTS
            SoundKind.EXPLOSION -> TNT
            SoundKind.WHISTLE -> NOTE
            SoundKind.HORN -> HORN
            SoundKind.TRUMPET -> TRUMPET
            SoundKind.SINGING -> FOOTBALL
            SoundKind.CHOIR -> CHOIR
            SoundKind.SPEECH -> BUBBLE
            SoundKind.ANIMAL -> EYE
            SoundKind.BELL -> CONE
            SoundKind.SCRATCH -> SCRATCH_DISC
            SoundKind.VEHICLE -> MOTORBIKE
            SoundKind.TRAFFIC -> TRAFFIC
            SoundKind.SHAKER -> MARACA
            SoundKind.TAMBOURINE -> TAMBOURINE
            SoundKind.SAW -> SAW
            SoundKind.HAMMER -> HAMMER
            SoundKind.PING -> TRDISC
            SoundKind.BUZZ -> PNP_DISC
            SoundKind.SWITCH -> DIODE_DISC
            SoundKind.BEEP -> TO220
            SoundKind.POP -> BUTTON
            SoundKind.UNKNOWN -> ZIGBALL
            null -> family[(s.seed / 977 + index).mod(family.size)]
        }
        val tint = if (s.resolvedSound == SoundKind.WHISTLE || s.resolvedSound == SoundKind.ANIMAL) IN
            else PAD_TINT[track.coerceIn(0, 3)][index % 16]
        return icon * 16 + tint
    }

    /** Draws icon [code] (from [iconFor]) inside the square at (x, y) of side [s]. */
    fun draw(c: Canvas, code: Int, x: Float, y: Float, s: Float, alpha: Int = 255, layer: Int = 0) {
        val id = code / 16
        val tint = TINTS[code % 16 % TINTS.size]
        fill.alpha = 255
        stroke.alpha = 255
        val cx = x + s / 2
        val cy = y + s / 2
        val r = s * 0.36f
        stroke.strokeWidth = s * 0.06f
        fun opacity(col: Int) = if (layer == 0 || layer == (if (col == BLACK) 2 else 1)) alpha else 0
        fun f(col: Int) = fill.apply { color = col; this.alpha = opacity(col) }
        fun st(col: Int, w: Float = s * 0.06f) = stroke.apply { color = col; strokeWidth = w; this.alpha = opacity(col) }
        when (id) {
            DISC -> { // a record: solid, a fine pale ring and a hole
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.398f, f(tint))
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.245f, st(PALE, s * 0.009f))
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.09f, f(PALE))
            }
            TARGET -> { // seven fine rings round a dot, open between the lines
                for (i in 0 until 7) c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * (0.39f - 0.052f * i), st(tint, s * 0.014f))
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.045f, f(tint))
            }
            ZIGBALL -> { // a ball with a resistor's zigzag through it, the line carrying on to the cell's edges
                st(IN_NAVY, s * 0.008f)
                c.drawLine(x, Y(y, s, 0.5f), x + s, Y(y, s, 0.5f), stroke)
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.4f, f(tint))
                path.reset()
                path.moveTo(X(x, s, 0.10f), Y(y, s, 0.5f))
                path.lineTo(X(x, s, 0.145f), Y(y, s, 0.5f))
                var px0 = 0.18f
                var up = true
                while (px0 < 0.83f) {
                    path.lineTo(X(x, s, px0), Y(y, s, if (up) 0.42f else 0.58f))
                    px0 += 0.09f; up = !up
                }
                path.lineTo(X(x, s, 0.855f), Y(y, s, 0.5f))
                path.lineTo(X(x, s, 0.90f), Y(y, s, 0.5f))
                c.drawPath(path, st(BLACK, s * 0.02f))
            }
            DOTS -> for (i in 0 until 4) c.drawCircle(x + s * (0.165f + i * 0.2f), cy, s * (0.106f - i * 0.007f), f(tint)) // a close row, shrinking a little
            HAMMER -> { // a claw hammer on its side
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset()
                path.moveTo(X(x, s, 0.1f), Y(y, s, 0.49f))
                path.quadTo(X(x, s, 0.165f), Y(y, s, 0.48f), X(x, s, 0.18f), Y(y, s, 0.42f))
                path.cubicTo(X(x, s, 0.2f), Y(y, s, 0.3f), X(x, s, 0.26f), Y(y, s, 0.17f), X(x, s, 0.42f), Y(y, s, 0.145f))
                path.cubicTo(X(x, s, 0.5f), Y(y, s, 0.132f), X(x, s, 0.6f), Y(y, s, 0.125f), X(x, s, 0.675f), Y(y, s, 0.12f))
                path.lineTo(X(x, s, 0.675f), Y(y, s, 0.155f))
                path.cubicTo(X(x, s, 0.55f), Y(y, s, 0.16f), X(x, s, 0.42f), Y(y, s, 0.17f), X(x, s, 0.37f), Y(y, s, 0.24f))
                path.cubicTo(X(x, s, 0.33f), Y(y, s, 0.31f), X(x, s, 0.35f), Y(y, s, 0.435f), X(x, s, 0.45f), Y(y, s, 0.45f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.45f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.64f))
                path.lineTo(X(x, s, 0.47f), Y(y, s, 0.64f))
                path.cubicTo(X(x, s, 0.4f), Y(y, s, 0.645f), X(x, s, 0.36f), Y(y, s, 0.69f), X(x, s, 0.36f), Y(y, s, 0.75f))
                path.cubicTo(X(x, s, 0.36f), Y(y, s, 0.81f), X(x, s, 0.4f), Y(y, s, 0.85f), X(x, s, 0.47f), Y(y, s, 0.855f))
                path.lineTo(X(x, s, 0.47f), Y(y, s, 0.92f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.92f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.855f))
                path.cubicTo(X(x, s, 0.17f), Y(y, s, 0.85f), X(x, s, 0.21f), Y(y, s, 0.81f), X(x, s, 0.21f), Y(y, s, 0.75f))
                path.cubicTo(X(x, s, 0.21f), Y(y, s, 0.69f), X(x, s, 0.17f), Y(y, s, 0.645f), X(x, s, 0.1f), Y(y, s, 0.64f))
                path.close()
                c.drawPath(path, fill)
            }
            NOTE -> { // an eighth note: a slanted head, a thin stem and a solid flag that swells and curls down
                c.save(); c.rotate(-22f, X(x, s, 0.36f), Y(y, s, 0.74f))
                c.drawOval(RectF(X(x, s, 0.235f), Y(y, s, 0.655f), X(x, s, 0.485f), Y(y, s, 0.825f)), f(tint))
                c.restore()
                c.drawRect(X(x, s, 0.443f), Y(y, s, 0.13f), X(x, s, 0.483f), Y(y, s, 0.71f), f(tint))
                path.reset()
                path.moveTo(X(x, s, 0.443f), Y(y, s, 0.13f))
                path.lineTo(X(x, s, 0.483f), Y(y, s, 0.13f))
                path.cubicTo(X(x, s, 0.51f), Y(y, s, 0.25f), X(x, s, 0.73f), Y(y, s, 0.29f), X(x, s, 0.675f), Y(y, s, 0.57f))
                path.cubicTo(X(x, s, 0.67f), Y(y, s, 0.45f), X(x, s, 0.59f), Y(y, s, 0.40f), X(x, s, 0.483f), Y(y, s, 0.40f))
                path.close()
                c.drawPath(path, fill)
            }
            BUBBLE -> { // a speech bubble: a round, full blob whose underside flows into a thin dripping tail
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset()
                path.moveTo(X(x, s, 0.50f), Y(y, s, 0.085f))
                path.cubicTo(X(x, s, 0.73f), Y(y, s, 0.085f), X(x, s, 0.905f), Y(y, s, 0.17f), X(x, s, 0.905f), Y(y, s, 0.375f))
                path.cubicTo(X(x, s, 0.905f), Y(y, s, 0.575f), X(x, s, 0.76f), Y(y, s, 0.665f), X(x, s, 0.565f), Y(y, s, 0.675f))
                path.cubicTo(X(x, s, 0.465f), Y(y, s, 0.68f), X(x, s, 0.405f), Y(y, s, 0.70f), X(x, s, 0.388f), Y(y, s, 0.765f))
                path.lineTo(X(x, s, 0.376f), Y(y, s, 0.93f))
                path.lineTo(X(x, s, 0.358f), Y(y, s, 0.93f))
                path.lineTo(X(x, s, 0.350f), Y(y, s, 0.77f))
                path.cubicTo(X(x, s, 0.343f), Y(y, s, 0.71f), X(x, s, 0.305f), Y(y, s, 0.685f), X(x, s, 0.255f), Y(y, s, 0.665f))
                path.cubicTo(X(x, s, 0.14f), Y(y, s, 0.62f), X(x, s, 0.095f), Y(y, s, 0.52f), X(x, s, 0.095f), Y(y, s, 0.38f))
                path.cubicTo(X(x, s, 0.095f), Y(y, s, 0.18f), X(x, s, 0.28f), Y(y, s, 0.085f), X(x, s, 0.50f), Y(y, s, 0.085f))
                path.close()
                c.drawPath(path, fill)
            }
            STAR -> {
                path.reset()
                for (i in 0 until 16) {
                    val a = i * PI / 8 - PI / 2
                    val rr = if (i % 2 == 0) r * 1.05f else r * 0.55f
                    val px = cx + cos(a).toFloat() * rr
                    val py = cy + sin(a).toFloat() * rr
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                c.drawPath(path, f(tint))
            }
            BOLT -> {
                path.reset()
                path.moveTo(x + s * 0.58f, y + s * 0.08f)
                path.lineTo(x + s * 0.22f, y + s * 0.56f)
                path.lineTo(x + s * 0.48f, y + s * 0.56f)
                path.lineTo(x + s * 0.38f, y + s * 0.92f)
                path.lineTo(x + s * 0.78f, y + s * 0.42f)
                path.lineTo(x + s * 0.52f, y + s * 0.42f)
                path.close()
                c.drawPath(path, f(tint))
            }
            WAVE -> {
                path.reset()
                for (i in 0..32) {
                    val px = x + s * 0.08f + i * s * 0.84f / 32
                    val py = cy - sin(i / 32.0 * 2 * PI).toFloat() * s * 0.22f
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                c.drawPath(path, st(tint, s * 0.05f))
            }
            SNOW -> for (i in 0 until 3) {
                val a = i * PI / 3
                val dx = cos(a).toFloat() * r
                val dy = sin(a).toFloat() * r
                c.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, st(tint, s * 0.045f))
                for (sign in intArrayOf(-1, 1)) {
                    val bx = cx + dx * 0.6f * sign
                    val by = cy + dy * 0.6f * sign
                    val pa = a + PI / 2
                    val ex = cos(pa).toFloat() * r * 0.22f
                    val ey = sin(pa).toFloat() * r * 0.22f
                    c.drawLine(bx - ex, by - ey, bx + ex, by + ey, st(tint, s * 0.035f))
                }
            }
            BARCODE -> {
                // bars of mixed widths across the whole tile
                val ws = floatArrayOf(0.03f, 0.015f, 0.05f, 0.015f, 0.02f, 0.02f, 0.035f, 0.015f, 0.02f, 0.03f, 0.05f, 0.015f, 0.02f, 0.02f, 0.03f, 0.015f, 0.04f)
                var px = x + s * 0.12f
                ws.forEachIndexed { i, w ->
                    if (i % 2 == 0) c.drawRect(px, y + s * 0.12f, px + s * w, y + s * 0.88f, f(tint))
                    px += s * w + s * 0.012f
                }
            }
            BRICKS -> {
                c.drawRect(x + s * 0.1f, y + s * 0.1f, x + s * 0.9f, y + s * 0.9f, f(tint))
                val ln = st(Pal.CREAM, s * 0.025f)
                for (row in 0 until 5) {
                    val yy = y + s * (0.1f + row * 0.16f)
                    if (row > 0) c.drawLine(x + s * 0.1f, yy, x + s * 0.9f, yy, ln)
                    val off = if (row % 2 == 0) 0f else 0.1f
                    var xx = x + s * (0.1f + off + 0.2f)
                    while (xx < x + s * 0.9f) {
                        c.drawLine(xx, yy, xx, yy + s * 0.16f, ln)
                        xx += s * 0.2f
                    }
                }
            }
            CONE -> {
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset()
                path.moveTo(X(x, s, 0.345f), Y(y, s, 0.9f))
                path.lineTo(X(x, s, 0.443f), Y(y, s, 0.155f))
                path.arcTo(RectF(X(x, s, 0.443f), Y(y, s, 0.098f), X(x, s, 0.557f), Y(y, s, 0.212f)), 180f, 180f, false)
                path.lineTo(X(x, s, 0.655f), Y(y, s, 0.9f))
                path.close()
                c.drawPath(path, fill)
            }
            BELL -> {
                path.reset()
                path.moveTo(cx - s * 0.32f, y + s * 0.74f)
                path.quadTo(cx - s * 0.24f, y + s * 0.66f, cx - s * 0.22f, y + s * 0.4f)
                path.quadTo(cx, y + s * 0.06f, cx + s * 0.22f, y + s * 0.4f)
                path.quadTo(cx + s * 0.24f, y + s * 0.66f, cx + s * 0.32f, y + s * 0.74f)
                path.close()
                c.drawPath(path, f(tint))
                c.drawCircle(cx, y + s * 0.82f, s * 0.07f, f(tint))
            }
            CLOCK -> {
                c.drawCircle(cx, cy, r, f(tint))
                c.drawCircle(cx, cy, r * 0.82f, f(Pal.CREAM))
                c.drawLine(cx, cy, cx, cy - r * 0.6f, st(tint, s * 0.05f))
                c.drawLine(cx, cy, cx + r * 0.45f, cy + r * 0.2f, st(tint, s * 0.05f))
            }
            DROP -> {
                path.reset()
                path.moveTo(cx, y + s * 0.1f)
                path.cubicTo(cx + s * 0.1f, y + s * 0.3f, cx + s * 0.32f, y + s * 0.5f, cx + s * 0.28f, y + s * 0.66f)
                path.cubicTo(cx + s * 0.22f, y + s * 0.92f, cx - s * 0.22f, y + s * 0.92f, cx - s * 0.28f, y + s * 0.66f)
                path.cubicTo(cx - s * 0.32f, y + s * 0.5f, cx - s * 0.1f, y + s * 0.3f, cx, y + s * 0.1f)
                c.drawPath(path, f(tint))
            }
            EYE -> { // an eye drawn in fine nested lines, with a ringed iris
                st(tint, s * 0.012f)
                for (i in 0 until 8) {
                    val peak = 0.215f + i * (0.185f / 7f)
                    val cyc = 2f * peak - 0.5f
                    val x0 = 0.05f + i * 0.012f
                    val x1 = 0.94f - i * 0.012f
                    path.reset(); path.moveTo(X(x, s, x0), Y(y, s, 0.5f)); path.quadTo(X(x, s, 0.495f), Y(y, s, cyc), X(x, s, x1), Y(y, s, 0.5f))
                    c.drawPath(path, stroke)
                    path.reset(); path.moveTo(X(x, s, x0), Y(y, s, 0.5f)); path.quadTo(X(x, s, 0.495f), Y(y, s, 1f - cyc), X(x, s, x1), Y(y, s, 0.5f))
                    c.drawPath(path, stroke)
                }
                for (i in 1..8) c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * (0.018f * i), stroke)
            }
            SPEAKER -> {
                c.drawCircle(cx, cy, r, f(tint))
                c.drawCircle(cx, cy, r * 0.72f, f(Pal.CREAM))
                c.drawCircle(cx, cy, r * 0.3f, f(tint))
            }
            KEYS -> {
                c.drawRect(x + s * 0.12f, y + s * 0.2f, x + s * 0.88f, y + s * 0.8f, f(Pal.CREAM))
                c.drawRect(x + s * 0.12f, y + s * 0.2f, x + s * 0.88f, y + s * 0.8f, st(tint, s * 0.03f))
                for (i in 1 until 5) c.drawLine(x + s * (0.12f + i * 0.152f), y + s * 0.2f, x + s * (0.12f + i * 0.152f), y + s * 0.8f, st(tint, s * 0.02f))
                for (i in intArrayOf(1, 2, 4)) c.drawRect(x + s * (0.12f + i * 0.152f - 0.04f), y + s * 0.2f, x + s * (0.12f + i * 0.152f + 0.04f), y + s * 0.52f, f(tint))
            }
            PERSON -> { // a standing figure: a small head on a neck, square shoulders, arms by the sides, two legs
                c.drawCircle(cx, y + s * 0.165f, s * 0.062f, f(tint))
                c.drawRect(cx - s * 0.024f, y + s * 0.2f, cx + s * 0.024f, y + s * 0.29f, fill)
                rect.set(cx - s * 0.125f, y + s * 0.27f, cx + s * 0.125f, y + s * 0.62f)
                c.drawRoundRect(rect, s * 0.035f, s * 0.035f, fill)
                c.drawRect(cx - s * 0.098f, y + s * 0.6f, cx - s * 0.012f, y + s * 0.94f, fill)
                c.drawRect(cx + s * 0.012f, y + s * 0.6f, cx + s * 0.098f, y + s * 0.94f, fill)
                st(PALE, s * 0.012f); stroke.strokeCap = PaintCap.BUTT
                for (side in intArrayOf(-1, 1)) c.drawLine(cx + side * s * 0.072f, y + s * 0.36f, cx + side * s * 0.072f, y + s * 0.62f, stroke)
                stroke.strokeCap = PaintCap.ROUND
            }
            BUTTON -> {
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.398f, f(tint))
                for (hx in floatArrayOf(0.395f, 0.605f)) for (hy in floatArrayOf(0.395f, 0.605f)) c.drawCircle(X(x, s, hx), Y(y, s, hy), s * 0.044f, f(PALE))
            }
            BASSHEAD -> {
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset()
                path.moveTo(X(x, s, 0.095f), Y(y, s, 0.507f))
                path.lineTo(X(x, s, 0.205f), Y(y, s, 0.507f))
                path.quadTo(X(x, s, 0.25f), Y(y, s, 0.50f), X(x, s, 0.285f), Y(y, s, 0.42f))
                path.lineTo(X(x, s, 0.305f), Y(y, s, 0.40f))
                path.lineTo(X(x, s, 0.70f), Y(y, s, 0.468f))
                path.quadTo(X(x, s, 0.78f), Y(y, s, 0.478f), X(x, s, 0.865f), Y(y, s, 0.50f))
                path.quadTo(X(x, s, 0.915f), Y(y, s, 0.545f), X(x, s, 0.885f), Y(y, s, 0.60f))
                path.quadTo(X(x, s, 0.85f), Y(y, s, 0.67f), X(x, s, 0.775f), Y(y, s, 0.665f))
                path.quadTo(X(x, s, 0.74f), Y(y, s, 0.66f), X(x, s, 0.70f), Y(y, s, 0.64f))
                path.lineTo(X(x, s, 0.42f), Y(y, s, 0.70f))
                path.quadTo(X(x, s, 0.395f), Y(y, s, 0.705f), X(x, s, 0.375f), Y(y, s, 0.69f))
                path.quadTo(X(x, s, 0.33f), Y(y, s, 0.62f), X(x, s, 0.28f), Y(y, s, 0.60f))
                path.lineTo(X(x, s, 0.25f), Y(y, s, 0.595f))
                path.lineTo(X(x, s, 0.095f), Y(y, s, 0.595f))
                path.close()
                c.drawPath(path, fill)
                // four tuning keys along the top edge: thin posts, each with a tilted oval key
                val pegs = arrayOf(floatArrayOf(0.395f, 0.27f, 0.43f, 0.115f), floatArrayOf(0.525f, 0.295f, 0.44f, 0.085f), floatArrayOf(0.685f, 0.32f, 0.47f, 0.115f), floatArrayOf(0.825f, 0.345f, 0.50f, 0.115f))
                for (pg in pegs) {
                    c.drawRect(X(x, s, pg[0] - 0.016f), Y(y, s, pg[1] + 0.03f), X(x, s, pg[0] + 0.016f), Y(y, s, pg[2]), fill)
                    c.save(); c.rotate(-28f, X(x, s, pg[0]), Y(y, s, pg[1] + 0.04f))
                    c.drawOval(RectF(X(x, s, pg[0] - pg[3] / 2), Y(y, s, pg[1]), X(x, s, pg[0] + pg[3] / 2), Y(y, s, pg[1] + 0.08f)), fill)
                    c.restore()
                }
            }
            HAND -> { // an open hand drawn as one smooth outline: tapering fingers fanned out, rounded valleys, the thumb to the right, the wrist leaning to the lower left
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset()
                path.moveTo(X(x, s, 0.175f), Y(y, s, 0.930f))
                path.lineTo(X(x, s, 0.300f), Y(y, s, 0.765f))
                path.quadTo(X(x, s, 0.245f), Y(y, s, 0.650f), X(x, s, 0.239f), Y(y, s, 0.552f))
                path.lineTo(X(x, s, 0.112f), Y(y, s, 0.415f))
                rect.set(X(x, s, 0.099f), Y(y, s, 0.344f), X(x, s, 0.181f), Y(y, s, 0.426f)); path.arcTo(rect, 133.2f, 180.0f, false)
                path.lineTo(X(x, s, 0.301f), Y(y, s, 0.464f))
                path.quadTo(X(x, s, 0.301f), Y(y, s, 0.513f), X(x, s, 0.302f), Y(y, s, 0.441f))
                path.lineTo(X(x, s, 0.252f), Y(y, s, 0.212f))
                rect.set(X(x, s, 0.250f), Y(y, s, 0.155f), X(x, s, 0.340f), Y(y, s, 0.245f)); path.arcTo(rect, 164.6f, 180.0f, false)
                path.lineTo(X(x, s, 0.413f), Y(y, s, 0.411f))
                path.quadTo(X(x, s, 0.419f), Y(y, s, 0.469f), X(x, s, 0.425f), Y(y, s, 0.407f))
                path.lineTo(X(x, s, 0.448f), Y(y, s, 0.158f))
                rect.set(X(x, s, 0.448f), Y(y, s, 0.113f), X(x, s, 0.542f), Y(y, s, 0.207f)); path.arcTo(rect, -177.3f, 180.0f, false)
                path.lineTo(X(x, s, 0.542f), Y(y, s, 0.412f))
                path.quadTo(X(x, s, 0.549f), Y(y, s, 0.480f), X(x, s, 0.555f), Y(y, s, 0.427f))
                path.lineTo(X(x, s, 0.667f), Y(y, s, 0.253f))
                rect.set(X(x, s, 0.661f), Y(y, s, 0.231f), X(x, s, 0.749f), Y(y, s, 0.319f)); path.arcTo(rect, -150.5f, 180.0f, false)
                path.lineTo(X(x, s, 0.650f), Y(y, s, 0.487f))
                path.quadTo(X(x, s, 0.625f), Y(y, s, 0.600f), X(x, s, 0.643f), Y(y, s, 0.624f))
                path.lineTo(X(x, s, 0.797f), Y(y, s, 0.540f))
                rect.set(X(x, s, 0.778f), Y(y, s, 0.533f), X(x, s, 0.862f), Y(y, s, 0.617f)); path.arcTo(rect, -123.4f, 180.0f, false)
                path.lineTo(X(x, s, 0.721f), Y(y, s, 0.706f))
                path.cubicTo(X(x, s, 0.621f), Y(y, s, 0.772f), X(x, s, 0.520f), Y(y, s, 0.800f), X(x, s, 0.500f), Y(y, s, 0.930f))
                path.lineTo(X(x, s, 0.175f), Y(y, s, 0.930f))
                path.close(); c.drawPath(path, fill)
            }
            TNT -> {
                fill.color = tint; fill.alpha = opacity(tint)
                rect.set(X(x, s, 0.32f), Y(y, s, 0.124f), X(x, s, 0.67f), Y(y, s, 0.167f)); c.drawRoundRect(rect, s * 0.021f, s * 0.021f, fill)
                c.drawRect(X(x, s, 0.476f), Y(y, s, 0.16f), X(x, s, 0.52f), Y(y, s, 0.375f), fill)
                c.drawRect(X(x, s, 0.186f), Y(y, s, 0.369f), X(x, s, 0.805f), Y(y, s, 0.90f), fill)
                text.color = BLACK; text.alpha = if (layer == 1) 0 else 255; text.textAlign = PaintAlign.CENTER
                text.textSize = s * 0.278f; text.textScaleX = 1f
                text.textScaleX = (s * 0.53f / text.measureText("TNT")).coerceIn(0.5f, 1.5f)
                c.drawText("TNT", X(x, s, 0.495f), Y(y, s, 0.743f), text)
                text.textScaleX = 1f
            }
            PLUNGER -> {
                fill.color = tint; fill.alpha = opacity(tint)
                rect.set(X(x, s, 0.405f), Y(y, s, 0.143f), X(x, s, 0.607f), Y(y, s, 0.333f)); c.drawRoundRect(rect, s * 0.028f, s * 0.028f, fill)
                c.drawRect(X(x, s, 0.49f), Y(y, s, 0.32f), X(x, s, 0.522f), Y(y, s, 0.94f), fill)
            }
            TRDISC, PNP_DISC -> {
                st(IN_NAVY, s * 0.008f)
                c.drawLine(x, Y(y, s, 0.495f), X(x, s, 0.405f), Y(y, s, 0.495f), stroke)
                c.drawLine(X(x, s, 0.636f), y, X(x, s, 0.636f), Y(y, s, 0.30f), stroke)
                c.drawLine(X(x, s, 0.636f), Y(y, s, 0.69f), X(x, s, 0.636f), y + s, stroke)
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.395f, f(tint))
                st(BLACK, s * 0.016f); stroke.strokeCap = PaintCap.BUTT
                c.drawLine(X(x, s, 0.105f), Y(y, s, 0.495f), X(x, s, 0.405f), Y(y, s, 0.495f), stroke)
                c.drawLine(X(x, s, 0.405f), Y(y, s, 0.274f), X(x, s, 0.405f), Y(y, s, 0.726f), stroke)
                c.drawLine(X(x, s, 0.405f), Y(y, s, 0.50f), X(x, s, 0.636f), Y(y, s, 0.30f), stroke)
                c.drawLine(X(x, s, 0.636f), Y(y, s, 0.12f), X(x, s, 0.636f), Y(y, s, 0.30f), stroke)
                c.drawLine(X(x, s, 0.405f), Y(y, s, 0.50f), X(x, s, 0.636f), Y(y, s, 0.69f), stroke)
                c.drawLine(X(x, s, 0.636f), Y(y, s, 0.69f), X(x, s, 0.636f), Y(y, s, 0.88f), stroke)
                path.reset()
                if (id == TRDISC) {
                    path.moveTo(X(x, s, 0.636f), Y(y, s, 0.69f))
                    path.lineTo(X(x, s, 0.585f), Y(y, s, 0.575f))
                    path.lineTo(X(x, s, 0.525f), Y(y, s, 0.66f))
                } else {
                    path.moveTo(X(x, s, 0.445f), Y(y, s, 0.465f))
                    path.lineTo(X(x, s, 0.575f), Y(y, s, 0.44f))
                    path.lineTo(X(x, s, 0.52f), Y(y, s, 0.365f))
                }
                path.close()
                c.drawPath(path, f(BLACK))
                stroke.strokeCap = PaintCap.ROUND
            }
            HORN -> { // a coiled horn: a round loop and one tube that widens from the mouthpiece under the loop into the bell
                st(tint, s * .05f); stroke.strokeCap = PaintCap.BUTT
                c.drawCircle(X(x, s, .425f), Y(y, s, .525f), s * .195f, stroke)
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset(); path.moveTo(X(x, s, .655f), Y(y, s, .215f)); path.lineTo(X(x, s, .895f), Y(y, s, .215f))
                path.cubicTo(X(x, s, .83f), Y(y, s, .4f), X(x, s, .74f), Y(y, s, .79f), X(x, s, .44f), Y(y, s, .79f))
                path.cubicTo(X(x, s, .3f), Y(y, s, .79f), X(x, s, .19f), Y(y, s, .73f), X(x, s, .11f), Y(y, s, .672f))
                path.lineTo(X(x, s, .128f), Y(y, s, .648f))
                path.cubicTo(X(x, s, .2f), Y(y, s, .695f), X(x, s, .3f), Y(y, s, .725f), X(x, s, .425f), Y(y, s, .725f))
                path.cubicTo(X(x, s, .54f), Y(y, s, .725f), X(x, s, .625f), Y(y, s, .63f), X(x, s, .632f), Y(y, s, .5f))
                path.cubicTo(X(x, s, .64f), Y(y, s, .4f), X(x, s, .675f), Y(y, s, .3f), X(x, s, .655f), Y(y, s, .215f))
                path.close(); c.drawPath(path, fill)
            }
            FOOTBALL -> {
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset(); path.moveTo(X(x, s, 0.115f), Y(y, s, 0.5f))
                path.quadTo(X(x, s, 0.5f), Y(y, s, 0.03f), X(x, s, 0.885f), Y(y, s, 0.5f))
                path.quadTo(X(x, s, 0.5f), Y(y, s, 0.97f), X(x, s, 0.115f), Y(y, s, 0.5f))
                c.drawPath(path, fill)
                st(PALE, s * 0.012f); stroke.strokeCap = PaintCap.BUTT
                c.drawLine(X(x, s, 0.115f), Y(y, s, 0.5f), X(x, s, 0.885f), Y(y, s, 0.5f), stroke)
                stroke.strokeCap = PaintCap.ROUND
            }
            CYMBAL -> {
                fill.color = tint; fill.alpha = opacity(tint)
                val rr = s * 0.464f
                val half = (kotlin.math.asin(0.393 / 0.464) * 180.0 / kotlin.math.PI).toFloat()
                for (apex in floatArrayOf(0.143f, 0.376f)) {
                    val ccy = Y(y, s, apex) + rr
                    path.reset()
                    path.arcTo(RectF(X(x, s, 0.476f) - rr, ccy - rr, X(x, s, 0.476f) + rr, ccy + rr), 270f - half, 2 * half, true)
                    path.close()
                    c.drawPath(path, fill)
                }
            }
            TO220 -> {
                fill.color = tint; fill.alpha = opacity(tint)
                c.drawRect(X(x, s, 0.365f), Y(y, s, 0.08f), X(x, s, 0.635f), Y(y, s, 0.545f), fill)
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.175f), s * 0.042f, f(PALE))
                c.drawRect(X(x, s, 0.365f), Y(y, s, 0.32f), X(x, s, 0.635f), Y(y, s, 0.33f), f(PALE))
                f(tint)
                for (i in 0 until 3) {
                    val lx = X(x, s, 0.41f + i * 0.09f)
                    c.drawRect(lx - s * 0.022f, Y(y, s, 0.54f), lx + s * 0.022f, Y(y, s, 0.64f), fill)
                    c.drawRect(lx - s * 0.008f, Y(y, s, 0.62f), lx + s * 0.008f, Y(y, s, 0.92f), fill)
                }
            }
            SCRATCH_DISC -> { // a record being scratched: a plain disc, a wide pale label round a spindle, four pale fingertips on the lower left
                c.drawCircle(X(x, s, .5f), Y(y, s, .5f), s * .398f, f(tint))
                c.drawCircle(X(x, s, .5f), Y(y, s, .5f), s * .135f, f(PALE))
                c.drawCircle(X(x, s, .5f), Y(y, s, .5f), s * .022f, f(tint))
                st(PALE, s * .04f); stroke.strokeCap = PaintCap.ROUND
                for (i in 0..3) {
                    val tx = .335f + i * .052f; val ty = .6f + i * .042f
                    c.drawLine(X(x, s, tx), Y(y, s, ty), X(x, s, tx - .12f), Y(y, s, ty + .12f), stroke)
                }
            }
            MOTORBIKE -> { // a small trail moped: open tyres, a painted frame and fork, black seat, exhaust with heat shield, engine, cables and handlebar
                val checkpoint = c.saveLayer(x, y, x + s, y + s, null)
                val body = if (layer == 2) Paint(true).apply { blend = Blend.DST_OUT } else f(tint)
                val clear = Paint(true).apply { blend = Blend.DST_OUT }
                c.drawCircle(X(x, s, 0.2148f), Y(y, s, 0.6055f), s * 0.0947f, st(BLACK, s * 0.0449f))
                c.drawCircle(X(x, s, 0.7812f), Y(y, s, 0.6055f), s * 0.0947f, st(BLACK, s * 0.0449f))
                c.drawCircle(X(x, s, 0.2148f), Y(y, s, 0.6055f), s * 0.0430f, st(BLACK, s * 0.0068f))
                st(BLACK, s * 0.0068f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.2148f), Y(y, s, 0.5625f), X(x, s, 0.3809f), Y(y, s, 0.5498f), stroke)
                st(BLACK, s * 0.0068f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.2148f), Y(y, s, 0.6484f), X(x, s, 0.3809f), Y(y, s, 0.5908f), stroke)
                c.drawCircle(X(x, s, 0.3809f), Y(y, s, 0.5703f), s * 0.0205f, st(BLACK, s * 0.0068f))
                st(BLACK, s * 0.0166f); stroke.strokeCap = PaintCap.ROUND; c.drawLine(X(x, s, 0.2705f), Y(y, s, 0.4082f), X(x, s, 0.2168f), Y(y, s, 0.5781f), stroke)
                path.reset(); path.moveTo(X(x, s, 0.1191f), Y(y, s, 0.3613f))
                path.lineTo(X(x, s, 0.1641f), Y(y, s, 0.3613f))
                path.lineTo(X(x, s, 0.1641f), Y(y, s, 0.3760f))
                path.lineTo(X(x, s, 0.2051f), Y(y, s, 0.3760f))
                path.lineTo(X(x, s, 0.2051f), Y(y, s, 0.3887f))
                path.lineTo(X(x, s, 0.4492f), Y(y, s, 0.3770f))
                path.lineTo(X(x, s, 0.6055f), Y(y, s, 0.3613f))
                path.lineTo(X(x, s, 0.6543f), Y(y, s, 0.3496f))
                path.lineTo(X(x, s, 0.6836f), Y(y, s, 0.3223f))
                path.lineTo(X(x, s, 0.7109f), Y(y, s, 0.3184f))
                path.lineTo(X(x, s, 0.7324f), Y(y, s, 0.3301f))
                path.lineTo(X(x, s, 0.7422f), Y(y, s, 0.3320f))
                path.lineTo(X(x, s, 0.7422f), Y(y, s, 0.4102f))
                path.lineTo(X(x, s, 0.7109f), Y(y, s, 0.4102f))
                path.lineTo(X(x, s, 0.6934f), Y(y, s, 0.4199f))
                path.lineTo(X(x, s, 0.6836f), Y(y, s, 0.4316f))
                path.lineTo(X(x, s, 0.6562f), Y(y, s, 0.4355f))
                path.lineTo(X(x, s, 0.6055f), Y(y, s, 0.4316f))
                path.lineTo(X(x, s, 0.5664f), Y(y, s, 0.4355f))
                path.lineTo(X(x, s, 0.5273f), Y(y, s, 0.4492f))
                path.lineTo(X(x, s, 0.5029f), Y(y, s, 0.4688f))
                path.lineTo(X(x, s, 0.4492f), Y(y, s, 0.4688f))
                path.lineTo(X(x, s, 0.4219f), Y(y, s, 0.4980f))
                path.lineTo(X(x, s, 0.3838f), Y(y, s, 0.5137f))
                path.lineTo(X(x, s, 0.3809f), Y(y, s, 0.5957f))
                path.lineTo(X(x, s, 0.3516f), Y(y, s, 0.6055f))
                path.lineTo(X(x, s, 0.3477f), Y(y, s, 0.4980f))
                path.lineTo(X(x, s, 0.3223f), Y(y, s, 0.4414f))
                path.lineTo(X(x, s, 0.2852f), Y(y, s, 0.4160f))
                path.lineTo(X(x, s, 0.2051f), Y(y, s, 0.4102f))
                path.lineTo(X(x, s, 0.1641f), Y(y, s, 0.4102f))
                path.lineTo(X(x, s, 0.1641f), Y(y, s, 0.4062f))
                path.lineTo(X(x, s, 0.1191f), Y(y, s, 0.4062f))
                path.close()
                c.drawPath(path, body)
                path.reset(); path.moveTo(X(x, s, 0.1855f), Y(y, s, 0.6172f))
                path.lineTo(X(x, s, 0.2051f), Y(y, s, 0.5781f))
                path.lineTo(X(x, s, 0.3516f), Y(y, s, 0.5586f))
                path.lineTo(X(x, s, 0.3809f), Y(y, s, 0.5645f))
                path.lineTo(X(x, s, 0.3809f), Y(y, s, 0.5957f))
                path.lineTo(X(x, s, 0.3516f), Y(y, s, 0.6055f))
                path.close()
                c.drawPath(path, body)
                path.reset(); path.moveTo(X(x, s, 0.6914f), Y(y, s, 0.4062f))
                path.lineTo(X(x, s, 0.7148f), Y(y, s, 0.4004f))
                path.lineTo(X(x, s, 0.7598f), Y(y, s, 0.4941f))
                path.lineTo(X(x, s, 0.7383f), Y(y, s, 0.5039f))
                path.close()
                c.drawPath(path, body)
                path.reset(); path.moveTo(X(x, s, 0.1797f), Y(y, s, 0.3027f))
                path.lineTo(X(x, s, 0.1895f), Y(y, s, 0.2949f))
                path.cubicTo(X(x, s, 0.2832f), Y(y, s, 0.2988f), X(x, s, 0.3809f), Y(y, s, 0.3125f), X(x, s, 0.4443f), Y(y, s, 0.3223f))
                path.cubicTo(X(x, s, 0.4590f), Y(y, s, 0.3252f), X(x, s, 0.4609f), Y(y, s, 0.3418f), X(x, s, 0.4512f), Y(y, s, 0.3496f))
                path.cubicTo(X(x, s, 0.4297f), Y(y, s, 0.3711f), X(x, s, 0.4102f), Y(y, s, 0.3926f), X(x, s, 0.3809f), Y(y, s, 0.3965f))
                path.lineTo(X(x, s, 0.2930f), Y(y, s, 0.3984f))
                path.lineTo(X(x, s, 0.2246f), Y(y, s, 0.3926f))
                path.cubicTo(X(x, s, 0.1953f), Y(y, s, 0.3887f), X(x, s, 0.1797f), Y(y, s, 0.3809f), X(x, s, 0.1797f), Y(y, s, 0.3672f))
                path.close()
                c.drawPath(path, f(BLACK))
                st(BLACK, s * 0.0137f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.1562f), Y(y, s, 0.3828f), X(x, s, 0.2070f), Y(y, s, 0.3867f), stroke)
                path.reset(); path.moveTo(X(x, s, 0.1270f), Y(y, s, 0.4277f))
                path.lineTo(X(x, s, 0.3027f), Y(y, s, 0.4492f))
                path.lineTo(X(x, s, 0.4541f), Y(y, s, 0.4766f))
                path.lineTo(X(x, s, 0.4590f), Y(y, s, 0.5020f))
                path.lineTo(X(x, s, 0.3027f), Y(y, s, 0.4824f))
                path.lineTo(X(x, s, 0.1406f), Y(y, s, 0.4551f))
                path.lineTo(X(x, s, 0.1250f), Y(y, s, 0.4414f))
                path.close()
                c.drawPath(path, f(BLACK))
                for (i in 0..13) {
                    val px = 136f + i * 17f; val py = 262f + (px - 72f) * .165f
                    rect.set(X(x, s, (px + 60f) / 1024f), Y(y, s, (py + 180f) / 1024f), X(x, s, (px + 68f) / 1024f), Y(y, s, (py + 202f) / 1024f))
                    c.drawRoundRect(rect, s * .004f, s * .004f, if (i < 9) clear else body)
                }
                c.drawCircle(X(x, s, 0.4590f), Y(y, s, 0.4941f), s * 0.0254f, f(BLACK))
                st(BLACK, s * 0.0156f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.4785f), Y(y, s, 0.4902f), X(x, s, 0.5293f), Y(y, s, 0.4902f), stroke)
                c.drawCircle(X(x, s, 0.5176f), Y(y, s, 0.4805f), s * 0.0088f, f(BLACK))
                st(BLACK, s * 0.0059f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.5127f), Y(y, s, 0.4688f), X(x, s, 0.5469f), Y(y, s, 0.4688f), stroke)
                path.reset(); path.moveTo(X(x, s, 0.4102f), Y(y, s, 0.5293f))
                path.lineTo(X(x, s, 0.5000f), Y(y, s, 0.5254f))
                path.lineTo(X(x, s, 0.5156f), Y(y, s, 0.5391f))
                path.lineTo(X(x, s, 0.5156f), Y(y, s, 0.5957f))
                path.lineTo(X(x, s, 0.4980f), Y(y, s, 0.6094f))
                path.lineTo(X(x, s, 0.4219f), Y(y, s, 0.6094f))
                path.lineTo(X(x, s, 0.4023f), Y(y, s, 0.5859f))
                path.lineTo(X(x, s, 0.4004f), Y(y, s, 0.5469f))
                path.close()
                c.drawPath(path, f(BLACK))
                path.reset(); path.moveTo(X(x, s, 0.5176f), Y(y, s, 0.5195f))
                path.lineTo(X(x, s, 0.5859f), Y(y, s, 0.5117f))
                path.lineTo(X(x, s, 0.6104f), Y(y, s, 0.5176f))
                path.lineTo(X(x, s, 0.6113f), Y(y, s, 0.5645f))
                path.lineTo(X(x, s, 0.5859f), Y(y, s, 0.5762f))
                path.lineTo(X(x, s, 0.5176f), Y(y, s, 0.5762f))
                path.close()
                c.drawPath(path, f(BLACK))
                for (i in 0..3) c.drawRect(X(x, s, (552f + 60f + i * 0f) / 1024f), Y(y, s, (356f + i * 12f + 180f) / 1024f), X(x, s, (566f + 60f) / 1024f), Y(y, s, (361f + i * 12f + 180f) / 1024f), clear)
                path.reset(); path.moveTo(X(x, s, 0.3730f), Y(y, s, 0.5664f))
                path.lineTo(X(x, s, 0.3770f), Y(y, s, 0.6055f))
                path.lineTo(X(x, s, 0.4395f), Y(y, s, 0.6309f))
                path.lineTo(X(x, s, 0.5078f), Y(y, s, 0.6113f))
                path.lineTo(X(x, s, 0.5469f), Y(y, s, 0.5977f))
                c.drawPath(path, st(BLACK, s * 0.0068f))
                st(BLACK, s * 0.0117f); stroke.strokeCap = PaintCap.ROUND; c.drawLine(X(x, s, 0.5469f), Y(y, s, 0.5762f), X(x, s, 0.5586f), Y(y, s, 0.6055f), stroke)
                path.reset(); path.moveTo(X(x, s, 0.6562f), Y(y, s, 0.2559f))
                path.lineTo(X(x, s, 0.6504f), Y(y, s, 0.3320f))
                path.lineTo(X(x, s, 0.6406f), Y(y, s, 0.3857f))
                path.lineTo(X(x, s, 0.6055f), Y(y, s, 0.4199f))
                path.lineTo(X(x, s, 0.5664f), Y(y, s, 0.4316f))
                path.lineTo(X(x, s, 0.5371f), Y(y, s, 0.4414f))
                path.lineTo(X(x, s, 0.5176f), Y(y, s, 0.4648f))
                c.drawPath(path, st(BLACK, s * 0.0049f))
                path.reset(); path.moveTo(X(x, s, 0.5977f), Y(y, s, 0.2266f))
                path.lineTo(X(x, s, 0.6445f), Y(y, s, 0.2227f))
                path.cubicTo(X(x, s, 0.6719f), Y(y, s, 0.2344f), X(x, s, 0.6895f), Y(y, s, 0.2695f), X(x, s, 0.6816f), Y(y, s, 0.2969f))
                path.lineTo(X(x, s, 0.6758f), Y(y, s, 0.3184f))
                path.lineTo(X(x, s, 0.6836f), Y(y, s, 0.3320f))
                c.drawPath(path, st(BLACK, s * 0.0166f))
                st(BLACK, s * 0.0234f); stroke.strokeCap = PaintCap.ROUND; c.drawLine(X(x, s, 0.5859f), Y(y, s, 0.2266f), X(x, s, 0.6270f), Y(y, s, 0.2266f), stroke)
                st(BLACK, s * 0.0117f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.6074f), Y(y, s, 0.3301f), X(x, s, 0.6504f), Y(y, s, 0.3340f), stroke)
                st(BLACK, s * 0.0078f); stroke.strokeCap = PaintCap.BUTT; c.drawLine(X(x, s, 0.6113f), Y(y, s, 0.3203f), X(x, s, 0.6113f), Y(y, s, 0.3438f), stroke)
                st(BLACK, s * 0.0176f); stroke.strokeCap = PaintCap.ROUND; c.drawLine(X(x, s, 0.7480f), Y(y, s, 0.4980f), X(x, s, 0.7832f), Y(y, s, 0.6055f), stroke)
                rect.set(X(x, s, 0.7363f), Y(y, s, 0.4902f), X(x, s, 0.7656f), Y(y, s, 0.5137f)); c.drawRoundRect(rect, s * .004f, s * .004f, f(BLACK))
                path.reset(); path.moveTo(X(x, s, 0.6426f), Y(y, s, 0.5508f))
                path.cubicTo(X(x, s, 0.6738f), Y(y, s, 0.4844f), X(x, s, 0.7520f), Y(y, s, 0.4414f), X(x, s, 0.8145f), Y(y, s, 0.4629f))
                path.lineTo(X(x, s, 0.7852f), Y(y, s, 0.4688f))
                path.cubicTo(X(x, s, 0.7188f), Y(y, s, 0.4746f), X(x, s, 0.6738f), Y(y, s, 0.5078f), X(x, s, 0.6426f), Y(y, s, 0.5508f))
                path.close()
                c.drawPath(path, f(BLACK))
                c.drawCircle(X(x, s, 0.7812f), Y(y, s, 0.6055f), s * 0.0371f, f(BLACK))
                c.drawCircle(X(x, s, 0.2148f), Y(y, s, 0.6055f), s * 0.0117f, f(BLACK))
                c.drawCircle(X(x, s, 0.2051f), Y(y, s, 0.5840f), s * 0.0078f, f(BLACK))
                c.drawCircle(X(x, s, 0.2705f), Y(y, s, 0.4082f), s * 0.0117f, f(BLACK))
                c.drawCircle(X(x, s, 0.2705f), Y(y, s, 0.4082f), s * 0.0039f, clear)
                rect.set(X(x, s, 0.7422f), Y(y, s, 0.3320f), X(x, s, 0.7559f), Y(y, s, 0.4121f)); c.drawRect(rect, f(BLACK))
                c.drawCircle(X(x, s, 0.7188f), Y(y, s, 0.3711f), s * 0.0078f, f(BLACK))
                c.restoreToCount(checkpoint)
            }
            CHOIR -> for (i in 0..2) draw(c, PERSON * 16 + code % 16,
                x + s * (-.24f + i * .25f), y + s * .05f, s * .9f, alpha, layer)
            MARACA -> { // a maraca: one smooth outline, a pear-shaped head that pinches into a waist and a round-ended grip
                fill.color = tint; fill.alpha = opacity(tint)
                path.reset(); path.moveTo(X(x, s, .5f), Y(y, s, .105f))
                path.cubicTo(X(x, s, .59f), Y(y, s, .105f), X(x, s, .64f), Y(y, s, .18f), X(x, s, .64f), Y(y, s, .3f))
                path.cubicTo(X(x, s, .64f), Y(y, s, .43f), X(x, s, .56f), Y(y, s, .5f), X(x, s, .54f), Y(y, s, .6f))
                path.cubicTo(X(x, s, .53f), Y(y, s, .66f), X(x, s, .55f), Y(y, s, .7f), X(x, s, .552f), Y(y, s, .76f))
                path.lineTo(X(x, s, .552f), Y(y, s, .855f))
                path.quadTo(X(x, s, .552f), Y(y, s, .905f), X(x, s, .5f), Y(y, s, .905f))
                path.quadTo(X(x, s, .448f), Y(y, s, .905f), X(x, s, .448f), Y(y, s, .855f))
                path.lineTo(X(x, s, .448f), Y(y, s, .76f))
                path.cubicTo(X(x, s, .45f), Y(y, s, .7f), X(x, s, .47f), Y(y, s, .66f), X(x, s, .46f), Y(y, s, .6f))
                path.cubicTo(X(x, s, .44f), Y(y, s, .5f), X(x, s, .36f), Y(y, s, .43f), X(x, s, .36f), Y(y, s, .3f))
                path.cubicTo(X(x, s, .36f), Y(y, s, .18f), X(x, s, .41f), Y(y, s, .105f), X(x, s, .5f), Y(y, s, .105f))
                path.close(); c.drawPath(path, fill)
            }
            TAMBOURINE -> { // a D-shaped tambourine: a black frame, five painted jingles sitting across the curve
                val checkpoint = c.saveLayer(x, y, x + s, y + s, null)
                val ox = X(x, s, .6f); val oy = Y(y, s, .53f); val r = s * .335f
                for (deg in floatArrayOf(-93f, -136f, 180f, 136f, 93f)) {
                    val a = deg * PI.toFloat() / 180f
                    c.drawCircle(ox + cos(a) * r, oy + sin(a) * r, s * .078f, f(tint))
                }
                val clear = Paint(true).apply { blend = Blend.DST_OUT; style = PaintStyle.STROKE; strokeWidth = s * .05f }
                val frameTop = -63f
                rect.set(ox - r, oy - r, ox + r, oy + r)
                path.reset(); path.arcTo(rect, frameTop, -(360f + 2 * frameTop), true); path.close()
                c.drawPath(path, clear)
                st(BLACK, s * .022f); stroke.strokeJoin = PaintJoin.MITER
                c.drawPath(path, stroke)
                c.restoreToCount(checkpoint)
            }
            TRAFFIC -> { // a traffic light: a black housing in three bays, painted lamps with a black rim, a black pole
                val checkpoint = c.saveLayer(x, y, x + s, y + s, null)
                c.drawRect(X(x, s, .48f), Y(y, s, .78f), X(x, s, .52f), Y(y, s, 1f), f(BLACK))
                for (i in 0..2) {
                    val top = .12f + i * .228f
                    rect.set(X(x, s, .39f), Y(y, s, top), X(x, s, .61f), Y(y, s, top + .22f))
                    c.drawRoundRect(rect, s * (if (i == 1) .004f else .02f), s * (if (i == 1) .004f else .02f), f(BLACK))
                }
                // square the inner corners of the end bays so only the outside of the housing is rounded
                c.drawRect(X(x, s, .39f), Y(y, s, .3f), X(x, s, .61f), Y(y, s, .34f), f(BLACK))
                c.drawRect(X(x, s, .39f), Y(y, s, .576f), X(x, s, .61f), Y(y, s, .6f), f(BLACK))
                val lamp = if (layer == 2) Paint(true).apply { blend = Blend.DST_OUT } else f(tint)
                for (i in 0..2) {
                    val ly = Y(y, s, .23f + i * .228f)
                    c.drawCircle(cx, ly, s * .087f, lamp)
                    c.drawCircle(cx, ly, s * .066f, st(BLACK, s * .013f))
                }
                c.restoreToCount(checkpoint)
            }
            DIODE_DISC -> {
                c.drawLine(x, cy, x + s, cy, st(IN_NAVY, s * .008f))
                c.drawCircle(cx, cy, s * .395f, f(tint))
                c.drawLine(x + s * .1f, cy, x + s * .9f, cy, st(BLACK, s * .016f))
                path.reset(); path.moveTo(x + s * .41f, y + s * .37f)
                path.lineTo(x + s * .41f, y + s * .63f); path.lineTo(x + s * .62f, cy); path.close()
                c.drawPath(path, f(BLACK))
                c.drawLine(x + s * .64f, y + s * .37f, x + s * .64f, y + s * .63f, stroke)
            }
            TRUMPET -> {
                c.drawLine(x + s * .12f, y + s * .44f, x + s * .7f, y + s * .44f, st(tint, s * .07f))
                c.drawLine(x + s * .12f, y + s * .38f, x + s * .12f, y + s * .51f, stroke)
                c.drawRoundRect(RectF(x + s * .3f, y + s * .44f, x + s * .57f, y + s * .71f), s * .1f, s * .1f, stroke)
                for (i in 0..2) c.drawLine(x + s * (.34f + i * .085f), y + s * .28f,
                    x + s * (.34f + i * .085f), y + s * .52f, st(tint, s * .035f))
                path.reset(); path.moveTo(x + s * .6f, y + s * .4f)
                path.quadTo(x + s * .8f, y + s * .35f, x + s * .885f, y + s * .1f)
                path.lineTo(x + s * .885f, y + s * .78f)
                path.quadTo(x + s * .8f, y + s * .53f, x + s * .6f, y + s * .48f)
                path.close(); c.drawPath(path, f(tint))
            }
            SAW -> { // a jigsaw blade: a short painted shank, a long black blade with fine teeth down its left edge
                rect.set(X(x, s, .468f), Y(y, s, .07f), X(x, s, .532f), Y(y, s, .25f)); c.drawRoundRect(rect, s * .025f, s * .025f, f(tint))
                c.drawRect(X(x, s, .452f), Y(y, s, .2f), X(x, s, .548f), Y(y, s, .245f), fill)
                path.reset(); path.moveTo(X(x, s, .465f), Y(y, s, .245f)); path.lineTo(X(x, s, .54f), Y(y, s, .245f))
                path.lineTo(X(x, s, .54f), Y(y, s, .9f)); path.lineTo(X(x, s, .5f), Y(y, s, .95f)); path.lineTo(X(x, s, .465f), Y(y, s, .925f))
                var ty = .925f
                while (ty > .29f) { path.lineTo(X(x, s, .438f), Y(y, s, ty - .018f)); path.lineTo(X(x, s, .465f), Y(y, s, ty - .045f)); ty -= .045f }
                path.close(); c.drawPath(path, f(BLACK))
            }
        }
    }

    /** Pictograms for the 16 punch-in effects (order as in [com.moperator.audio.Fx]). */
    private fun X(x: Float, s: Float, f: Float) = x + s * f
    private fun Y(y: Float, s: Float, f: Float) = y + s * f

    fun drawFx(c: Canvas, fx: Int, x: Float, y: Float, s: Float) {
        val cx = x + s / 2
        val cy = y + s / 2
        val r = s * 0.34f
        fill.alpha = 255
        stroke.alpha = 255
        when (fx) {
            // 0..7 are drawn in the cell's own coordinates: X(f), Y(f) are fractions of the cell
            0 -> { // tape stop: a raised hand, four slim fingers apart, thumb out to the right
                fill.color = TINTS[BR]
                val fingers = arrayOf(floatArrayOf(0.285f, 0.32f), floatArrayOf(0.375f, 0.165f), floatArrayOf(0.465f, 0.1f), floatArrayOf(0.56f, 0.16f))
                for (f in fingers) {
                    rect.set(X(x, s, f[0]), Y(y, s, f[1]), X(x, s, f[0] + 0.062f), Y(y, s, 0.62f))
                    c.drawRoundRect(rect, s * 0.031f, s * 0.031f, fill)
                }
                path.reset()
                path.moveTo(X(x, s, 0.285f), Y(y, s, 0.5f))
                path.lineTo(X(x, s, 0.622f), Y(y, s, 0.5f))
                path.lineTo(X(x, s, 0.64f), Y(y, s, 0.63f))
                path.lineTo(X(x, s, 0.77f), Y(y, s, 0.51f))
                path.cubicTo(X(x, s, 0.82f), Y(y, s, 0.47f), X(x, s, 0.88f), Y(y, s, 0.52f), X(x, s, 0.84f), Y(y, s, 0.57f))
                path.lineTo(X(x, s, 0.68f), Y(y, s, 0.76f))
                path.cubicTo(X(x, s, 0.64f), Y(y, s, 0.8f), X(x, s, 0.6f), Y(y, s, 0.81f), X(x, s, 0.57f), Y(y, s, 0.81f))
                path.lineTo(X(x, s, 0.52f), Y(y, s, 0.9f))
                path.lineTo(X(x, s, 0.265f), Y(y, s, 0.9f))
                path.lineTo(X(x, s, 0.32f), Y(y, s, 0.76f))
                path.cubicTo(X(x, s, 0.29f), Y(y, s, 0.72f), X(x, s, 0.285f), Y(y, s, 0.68f), X(x, s, 0.285f), Y(y, s, 0.62f))
                path.close()
                c.drawPath(path, fill)
            }
            1 -> { // reverse: a road with two lanes curving in from above and below to an arrow tip
                fill.color = Pal.INK
                c.drawRect(X(x, s, 0.1f), Y(y, s, 0.445f), X(x, s, 0.9f), Y(y, s, 0.525f), fill)
                for (sg in intArrayOf(-1, 1)) {
                    fun py(f: Float) = Y(y, s, 0.485f + sg * (0.485f - f))
                    // the lane: between an outer and an inner edge that both run into the road
                    path.reset()
                    path.moveTo(X(x, s, 0.525f), py(0.1f))
                    path.cubicTo(X(x, s, 0.52f), py(0.3f), X(x, s, 0.37f), py(0.44f), X(x, s, 0.1f), py(0.445f))
                    path.lineTo(X(x, s, 0.38f), py(0.445f))
                    path.cubicTo(X(x, s, 0.56f), py(0.4f), X(x, s, 0.665f), py(0.28f), X(x, s, 0.665f), py(0.1f))
                    path.close()
                    c.drawPath(path, fill)
                    // the thin pale line between the two lanes
                    stroke.color = PALE
                    stroke.strokeWidth = s * 0.016f
                    stroke.strokeCap = PaintCap.BUTT
                    path.reset()
                    path.moveTo(X(x, s, 0.612f), py(0.1f))
                    path.cubicTo(X(x, s, 0.607f), py(0.29f), X(x, s, 0.5f), py(0.395f), X(x, s, 0.33f), py(0.432f))
                    c.drawPath(path, stroke)
                    stroke.strokeCap = PaintCap.ROUND
                }
            }
            2 -> { // half speed: a speed-limit sign, square-cut 50
                stroke.color = TINTS[GN]
                stroke.strokeWidth = s * 0.09f
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.5f), s * 0.365f, stroke)
                stroke.color = Pal.INK
                stroke.strokeWidth = s * 0.048f
                stroke.strokeCap = PaintCap.SQUARE
                stroke.strokeJoin = PaintJoin.MITER
                path.reset() // 5
                path.moveTo(X(x, s, 0.46f), Y(y, s, 0.385f))
                path.lineTo(X(x, s, 0.3f), Y(y, s, 0.385f))
                path.lineTo(X(x, s, 0.3f), Y(y, s, 0.495f))
                path.lineTo(X(x, s, 0.43f), Y(y, s, 0.495f))
                path.cubicTo(X(x, s, 0.47f), Y(y, s, 0.495f), X(x, s, 0.47f), Y(y, s, 0.495f), X(x, s, 0.47f), Y(y, s, 0.54f))
                path.lineTo(X(x, s, 0.47f), Y(y, s, 0.585f))
                path.cubicTo(X(x, s, 0.47f), Y(y, s, 0.625f), X(x, s, 0.47f), Y(y, s, 0.625f), X(x, s, 0.43f), Y(y, s, 0.625f))
                path.lineTo(X(x, s, 0.3f), Y(y, s, 0.625f))
                c.drawPath(path, stroke)
                stroke.strokeCap = PaintCap.ROUND
                rect.set(X(x, s, 0.53f), Y(y, s, 0.385f), X(x, s, 0.7f), Y(y, s, 0.625f)) // 0
                c.drawRoundRect(rect, s * 0.06f, s * 0.06f, stroke)
                stroke.strokeJoin = PaintJoin.ROUND
            }
            3 -> { // repeat: a thin open ring ending at the bottom in a solid wedge pointing left
                stroke.color = Pal.INK
                stroke.strokeWidth = s * 0.04f
                stroke.strokeCap = PaintCap.BUTT
                rect.set(X(x, s, 0.11f), Y(y, s, 0.1f), X(x, s, 0.9f), Y(y, s, 0.885f))
                c.drawArc(rect, 182f, 268f, false, stroke)
                stroke.strokeCap = PaintCap.ROUND
                fill.color = Pal.INK
                path.reset()
                path.moveTo(X(x, s, 0.165f), Y(y, s, 0.87f))
                path.lineTo(X(x, s, 0.485f), Y(y, s, 0.65f))
                path.quadTo(X(x, s, 0.505f), Y(y, s, 0.64f), X(x, s, 0.508f), Y(y, s, 0.665f))
                path.lineTo(X(x, s, 0.52f), Y(y, s, 0.885f))
                path.lineTo(X(x, s, 0.18f), Y(y, s, 0.885f))
                path.quadTo(X(x, s, 0.155f), Y(y, s, 0.885f), X(x, s, 0.165f), Y(y, s, 0.87f))
                path.close()
                c.drawPath(path, fill)
            }
            4 -> { // low-pass: flat, a rounded shoulder, a steep fall and a thin tail
                fill.color = TINTS[BL]
                path.reset()
                path.moveTo(X(x, s, 0.1f), Y(y, s, 0.9f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.1f))
                path.lineTo(X(x, s, 0.37f), Y(y, s, 0.1f))
                path.cubicTo(X(x, s, 0.47f), Y(y, s, 0.1f), X(x, s, 0.51f), Y(y, s, 0.17f), X(x, s, 0.545f), Y(y, s, 0.28f))
                path.lineTo(X(x, s, 0.67f), Y(y, s, 0.65f))
                path.cubicTo(X(x, s, 0.72f), Y(y, s, 0.8f), X(x, s, 0.77f), Y(y, s, 0.86f), X(x, s, 0.86f), Y(y, s, 0.86f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.86f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.9f))
                path.close()
                c.drawPath(path, fill)
            }
            5 -> { // envelope: water, its surface a row of scallops with sharp crests (runs off the cell)
                fill.color = TINTS[DR]
                path.reset()
                path.moveTo(x, Y(y, s, 1f))
                path.lineTo(x, Y(y, s, 0.5f))
                path.quadTo(X(x, s, 0.05f), Y(y, s, 0.5f), X(x, s, 0.075f), Y(y, s, 0.44f))
                var c0 = 0.075f
                while (c0 < 0.9f) {
                    val c1 = c0 + 0.1875f
                    path.cubicTo(X(x, s, c0 + 0.02f), Y(y, s, 0.5f), X(x, s, c1 - 0.02f), Y(y, s, 0.5f), X(x, s, c1), Y(y, s, 0.44f))
                    c0 = c1
                }
                path.lineTo(X(x, s, 1f), Y(y, s, 1f))
                path.close()
                c.drawPath(path, fill)
            }
            6 -> { // high-pass: a thin tail, a steep rise and a short flat top on the right
                fill.color = TINTS[GN]
                path.reset()
                path.moveTo(X(x, s, 0.1f), Y(y, s, 0.9f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.86f))
                path.lineTo(X(x, s, 0.35f), Y(y, s, 0.86f))
                path.cubicTo(X(x, s, 0.52f), Y(y, s, 0.86f), X(x, s, 0.6f), Y(y, s, 0.78f), X(x, s, 0.66f), Y(y, s, 0.6f))
                path.lineTo(X(x, s, 0.75f), Y(y, s, 0.22f))
                path.cubicTo(X(x, s, 0.78f), Y(y, s, 0.13f), X(x, s, 0.81f), Y(y, s, 0.1f), X(x, s, 0.86f), Y(y, s, 0.1f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.1f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.9f))
                path.close()
                c.drawPath(path, fill)
            }
            7 -> { // chop: a wall of small bricks with thin pale joints (runs off the cell)
                fill.color = TINTS[LB]
                c.drawRect(x, y, x + s, y + s, fill)
                stroke.color = PALE
                stroke.strokeWidth = s * 0.012f
                stroke.strokeCap = PaintCap.BUTT
                val rowH = 0.091f
                var row = 0
                var top = -0.056f
                while (top < 1f) {
                    if (top > 0f) c.drawLine(x, Y(y, s, top), x + s, Y(y, s, top), stroke)
                    var jx = if (row % 2 == 0) 0.11f else 0.225f
                    while (jx < 1f) {
                        c.drawLine(X(x, s, jx), Y(y, s, maxOf(0f, top)), X(x, s, jx), Y(y, s, minOf(1f, top + rowH)), stroke)
                        jx += 0.23f
                    }
                    top += rowH
                    row++
                }
                stroke.strokeCap = PaintCap.ROUND
            }
            8 -> { // analog lo-fi: a red reel, a pale band and a black cog with square notches
                val ox = X(x, s, 0.5f); val oy = Y(y, s, 0.5f)
                fill.color = TINTS[RD]
                c.drawCircle(ox, oy, s * 0.4f, fill)
                fill.color = PALE
                c.drawCircle(ox, oy, s * 0.31f, fill)
                fill.color = Pal.INK
                c.drawCircle(ox, oy, s * 0.255f, fill)
                fill.color = PALE
                c.save()
                for (i in 0 until 8) {
                    c.rotate(45f, ox, oy)
                    rect.set(ox - s * 0.045f, oy - s * 0.27f, ox + s * 0.045f, oy - s * 0.185f)
                    c.drawRect(rect, fill)
                }
                c.restore()
            }
            9 -> { // digital lo-fi: a transistor, tab with a hole, body, three thin legs
                fill.color = TINTS[LB]
                rect.set(X(x, s, 0.365f), Y(y, s, 0.08f), X(x, s, 0.635f), Y(y, s, 0.545f))
                c.drawRect(rect, fill)
                fill.color = PALE
                c.drawCircle(X(x, s, 0.5f), Y(y, s, 0.175f), s * 0.042f, fill)
                c.drawRect(X(x, s, 0.365f), Y(y, s, 0.32f), X(x, s, 0.635f), Y(y, s, 0.33f), fill)
                fill.color = TINTS[LB]
                for (i in 0 until 3) {
                    val lx = X(x, s, 0.41f + i * 0.09f)
                    c.drawRect(lx - s * 0.022f, Y(y, s, 0.54f), lx + s * 0.022f, Y(y, s, 0.62f), fill)
                    c.drawRect(lx - s * 0.011f, Y(y, s, 0.6f), lx + s * 0.011f, Y(y, s, 0.9f), fill)
                }
            }
            10 -> { // spectral gate: a barcode right across the cell
                fill.color = TINTS[GN]
                val bars = floatArrayOf(0.012f, 0.01f, 0.025f, 0.012f, 0.008f, 0.015f, 0.03f, 0.01f, 0.012f, 0.02f, 0.008f, 0.012f, 0.028f, 0.01f, 0.015f, 0.012f, 0.008f, 0.024f, 0.012f, 0.01f, 0.03f, 0.012f, 0.015f, 0.008f, 0.02f, 0.012f, 0.01f, 0.026f)
                val gaps = floatArrayOf(0.022f, 0.015f, 0.02f, 0.028f, 0.014f, 0.02f, 0.016f, 0.025f, 0.018f)
                var bx = 0.1f
                var i = 0
                while (bx < 0.9f) {
                    val w = bars[i % bars.size] * 1.4f
                    c.drawRect(X(x, s, bx), Y(y, s, 0.05f), X(x, s, minOf(0.9f, bx + w)), Y(y, s, 0.95f), fill)
                    bx += w + gaps[i % gaps.size] * 1.1f
                    i++
                }
            }
            11 -> { // tonal: a seven-pointed star
                fill.color = TINTS[G2]
                path.reset()
                for (i in 0 until 14) {
                    val a = i * PI / 7 - PI / 2
                    val rr = s * if (i % 2 == 0) 0.4f else 0.2f
                    val px = X(x, s, 0.5f) + cos(a).toFloat() * rr
                    val py = Y(y, s, 0.5f) + sin(a).toFloat() * rr
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                c.drawPath(path, fill)
            }
            12 -> { // delay: a clock face, twelve marks, hands at eleven and six
                val ox = X(x, s, 0.5f); val oy = Y(y, s, 0.5f); val rr = s * 0.4f
                fill.color = TINTS[CR]
                c.drawCircle(ox, oy, rr, fill)
                stroke.color = PALE
                stroke.strokeCap = PaintCap.BUTT
                stroke.strokeWidth = s * 0.018f
                for (i in 0 until 12) {
                    val t = i * PI / 6
                    val ca = cos(t).toFloat(); val sa = sin(t).toFloat()
                    c.drawLine(ox + ca * rr * 0.76f, oy + sa * rr * 0.76f, ox + ca * rr * 0.93f, oy + sa * rr * 0.93f, stroke)
                }
                stroke.strokeCap = PaintCap.ROUND
                stroke.strokeWidth = s * 0.03f
                val ha = -2.2
                c.drawLine(ox, oy, ox + cos(ha).toFloat() * rr * 0.62f, oy + sin(ha).toFloat() * rr * 0.62f, stroke)
                c.drawLine(ox, oy, ox, oy + rr * 0.72f, stroke)
            }
            13 -> { // spectral delay: a claw hammer on its side: handle to the right, a waisted neck
                // with a flat foot below and a long thin claw curling over the top
                fill.color = TINTS[NV]
                path.reset()
                path.moveTo(X(x, s, 0.1f), Y(y, s, 0.49f))
                path.quadTo(X(x, s, 0.165f), Y(y, s, 0.48f), X(x, s, 0.18f), Y(y, s, 0.42f))
                path.cubicTo(X(x, s, 0.2f), Y(y, s, 0.3f), X(x, s, 0.26f), Y(y, s, 0.17f), X(x, s, 0.42f), Y(y, s, 0.145f))
                path.cubicTo(X(x, s, 0.5f), Y(y, s, 0.132f), X(x, s, 0.6f), Y(y, s, 0.125f), X(x, s, 0.675f), Y(y, s, 0.12f))
                path.lineTo(X(x, s, 0.675f), Y(y, s, 0.155f))
                path.cubicTo(X(x, s, 0.55f), Y(y, s, 0.16f), X(x, s, 0.42f), Y(y, s, 0.17f), X(x, s, 0.37f), Y(y, s, 0.24f))
                path.cubicTo(X(x, s, 0.33f), Y(y, s, 0.31f), X(x, s, 0.35f), Y(y, s, 0.435f), X(x, s, 0.45f), Y(y, s, 0.45f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.45f))
                path.lineTo(X(x, s, 0.9f), Y(y, s, 0.64f))
                path.lineTo(X(x, s, 0.47f), Y(y, s, 0.64f))
                path.cubicTo(X(x, s, 0.4f), Y(y, s, 0.645f), X(x, s, 0.36f), Y(y, s, 0.69f), X(x, s, 0.36f), Y(y, s, 0.75f))
                path.cubicTo(X(x, s, 0.36f), Y(y, s, 0.81f), X(x, s, 0.4f), Y(y, s, 0.85f), X(x, s, 0.47f), Y(y, s, 0.855f))
                path.lineTo(X(x, s, 0.47f), Y(y, s, 0.92f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.92f))
                path.lineTo(X(x, s, 0.1f), Y(y, s, 0.855f))
                path.cubicTo(X(x, s, 0.17f), Y(y, s, 0.85f), X(x, s, 0.21f), Y(y, s, 0.81f), X(x, s, 0.21f), Y(y, s, 0.75f))
                path.cubicTo(X(x, s, 0.21f), Y(y, s, 0.69f), X(x, s, 0.17f), Y(y, s, 0.645f), X(x, s, 0.1f), Y(y, s, 0.64f))
                path.close()
                c.drawPath(path, fill)
            }
            14 -> { // freeze: a snowflake, three pairs of branches on each arm, a hollow hexagon heart
                val ox = X(x, s, 0.5f); val oy = Y(y, s, 0.5f); val rr = s * 0.4f
                stroke.color = Pal.INK
                stroke.strokeCap = PaintCap.BUTT
                for (i in 0 until 6) {
                    val t = i * PI / 3
                    val ca = cos(t).toFloat(); val sa = sin(t).toFloat()
                    stroke.strokeWidth = s * 0.05f
                    c.drawLine(ox + ca * rr * 0.27f, oy + sa * rr * 0.27f, ox + ca * rr, oy + sa * rr, stroke)
                    stroke.strokeWidth = s * 0.032f
                    for ((d, len) in arrayOf(0.45f to 0.34f, 0.64f to 0.28f, 0.83f to 0.2f)) {
                        val bx = ox + ca * rr * d; val by = oy + sa * rr * d
                        for (sg in intArrayOf(-1, 1)) {
                            val b = t + sg * PI / 4
                            c.drawLine(bx, by, bx + cos(b).toFloat() * rr * len, by + sin(b).toFloat() * rr * len, stroke)
                        }
                    }
                }
                stroke.strokeCap = PaintCap.ROUND
                fun hex(rad: Float) {
                    path.reset()
                    for (i in 0 until 6) {
                        val t = i * PI / 3 + PI / 6
                        val px = ox + cos(t).toFloat() * rad; val py = oy + sin(t).toFloat() * rad
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    path.close()
                }
                fill.color = Pal.INK
                hex(rr * 0.3f); c.drawPath(path, fill)
                fill.color = PALE
                hex(rr * 0.17f); c.drawPath(path, fill)
                fill.color = Pal.INK
                hex(rr * 0.08f); c.drawPath(path, fill)
            }
            else -> { // phaser: one period of a sine, from the middle on the left, rising
                stroke.color = TINTS[LB]
                stroke.strokeWidth = s * 0.035f
                stroke.strokeCap = PaintCap.BUTT
                path.reset()
                for (i in 0..64) {
                    val f = 0.05f + 0.92f * i / 64f
                    val py = Y(y, s, 0.5f - 0.29f * sin(2 * PI * (f - 0.05f)).toFloat())
                    if (i == 0) path.moveTo(X(x, s, f), py) else path.lineTo(X(x, s, f), py)
                }
                c.drawPath(path, stroke)
                stroke.strokeCap = PaintCap.ROUND
            }
        }
    }
}
