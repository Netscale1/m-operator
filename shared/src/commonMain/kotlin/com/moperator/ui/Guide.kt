package com.moperator.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Remembers where a control sits on screen, so the guide can point at it. */
fun Modifier.anchor(state: AppState, key: String): Modifier =
    onGloballyPositioned { state.anchors[key] = it.boundsInRoot() }

/** As [anchor], but with the parts a scrolling parent cuts off still counted. */
internal fun Modifier.wholeAnchor(state: AppState, key: String): Modifier =
    onGloballyPositioned { state.anchors[key] = Rect(it.positionInRoot(), it.size.toSize()) }

/** Places the child so its point ([ax], [ay]) of itself lands on ([x], [y]) of the parent. */
private fun Modifier.placeAt(x: Float, y: Float, ax: Float, ay: Float) = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
    layout(c.maxWidth, c.maxHeight) {
        val px = (x - p.width * ax).roundToInt().coerceIn(0, (c.maxWidth - p.width).coerceAtLeast(0))
        val py = (y - p.height * ay).roundToInt().coerceIn(0, (c.maxHeight - p.height).coerceAtLeast(0))
        p.place(px, py)
    }
}

internal data class Tag(val key: String, val text: String, val color: Color, val fx: Float, val fy: Float, val ax: Float, val ay: Float, val dx: Float = 0f, val dy: Float = 0f, val arrow: Int = 0, val dark: Boolean = false)

/** An arrow head, 0 up, 1 down, 2 left, 3 right, in [color]. */
/** Move only the pointer, keeping the caption and its hit area stationary. */
@Composable
private fun Modifier.guidePointer(dir: Int, periodMs: Int = 750): Modifier {
    val pace = LocalPace.current
    val inset = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(pace, periodMs) {
        val start = pace.frame { it }
        while (true) pace.frame {
            val phase = (it - start) / 1_000_000f / periodMs % 1f * 2f
            inset.floatValue = 3.2f * FastOutSlowInEasing.transform(if (phase < 1f) phase else 2f - phase)
        }
    }
    return graphicsLayer {
        val px = (inset.floatValue - 3.2f) * density
        translationX = when (dir) { 2 -> px; 3 -> -px; else -> 0f }
        translationY = when (dir) { 0 -> px; 1 -> -px; else -> 0f }
    }
}

@Composable
internal fun Arrow(dir: Int, color: Color, big: Boolean = false, periodMs: Int = if (color == Color(Pal.MUSTARD)) 650 else 750) {
    val w = if (dir < 2) (if (big) 30.dp else 26.dp) else (if (big) 26.dp else 22.dp)
    val h = if (dir < 2) (if (big) 28.dp else 26.dp) else (if (big) 30.dp else 26.dp)
    androidx.compose.foundation.Canvas(Modifier.size(w, h).guidePointer(dir, periodMs)) {
        // Extend the stem under the caption through the whole oscillation.
        val reach = 4.dp.toPx()
        val base = when (dir) {
            0 -> center.copy(y = size.height + reach)
            1 -> center.copy(y = -reach)
            2 -> center.copy(x = size.width + reach)
            else -> center.copy(x = -reach)
        }
        drawLine(color, center, base, 3.dp.toPx())
        val p = androidx.compose.ui.graphics.Path()
        when (dir) {
            0 -> { p.moveTo(size.width / 2, 0f); p.lineTo(size.width, size.height * .76f); p.lineTo(0f, size.height * .76f) }
            1 -> { p.moveTo(size.width / 2, size.height); p.lineTo(size.width, size.height * .24f); p.lineTo(0f, size.height * .24f) }
            2 -> { p.moveTo(0f, size.height / 2); p.lineTo(size.width * .76f, 0f); p.lineTo(size.width * .76f, size.height) }
            else -> { p.moveTo(size.width, size.height / 2); p.lineTo(size.width * .24f, 0f); p.lineTo(size.width * .24f, size.height) }
        }
        p.close()
        drawPath(p, color)
    }
}

