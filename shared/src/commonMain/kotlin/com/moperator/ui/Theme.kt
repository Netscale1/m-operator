package com.moperator.ui

import com.moperator.gfx.gfx
import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import com.moperator.gfx.Rect
import com.moperator.gfx.Typeface
import com.moperator.gfx.Typefaces
import com.moperator.res.Res
import com.moperator.gfx.typefaceFrom
import kotlinx.coroutines.runBlocking
import com.moperator.res.michroma
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

val CREAM = Color(Pal.CREAM)
val NAVY = Color(Pal.NAVY)
val INK = Color(Pal.INK)
val MUTED = Color(0xFFA9A8A3)
val TR_OFF = Color(0xFFBDBCC6)
val FX_ON = Color(0xFF8E1B2B)

val ORANGE = Color(Pal.ORANGE)

val UiFont: FontFamily
    @androidx.compose.runtime.Composable get() = FontFamily(org.jetbrains.compose.resources.Font(Res.font.michroma))
/** Michroma is wider than the system face; text is set this much smaller to keep the same width. */
const val FONT_SCALE = 0.82f

/** The same face for text drawn on canvases; set when the activity starts. */
var CanvasFont: Typeface = Typefaces.SANS_SERIF
    private set
private var CanvasFontBold: Typeface = Typefaces.DEFAULT_BOLD

fun glyphs(s: String): String = if (CanvasFont === Typefaces.SANS_SERIF) s else s.replace('1', 'I')

fun loadCanvasFont() {
    val bytes = runBlocking { Res.readBytes("font/michroma.ttf") }
    typefaceFrom(bytes, "michroma.ttf").let {
        CanvasFont = it
        CanvasFontBold = Typefaces.bold(it)
    }
}

/** Press/release that survives finger drift, so several pads can be held at once. */
fun Modifier.pressable(onPress: () -> Unit, onRelease: () -> Unit): Modifier = composed {
    val p by rememberUpdatedState(onPress)
    val r by rememberUpdatedState(onRelease)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false).consume()
            p()
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    ev.changes.forEach { it.consume() }
                    if (ev.changes.none { it.pressed }) break
                }
            } finally {
                r()
            }
        }
    }
}

@Composable
fun Label(
    text: String,
    size: TextUnit,
    color: Color = NAVY,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Start,
    lines: Int = 1,
    spacing: TextUnit = 0.5.sp,
    literal: Boolean = false,
    plain: Boolean = false,
) {
    val fontSize = if (plain) size else size * FONT_SCALE
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shown = if (literal) text else glyphs(text)
    val face = if (plain) "roboto${weight.weight}" else "michroma"
    val style = TextStyle(color = color, fontSize = fontSize, fontFamily = if (plain) PlainFont else UiFont, fontWeight = weight, textAlign = align, letterSpacing = spacing)
    // Long text wraps by Android's own measure, which needs the width up front.
    if (lines > 1 && shown.length > 500) androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        BasicText(androidx.compose.runtime.remember(shown, face, fontSize, spacing, density, width) {
            androidSpaced(shown, face, fontSize, spacing, density, width)
        }, style = style, maxLines = lines)
    } else BasicText(
        androidx.compose.runtime.remember(shown, face, fontSize, spacing, density) { androidSpaced(shown, face, fontSize, spacing, density) },
        modifier, style = style, maxLines = lines,
    )
}

private val textPaint = Paint(true)

fun DrawScope.drawLabel(
    s: String, x: Float, y: Float, size: Float, color: Color,
    align: PaintAlign = PaintAlign.LEFT, bold: Boolean = false, plain: Boolean = false,
) {
    drawIntoCanvas {
        textPaint.typeface = if (plain) Typefaces.SANS_SERIF else if (bold) CanvasFontBold else CanvasFont
        textPaint.textSize = if (plain) size else size * FONT_SCALE
        textPaint.color = color.toArgb()
        textPaint.textAlign = align
        it.gfx().drawText(if (plain) s else glyphs(s), x, y, textPaint)
    }
}

fun DrawScope.drawLabelBox(
    str: String, cx: Float, baseline: Float, capH: Float, width: Float?, color: Color,
    align: PaintAlign = PaintAlign.CENTER,
    squeeze: Float = 1f,
) {
    drawIntoCanvas {
        textPaint.typeface = CanvasFont
        textPaint.textSize = 100f
        textPaint.textScaleX = 1f
        val r = Rect()
        textPaint.getTextBounds("H", 0, 1, r)
        val cap = r.height().toFloat().coerceAtLeast(1f)
        textPaint.textSize = 100f * capH / cap
        val g = glyphs(str)
        if (width != null) {
            val w = textPaint.measureText(g).coerceAtLeast(1f)
            textPaint.textScaleX = width / w
        }
        else textPaint.textScaleX = squeeze
        textPaint.color = color.toArgb()
        textPaint.textAlign = align
        it.gfx().drawText(g, cx, baseline, textPaint)
        textPaint.textScaleX = 1f
    }
}

val UI_MUSTARD = Color(0xFFB69633)
val UI_ORANGE = Color(0xFFD64F1F)
val UI_GREEN = Color(0xFF115E41)
val UI_GEAR = Color(0xFF878C91)
val UI_PLAY = Color(0xFF000005)
val UI_TR_OFF = Color(0xFFC0BEC4)
val UI_TR_ON = Color(0xFF20255E)
val UI_FX_OFF = Color(0xFFD1BBB8)