/**
 * GUIDE: the app stays visible underneath, faded, with a coloured tag on every control saying what
 * it does. Tap anywhere to close; the TUTORIAL tab opens the longer text guide.
 */
internal fun guideTags(state: AppState, upperPage: Int, lowerPage: Int): List<Tag> {
    // Large screens show two upper cards, [upperPage] and the one before it, and the XY pad beside the keypad.
    if (state.anchors["xy"] != null) {
        val first = cardTags(state, upperPage - 1, 0).filter { it.key == "upper" }.map { it.copy(key = "first") }
        val xy = cardTags(state, upperPage, 1).filter { it.key == "lower" }.map { it.copy(key = "xy") }
        // Nothing waits beside the first card or the keypad here, so their swipe hints go.
        return (cardTags(state, upperPage, 0) + first + xy).filterNot {
            it.text == "MORE TOOLS" && (it.key == "first" || it.key == "lower")
        }
    }
    return cardTags(state, upperPage, lowerPage)
}

private fun cardTags(state: AppState, upperPage: Int, lowerPage: Int): List<Tag> {
    fun hint(key: String, text: String, x: Float, y: Float, color: Color = NAVY, arrow: Int = 0, dark: Boolean = false) =
        Tag(key, text, color, x, y, .5f, .5f, arrow = arrow, dark = dark)
    val green = Color(Pal.GREEN)
    val yellow = Color(Pal.MUSTARD)
    val red = Color(Pal.CRIMSON)
    val upper = when (upperPage) {
        1 -> listOf(
            hint("upper", "OVERVIEW OF CURRENTLY\nSELECTED PATTERN", .30f, .17f, green),
            hint("upper", "TAP TO\nSELECT\nPATTERN", .25f, .41f, Color(Pal.BROWN), 3),
            hint("upper", "COPY MODE\n(ON/OFF)", .87f, .45f, red, 1),
            hint("upper", "LINK MODE\n(ON/OFF)", .72f, .73f, Color(Pal.TEAL), 3))
        2 -> listOf(hint("upper", "SLIDE TO\nADJUST\nLEVELS", .5f, .57f, NAVY, 4),
            hint("upper", "TAP TO\nMUTE\nTRACK", .94f, .86f, Color(Pal.ORANGE), 2))
        3 -> listOf(hint("upper", "SPEED, KEY AND\nSWING AFFECTS\nALL TRACKS", .5f, .50f, green))
        4 -> listOf(hint("upper", "PINCH TO ZOOM\nSLIDE TO PAN", .5f, .13f),
            hint("upper", "DRAG IN/OUT\nPOINTS TO\nEDIT SAMPLE", .5f, .50f, yellow, 5),
            hint("upper", "SELECT SAMPLE\nON KEYPAD", .23f, .87f, green, 1))
        else -> listOf(hint("upper", "TAP TO\nPREVIEW\nSONG", .2f, .5f, red),
            hint("upper", "ADJUST\nVIDEO\nFILTER", .5f, .5f, yellow, 4, dark = true),
            hint("upper", "MORE TOOLS", .90f, .5f, INK, 3))
    }
    val lower = when {
        lowerPage == 1 && state.edit && state.fxPanel -> emptyList()
        lowerPage == 1 && state.edit -> listOf(
            hint("lower", "DRAW CURVES\nFOR PITCH\nCHANGES", .5f, .25f, yellow),
            hint("lower", "DRAW CURVES\nFOR FILTER\nCHANGES", .5f, .75f, red))
        lowerPage == 1 -> listOf(
            hint("lower", "VIDEO 1", .13f, .08f, red), hint("lower", "VIDEO 2", .87f, .08f, red),
            hint("lower", "VIDEO 3", .13f, .83f, red), hint("lower", "VIDEO 4", .87f, .83f, red),
            hint("lower", "EDIT VIDEO\nIN FX MODE", .17f, .17f, red),
            hint("lower", "APPLY FILTER\nAND PITCH ON\nTRACK 1–4", .19f, .45f),
            hint("lower", "SLIDE TO\nADJUST\nFILTER", .5f, .33f, NAVY, 4),
            hint("lower", "SLIDE TO\nADJUST\nPITCH", .5f, .67f, NAVY, 5))
        state.fxPanel -> listOf(hint("lower", if (state.edit) "TAP TO ADD\nOR REMOVE\nEFFECT" else "HOLD TO\nAPPLY\nEFFECT",
            .23f, .1f, if (state.edit) Color(Pal.ORANGE) else yellow, 2, dark = !state.edit),
            hint("lower", "MORE TOOLS", .90f, .43f, INK, 3)) + if (state.edit) listOf(
            hint("lower", "SLIDE TO\nCHANGE\nEFFECT", .60f, .53f, Color(Pal.BROWN), 4),
            hint("lower", "HOLD TO\nCOMBINE\nEFFECTS", .23f, .42f, red, 2),
            hint("lower", "RIGHT: NEXT OR ADD\nLEFT: BACK OR UNDO\nTAP SEVERAL TO OPEN", .5f, .86f, green, 5)) else emptyList()
        state.edit && upperPage != 4 -> listOf(hint("lower", "EDIT SOUND\nTO PLAY ON\nEACH STEP", .23f, .1f, green, 2),
            hint("lower", "SLIDE TO\nCHANGE\nSOUND", .60f, .53f, Color(Pal.BROWN), 4),
            hint("lower", "MORE TOOLS", .90f, .43f, INK, 3))
        else -> listOf(hint("lower", "TAP TO\nPLAY\nSAMPLE", .23f, .1f, yellow, 2, dark = true),
            hint("lower", "MORE TOOLS", .90f, .43f, INK, 3))
    }
    return listOf(
        Tag("rec", "REC", Color(Pal.ORANGE), .5f, 1f, .5f, 0f, dy = 2f),
        Tag("play", "PLAY", INK, .5f, 1f, .5f, 0f, dy = 2f),
        Tag("sample", "SAMPLE", green, .5f, 1f, .5f, 0f, dy = 2f),
        Tag("menu", "FILE", Color(Pal.GREY), .5f, 1f, .5f, 0f, dy = 2f)
    ) + upper + lower +
        (if (lowerPage == 0 && !state.edit && !state.fxPanel) listOf(
            Tag("mode", "SWITCH BETWEEN\nDRUM KIT AND\nMELODIC KEYS", NAVY, 0f, 0f, 0f, 1f, dy = -2f, arrow = 1)) else emptyList()) + listOf(
        Tag("tracks", "TRACKS", NAVY, .5f, 0f, .5f, 1f, dy = 8f, arrow = 1),
        Tag("fx", "EFFECTS", FX_ON, .5f, 0f, .5f, 1f, dy = -2f, arrow = 1))
}

@Composable
fun GuideOverlay(state: AppState, upperPage: Int, lowerPage: Int) {
    val d = LocalDensity.current.density
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val tags = guideTags(state, upperPage, lowerPage)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xC8E8E4DD))
            .clickable(remember { MutableInteractionSource() }, null) { state.showGuide = false }
    ) {
        for (t in tags) {
            val anchor = state.anchors[t.key] ?: continue
            val r = if (t.key == "upper" || t.key == "lower" || t.key == "first" || t.key == "xy") Rect(anchor.left + anchor.width / 12, anchor.top, anchor.right - anchor.width / 12, anchor.bottom) else anchor
            val x = r.left + r.width * t.fx + t.dx * d
            val y = r.top + r.height * t.fy + t.dy * d
            val box: @Composable () -> Unit = {
                Label(
                    t.text, 13.sp, if (t.dark) INK else CREAM,
                    Modifier.background(t.color, RoundedCornerShape(2.dp)).padding(horizontal = 4.dp, vertical = 3.dp),
                    align = TextAlign.Start, lines = 5, spacing = 0.sp, weight = FontWeight.Normal, plain = true, literal = true,
                )
            }
            val arrowColor = if (t.color == INK || t.color == NAVY) t.color else t.color
            Box(Modifier.placeAt(x, y, t.ax, t.ay).widthIn(max = 220.dp)) {
                val top = t.key == "edit" || t.key == "rec" || t.key == "play" || t.key == "sample" || t.key == "menu"
                if (top) Column(horizontalAlignment = Alignment.CenterHorizontally) { Arrow(0, arrowColor); box() }
                else when (t.arrow) {
                    1 -> Column(horizontalAlignment = Alignment.CenterHorizontally) { box(); Arrow(1, arrowColor) }
                    2 -> Row(verticalAlignment = Alignment.CenterVertically) { Arrow(2, arrowColor); box() }
                    3 -> Row(verticalAlignment = Alignment.CenterVertically) { box(); Arrow(3, arrowColor, big = true) }
                    4 -> Column(horizontalAlignment = Alignment.CenterHorizontally) { Arrow(0, arrowColor); box(); Arrow(1, arrowColor) }
                    5 -> Row(verticalAlignment = Alignment.CenterVertically) { Arrow(2, arrowColor); box(); Arrow(3, arrowColor) }
                    else -> box()
                }
            }
        }
        // side tabs: the full text guide and the videos
        state.anchors["upper"]?.let { r ->
            Column(Modifier.placeAt(0f, r.bottom - r.height * 0.28f, 0f, 1f), horizontalAlignment = Alignment.Start) {
                androidx.compose.foundation.Canvas(Modifier.padding(start = 4.dp, bottom = 3.dp).size(20.dp, 18.dp)) { backArrow(NAVY) }
                Label(
                    "TUTORIAL", 11.sp, CREAM,
                    Modifier.clickable(interactionSource = null, indication = null) { state.showGuide = false; state.showHelp = true }.vertical().background(NAVY, RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp)).padding(horizontal = 6.dp, vertical = 10.dp),
                    weight = FontWeight.Medium,
                )
            }
        }
        state.anchors["lower"]?.let { r ->
            Column(Modifier.placeAt(0f, r.top + r.height * 0.14f, 0f, 0f), horizontalAlignment = Alignment.Start) {
                androidx.compose.foundation.Canvas(Modifier.padding(start = 4.dp, bottom = 3.dp).size(20.dp, 18.dp)) { backArrow(Color(Pal.CRIMSON)) }
                Label(
                    "YOUTUBE", 11.sp, CREAM,
                    Modifier.clickable(interactionSource = null, indication = null) {
                        uriHandler.openUri("https://www.youtube.com/watch?v=IT90jygfpdQ")
                    }.vertical().background(Color(Pal.CRIMSON), RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp)).padding(horizontal = 6.dp, vertical = 10.dp),
                    weight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun Modifier.vertical() = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = Int.MAX_VALUE, maxHeight = Int.MAX_VALUE))
    layout(p.height, p.width) { p.placeWithLayer(-(p.width - p.height) / 2, (p.width - p.height) / 2) { rotationZ = -90f } }
}

/** A short curved arrow, bent back on itself. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.backArrow(color: Color) {
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.15f, size.height * 0.95f)
        cubicTo(size.width * 0.15f, size.height * 0.35f, size.width * 0.55f, size.height * 0.2f, size.width * 0.8f, size.height * 0.35f)
    }
    drawPath(p, color, style = androidx.compose.ui.graphics.drawscope.Stroke(size.width * 0.17f))
    val a = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.52f, size.height * 0.0f); lineTo(size.width * 0.98f, size.height * 0.38f); lineTo(size.width * 0.48f, size.height * 0.68f); close()
    }
    drawPath(a, color)
}
