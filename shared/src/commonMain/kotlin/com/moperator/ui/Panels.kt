package com.moperator.ui
import androidx.compose.ui.graphics.drawscope.Stroke

import com.moperator.gfx.gfx
import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import com.moperator.gfx.Typefaces
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moperator.audio.SR
import com.moperator.audio.xyX
import com.moperator.audio.xyY
import kotlin.math.roundToInt
import com.moperator.video.VideoRenderer
import kotlin.math.abs

// ------------------------------------------------------------------ shared drawing

/** Diagonal-hatched disc used for empty steps and out-of-key notes. */
fun DrawScope.hatchCircle(c: Offset, r: Float, color: Color = Color(Pal.HATCH)) {
    val path = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
    clipPath(path) {
        val step = r * 0.24f
        var x = -2 * r
        while (x < 2 * r) {
            drawLine(color, Offset(c.x + x, c.y + r), Offset(c.x + x + 2 * r, c.y - r), r * 0.08f)
            x += step
        }
    }
}

/** A numbered ring, like a billiard ball seen from above. */
fun DrawScope.ring(c: Offset, r: Float, color: Color, label: String) {
    drawCircle(color, r, c)
    drawCircle(CREAM, r * 0.58f, c)
    drawLabel(label, c.x, c.y + r * 0.27f, r * 0.78f, INK, PaintAlign.CENTER, bold = true)
}

internal fun DrawScope.gridLines(cols: Int, rows: Int, color: Color = Color(0xFF08080C), width: Float = 2f) {
    for (i in 1 until cols) drawLine(color, Offset(size.width * i / cols, 0f), Offset(size.width * i / cols, size.height), width)
    for (i in 1 until rows) drawLine(color, Offset(0f, size.height * i / rows), Offset(size.width, size.height * i / rows), width)
}

// ------------------------------------------------------------------ upper pages

@Composable
fun VideoPage(state: AppState, renderer: VideoRenderer) {
    val emptyLabel = androidx.compose.runtime.remember { Paint(true).apply {
        typeface = com.moperator.gfx.Typefaces.SANS_SERIF
        textAlign = PaintAlign.CENTER
        color = 0xFFA13337.toInt()
    } }
    // drag up or down on the picture to change the video filter; tap for the full-screen preview
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = with(androidx.compose.ui.platform.LocalDensity.current) { maxWidth.toPx() }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // A tap, not a swipe across the picture: that leaves the preview closed.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (ch.isConsumed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            if (!ch.pressed) { state.openPreview(); break }
                        }
                    }
                }
                .verticalDrag { state.nudgeFilter(-it / width) }
        ) {
            CardCanvas(Modifier.fillMaxSize(), Color(0xFFE0DCD7), layers = 2, overlay = { layer ->
                // The opaque preview owns the renderer's mutable output bitmap while visible.
                if (layer == 1 && !state.importing && !state.preview && state.song.tracks[state.videoTrack].clip != null) drawIntoCanvas {
                    renderer.draw(it.gfx(), size.width.toInt(), size.height.toInt(), state.engine, state.song, state.engine.framesRendered, state.videoClock.frame, previewTrack = state.videoTrack)
                }
            }) { layer ->
                if (!state.importing) state.frame
                if (state.emptyTrack) {
                    if (layer != 0) return@CardCanvas
                    clipRect {
                        var x = -size.height
                        while (x < size.width) {
                            drawLine(Color(0xFFD8D5D1), Offset(x, size.height), Offset(x + size.height, 0f), size.width * 0.0032f)
                            x += size.width / 56
                        }
                    }
                    drawIntoCanvas {
                        emptyLabel.textSize = size.height * 0.0385f
                        emptyLabel.textScaleX = 1f
                        emptyLabel.textScaleX = size.width * 0.2643f / emptyLabel.measureText("TRACK EMPTY")
                        it.gfx().drawText("TRACK EMPTY", size.width / 2, size.height * 0.5125f, emptyLabel)
                    }
                    return@CardCanvas
                }
            }
        }
    }
}

private const val PT_TOP = 382.5f / 1200
private const val PT_LEFT = 245f / 1200
private const val PT_RIGHT = 965f / 1200
private const val PT_BOTTOM = 1162.5f / 1200
private const val LINK_ROWS = 7
// Eight frames per phase at 60 Hz. Keep the same duration at other refresh rates.
private const val PATTERN_BLINK_PHASE_NS = 133_333_333L
private val PT_RING = Color(0xFFA49E9A)
private val PT_FACE = Color(0xFFE8E4DD)

@Composable
fun PatternPage(state: AppState) {
    val blinkOn by remember(state, state.pattern, state.linkPosition, state.copyMode, state.linkMode, state.playing) {
        val start = state.frame
        derivedStateOf { ((state.frame - start) / PATTERN_BLINK_PHASE_NS) % 2L == 0L }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val cw = w * ((PT_RIGHT - PT_LEFT) / 4)
        val ch = h * ((PT_BOTTOM - PT_TOP) / 4)
        CardCanvas(Modifier.fillMaxSize(), Color(0xFFDFD9C9)) { layer ->
            state.version
            state.step
            stepPreview(state, Offset(size.width * 0.15f, size.height * 0.05f), Size(size.width * 0.8f, size.height * 0.24f), layer)
            val linked = state.linkMode || state.chain.size > 1
            val order = if (state.linkMode) state.linkOrder else if (linked) state.chain.asList() else emptyList()
            val active = if (state.playing) state.linkPosition else 0
            val cellW = size.width * (PT_RIGHT - PT_LEFT) / 4
            val cellH = size.height * (PT_BOTTOM - PT_TOP) / 4
            val r = size.width / 15
            for (p in 0 until 16) {
                val c = Offset(size.width * PT_LEFT + (p % 4 + 0.5f) * cellW, size.height * PT_TOP + (p / 4 + 0.5f) * cellH)
                val col = when {
                    state.copyMode -> if (p in state.picks || (p == state.copySource && blinkOn)) PT_RED else PT_RING
                    linked -> when {
                        p == order.getOrNull(active) -> if (blinkOn) PT_BLUE else PT_RING
                        p in order -> PT_BLUE
                        else -> PT_RING
                    }
                    p == state.pattern && blinkOn -> PT_GOLD
                    else -> PT_RING
                }
                if (layer == 1) {
                    drawCircle(col, r, c)
                    drawCircle(PT_FACE, r * 0.6f, c)
                }
                if (layer == 2) drawLabelBox("${p + 1}", c.x, c.y + r * .26f, r * .52f, null, INK, PaintAlign.CENTER, squeeze = .76f)
            }
            // Follow the occurrence, not the number: 1 → 7 → 1 has two distinct stops on 1.
            if (layer == 1 && linked) {
                val x = size.width * .08f
                val h = size.height
                val lastStart = (order.size - LINK_ROWS).coerceAtLeast(0)
                val start = if (state.playing) (active - LINK_ROWS / 2).coerceIn(0, lastStart) else lastStart
                if (start > 0) drawLabel("+", x, h * .348f, h * .045f, PT_BLUE, PaintAlign.CENTER)
                for (i in start until minOf(start + LINK_ROWS, order.size)) {
                    val y = h * (.405f + (i - start) / 12f)
                    drawLabel("${order[i] + 1}", x, y, h * .045f, PT_BLUE, PaintAlign.CENTER)
                    if (state.playing && i == active) drawCircle(PT_BLUE, h * .012f, Offset(x + h * .061f, y - h * .016f))
                }
            }
            fun disc(label: String, row: Int, on: Boolean, hatched: Boolean) {
                val r = size.width / 16
                val c = Offset(size.width * .875f, size.height * PT_TOP + (row + 0.5f) * cellH)
                val tw = r * 1.5f
                val th = r * .74f
                if (layer == 1) {
                    if (hatched) hatchCircle(c, r, if (on) PT_RED else PT_RING)
                    else drawCircle(if (on) PT_BLUE else PT_RING, r, c)
                    // Cut through the ink before CardCanvas multiplies it onto the sheet.
                    drawRoundRect(Color.Transparent, Offset(c.x - tw / 2, c.y - th / 2), Size(tw, th),
                        CornerRadius(th * .2f), blendMode = BlendMode.Clear)
                }
                if (layer == 2) drawLabelBox(label, c.x, c.y + th * .29f, th * .58f, tw * .88f, INK, PaintAlign.CENTER)
            }
            disc("COPY", 1, state.copyMode, hatched = true)
            disc("LINK", 2, linked, hatched = false)
        }
        for (p in 0 until 16) {
            Box(
                Modifier
                    .offset(w * PT_LEFT + cw * (p % 4), h * PT_TOP + ch * (p / 4))
                    .size(cw, ch)
                    .semantics {
                        contentDescription = "Pattern ${p + 1}"
                        onClick { state.patternDown(p); state.patternUp(p, cancelled = false); true }
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            // Taken, so a swipe that starts on a pattern pad does not turn the page.
                            awaitFirstDown(requireUnconsumed = false).consume()
                            state.patternDown(p)
                            val up = waitForUpOrCancellation()
                            state.patternUp(p, cancelled = up == null)
                        }
                    }
            )
        }
        Box(Modifier.offset(w * PT_RIGHT, h * PT_TOP + ch).size(w * (1f - PT_RIGHT), ch).semantics { contentDescription = "COPY" }.clickable(interaction(), null) { state.toggleCopy() })
        Box(Modifier.offset(w * PT_RIGHT, h * PT_TOP + ch * 2).size(w * (1f - PT_RIGHT), ch).semantics { contentDescription = "LINK" }.clickable(interaction(), null) { state.toggleLink() })
    }
}

private val PT_GOLD = Color(0xFFBB8B00)
private val PT_RED = Color(0xFF95161A)
private val PT_BLUE = Color(0xFF2A556E)

@Composable
private fun interaction() = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

/** The step lanes: a line per step, a dot in the track's colour where it plays, track numbers at the left. */
private fun DrawScope.stepPreview(state: AppState, at: Offset, sz: Size, layer: Int) {
    val steps = state.song.steps[state.pattern]
    val dx = sz.width / 16
    val dy = sz.height / 4
    // the playhead is shown by the dots of its step: faint ones where nothing plays
    val head = if (state.playing) state.step.coerceAtLeast(0) else 0
    if (layer == 0) for (st in 0..16) {
        val x = at.x + st * dx
        drawLine(INK.copy(alpha = if (st % 4 == 0) 0.55f else 0.3f), Offset(x, at.y), Offset(x, at.y + sz.height), 1.2f)
    }
    if (layer == 1) for (t in 0 until 4) {
        val cy = at.y + (t + 0.5f) * dy
        drawLabel("${t + 1}", at.x - size.width * 0.07f, cy + dy * 0.2f, dy * 0.5f, MUTED, PaintAlign.CENTER)
        for (st in 0 until 16) {
            if (steps[t][st] != 0) drawCircle(Color(Pal.TRACK[t]), minOf(dx, dy) * 0.3f, Offset(at.x + (st + 0.5f) * dx, cy))
            else if (st == head) drawCircle(Color(Pal.TRACK[t]).copy(alpha = 0.25f), minOf(dx, dy) * 0.3f, Offset(at.x + (st + 0.5f) * dx, cy))
        }
    }
}

private fun DrawScope.crayon(x: Float, w: Float, top: Float, bottom: Float, color: Color) {
    val tip = w * 1.195f
    val cap = w * 0.093f
    val path = Path().apply {
        moveTo(x, bottom)
        lineTo(x, top + tip)
        lineTo(x + w * 0.5f - cap * 1.12f, top + cap * 0.55f)
        quadraticTo(x + w * 0.5f - cap * 0.9f, top, x + w * 0.5f, top)
        quadraticTo(x + w * 0.5f + cap * 0.9f, top, x + w * 0.5f + cap * 1.12f, top + cap * 0.55f)
        lineTo(x + w, top + tip)
        lineTo(x + w, bottom)
        close()
    }
    drawPath(path, color)
}

private val CRAYONS = intArrayOf(0xFF821C3E.toInt(), 0xFFAD4218.toInt(), 0xFF26536E.toInt(), 0xFFAC8900.toInt())

private const val MX_TOP = 0.0724f     // the first scale tick
private const val MX_MUTE = 990f / 1200
private const val MX_TRAVEL = 890f / 1200
private const val MX_BASE = 0.90f     // the bottom of the crayons
private val MX_LEFT = floatArrayOf(198.7f, 403.6f, 607.8f, 811.8f).map { it / 1200 }
private const val MX_WIDTH = 190f / 1200
private const val MX_UNITY = 0.628f   // fader position of the unity line

@Composable
fun MixerPage(state: AppState, swiped: Boolean = false) {
    CardCanvas(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val col = MX_LEFT.indexOfFirst { down.position.x / size.width in it..(it + MX_WIDTH) }
                    val y = down.position.y / size.height
                    if (col < 0 || y < MX_MUTE - MX_TRAVEL || y > MX_BASE) return@awaitEachGesture
                    val mute = y >= MX_MUTE
                    val before = state.song.tracks[col].volume
                    // the tip follows the finger: the fader takes the position of the touch
                    fun set(y: Float) = state.setVolume(col, (size.height * MX_MUTE - y) / (size.height * MX_TRAVEL))
                    fun place(y: Float) = if (mute) state.toggleMute(col) else set(y)
                    // Where a swipe may start on a fader ([swiped]), the touch waits to be a tap or a move up or down.
                    var placed = !swiped
                    if (placed) place(down.position.y)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (ch.isConsumed) {
                            // The touch became a page swipe: it leaves the track as it found it.
                            if (placed) { if (mute) state.toggleMute(col) else state.setVolume(col, before) }
                            break
                        }
                        if (!ch.pressed) {
                            if (!placed) place(ch.position.y)
                            break
                        }
                        if (!placed && kotlin.math.abs(ch.position.y - down.position.y) > viewConfiguration.touchSlop / 2) {
                            place(ch.position.y)
                            placed = true
                        }
                        if (!mute && placed) set(ch.position.y)
                        ch.consume()
                    }
                }
            },
        background = Color(0xFFCED5C9),
    ) { layer ->
        state.version
        val h = size.height
        val w = size.width
        val line = Color(0xFF000005)
        // scale ticks on both sides, from the top down to just above the unity line
        val zero = h * (MX_MUTE - (MX_MUTE - MX_TOP) * MX_UNITY)
        if (layer == 0) for (i in 0 until 11) {
            val y = h * MX_TOP + i * (h * 0.326f - h * MX_TOP) / 10f
            drawLine(line.copy(alpha = 0.55f), Offset(0f, y), Offset(w * 0.048f, y), 1.5f)
            drawLine(line.copy(alpha = 0.55f), Offset(w * 0.952f, y), Offset(w, y), 1.5f)
        }
        if (layer == 0) drawLine(line.copy(alpha = 0.8f), Offset(0f, zero), Offset(w, zero), 1.5f)
        val cw = w * MX_WIDTH
        val label = size.height * 0.027f
        for (t in 0 until 4) {
            val tr = state.song.tracks[t]
            val x = w * MX_LEFT[t]
            val tip = h * (MX_MUTE - MX_TRAVEL * tr.volume)
            val base = Color(CRAYONS[t])
            // muted: the same colour at 20 % over the panel
            if (layer == 1 + t % 2) {
                val color = if (tr.mute) base.copy(alpha = 0.2f) else base
                clipRect(bottom = h * MX_MUTE) { crayon(x, cw, tip, h * MX_BASE, color) }
                drawRect(color, Offset(x, h * MX_MUTE), Size(cw, h * (MX_BASE - MX_MUTE)))
            }
            if (layer == 0) drawLine(line.copy(alpha = 0.85f), Offset(x - 1f, h * MX_MUTE), Offset(x + cw + 1f, h * MX_MUTE), 1.5f)
            if (layer == 0) drawLabelBox("${t + 1}", x + cw / 2, h * 0.88f, label, null, line)
        }
        if (layer == 0) drawLabelBox("MUTE", w * 0.032f, h * 0.88f, label, w * 0.107f, line, PaintAlign.LEFT)
    }
}

@Composable
fun TempoPage(state: AppState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        CardCanvas(Modifier.fillMaxSize(), Color(0xFFDBCDC6), overlay = { if (it == 2) tempoHands(state) }) { layer ->
            state.version
            state.frame

            val W = size.width
            val H = size.height
            val black = Color(0xFF000005)
            if (layer == 0) gridLines(4, 4, black, 2f)
            // metronome: from the second row line down to the first column of the bottom row
            val baseY = H * 0.75f
            val cx = W * 0.375f
            val body = Path().apply {
                moveTo(cx - W * 0.0255f, H * 0.25f)
                lineTo(cx + W * 0.0255f, H * 0.25f)
                lineTo(W * 0.5f, baseY)
                lineTo(W * 0.25f, baseY)
                close()
            }
            if (layer == 1) drawPath(body, black)
            // BPM box
            val small = CornerRadius(W * 0.014f)
            if (layer == 1) drawRoundRect(Color(0xFFC7B7AC), Offset(W * 0.2757f, H * 0.777f), Size(W * 0.1995f, H * 0.2f), small)
            if (layer == 0) drawLabelBox("BPM", W * 0.3755f, H * 0.8137f + W * 0.014f, W * 0.028f, null, black, squeeze = 0.68f)
            if (layer == 2) drawLabelBox("${state.song.bpm.toInt()}", W * 0.448f, H * 0.8957f + W * 0.035f, W * 0.07f, null, black, PaintAlign.RIGHT, squeeze = 0.62f)
            // the swing gauge: a tan panel with a scale, the needle tilting with the swing
            val gx = W * 0.776f
            val gw = W * 0.1985f
            fun cornerBox(color: Color, y0: Float, y1: Float, big: String?) {
                val p = Path().apply {
                    val rr = W * 0.047f
                    val sm = W * 0.013f
                    val tl = sm; val tr = if (big == "tr") rr else sm; val br = if (big == "br") rr else sm; val bl = sm
                    moveTo(gx + tl, y0); lineTo(gx + gw - tr, y0); quadraticBezierTo(gx + gw, y0, gx + gw, y0 + tr)
                    lineTo(gx + gw, y1 - br); quadraticBezierTo(gx + gw, y1, gx + gw - br, y1)
                    lineTo(gx + bl, y1); quadraticBezierTo(gx, y1, gx, y1 - bl)
                    lineTo(gx, y0 + tl); quadraticBezierTo(gx, y0, gx + tl, y0)
                    close()
                }
                if (layer == 1) drawPath(p, color)
            }
            cornerBox(Color(0xFFBCA377), H * 0.0255f, H * 0.512f, "tr")
            if (layer == 0) for (fy in floatArrayOf(0.1005f, 0.1515f, 0.2011f, 0.3016f, 0.3512f, 0.4008f)) {
                drawLine(black, Offset(W * 0.924f, H * fy), Offset(W * 0.963f, H * fy), 1.8f)
            }
            if (layer == 0) drawLine(black, Offset(W * 0.789f, H * 0.1005f), Offset(W * 0.805f, H * 0.1005f), 2.2f)
            if (layer == 0) drawLine(black, Offset(W * 0.797f, H * 0.1005f - W * 0.008f), Offset(W * 0.797f, H * 0.1005f + W * 0.008f), 2.2f)
            if (layer == 0) drawLine(black, Offset(W * 0.789f, H * 0.4008f), Offset(W * 0.805f, H * 0.4008f), 2.2f)
            if (layer == 0) drawCircle(black, W * 0.0105f, Offset(W * 0.797f, H * 0.25f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.2f))
            // swing and key boxes
            cornerBox(Color(0xFF90A2A9), H * 0.527f, H * 0.7265f, null)
            if (layer == 0) drawLabelBox("SWING", W * 0.878f, H * 0.564f + W * 0.014f, W * 0.028f, null, black, squeeze = 0.68f)
            val sw = state.swingValue()
            if (layer == 2) drawLabelBox((if (sw > 0) "+" else if (sw < 0) "-" else "") + (kotlin.math.abs(sw)).toString().padStart(2, '0'), W * 0.944f, H * 0.643f + W * 0.027f, W * 0.054f, null, black, PaintAlign.RIGHT, squeeze = 0.62f)
            cornerBox(Color(0xFFB63C13), H * 0.777f, H * 0.977f, "br")
            if (layer == 0) drawLabelBox("KEY", W * 0.878f, H * 0.8137f + W * 0.014f, W * 0.028f, null, black, squeeze = 0.68f)
            if (layer == 2) drawLabelBox(state.keyLabel(), W * 0.832f, H * 0.894f + W * 0.027f, W * 0.054f, null, black, PaintAlign.LEFT, squeeze = 0.62f)
        }
        // touch zones: metronome + bpm box drag tempo, the dial and swing box drag swing, key drags key
        // The portrait layout normalizes pointer deltas by its 301-unit touch rect.
        Box(Modifier.offset(0.dp, 0.dp).size(w * 0.75f, h).verticalDrag { state.nudgeBpm(-it / 301f * 40f) })
        Box(Modifier.offset(w * 0.75f, 0.dp).size(w * 0.25f, h * 0.75f).verticalDrag { state.nudgeSwing(-it / 301f * .5f) })
        Box(Modifier.offset(w * 0.75f, h * 0.75f).size(w * 0.25f, h * 0.25f)
            .verticalDrag(onStart = { state.beginKeyDrag() }) { state.nudgeKey(-it / 301f) })
    }
}

private fun DrawScope.tempoHands(state: AppState) {
    val W = size.width
    val H = size.height
    val baseY = H * .75f
    val cx = W * .375f
    val gx = W * .776f
    val black = Color(0xFF000005)
    val wine = Color(0xFF7A1422)
    rotate(-state.metronomeAngle, Offset(cx, baseY)) {
        drawLine(wine, Offset(cx, baseY), Offset(cx, H * 0.347f), W * 0.008f)
    }
    clipRect(0f, 0f, W, baseY) { drawCircle(wine, W * 0.0415f, Offset(cx, baseY), style = Fill) }
    val needleAng = -state.song.swing * 50f
    rotate(needleAng, Offset(gx, H * 0.25f)) {
        drawLine(black, Offset(gx, H * 0.25f), Offset(W * 0.949f, H * 0.25f), W * 0.008f)
    }
}

@Composable
fun SlicePage(state: AppState) {
    state.version
    val clip = if (state.fxPanel) null else state.selTrack.clip
    val pad = state.editPad
    CardCanvas(Modifier.fillMaxSize().pointerInput(clip, pad, state.track, state.fxPanel) {
        if (state.fxPanel) return@pointerInput
        val frames = (clip?.pcm?.size ?: 0).coerceAtLeast(1)
        fun xOf(sample: Int) = ((sample.toFloat() / frames - state.sliceCenter) * state.sliceZoom + .5f) * size.width
        fun sampleAt(x: Float) = ((state.sliceCenter + (x / size.width - .5f) / state.sliceZoom) * frames).toInt()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val handles = mutableMapOf<androidx.compose.ui.input.pointer.PointerId, Int>()
            var edited = false
            fun move(edge: Int, x: Float) {
                val sl = state.editSlice() ?: return
                val other = if (edge == 1) sl.start else sl.end
                // Avoid a one-sample sliver when the handles land on the same display pixel.
                state.moveSliceEdge(edge, if (abs(x - xOf(other)) <= .5f) other else sampleAt(x))
                edited = true
            }
            fun grab(c: androidx.compose.ui.input.pointer.PointerInputChange) {
                val sl = state.editSlice() ?: return
                if (c.position.y < size.height * (5f / 6)) return
                val edge = if (abs(c.position.x - xOf(sl.end)) < abs(c.position.x - xOf(sl.start))) 1 else 0
                val x = xOf(if (edge == 0) sl.start else sl.end)
                if (abs(c.position.x - x) < size.width / 24f) {
                    if (sl.length == 0 && handles.isEmpty()) {
                        // A tap keeps the slot empty. Drag direction chooses the edge to restore.
                        handles[c.id] = -1
                    } else {
                        handles.entries.removeAll { it.value == edge }
                        handles[c.id] = edge
                        move(edge, c.position.x)
                    }
                }
            }
            grab(down)
            down.consume()
            try {
                do {
                    val event = awaitPointerEvent()
                    event.changes.filter { it.pressed && !it.previousPressed }.forEach { grab(it) }
                    val navigation = event.changes.filter { it.pressed && it.previousPressed && it.id !in handles }
                    if (navigation.isNotEmpty()) {
                        val dx = navigation.map { it.position.x - it.previousPosition.x }.average().toFloat()
                        state.sliceCenter -= dx / (size.width * state.sliceZoom)
                        if (navigation.size >= 2) {
                            val a = navigation[0]; val b = navigation[1]
                            val before = (a.previousPosition - b.previousPosition).getDistance()
                            val after = (a.position - b.position).getDistance()
                            if (before > 0f) state.sliceZoom = (state.sliceZoom * after / before).coerceAtLeast(1f)
                        }
                    }
                    event.changes.forEach { c ->
                        handles[c.id]?.let { edge ->
                            if (c.position.x != c.previousPosition.x) {
                                if (edge >= 0) move(edge, c.position.x)
                                else {
                                    val dx = c.position.x - down.position.x
                                    if (abs(dx) > viewConfiguration.touchSlop) {
                                        val side = if (dx > 0) 1 else 0
                                        handles[c.id] = side
                                        move(side, c.position.x)
                                    }
                                }
                            }
                        }
                        if (!c.pressed) handles.remove(c.id)
                        c.consume()
                    }
                } while (event.changes.any { it.pressed })
            } finally {
                if (edited) state.commitSlice(clip, pad)
            }
        }
    }, Color(0xFFD0CDC9)) { layer ->
        state.version
        if (clip == null || clip.pcm.isEmpty()) {
            if (layer == 0) drawLine(Color(0xFF000005), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.width * .004f)
            return@CardCanvas
        }
        val sl = clip.slices.getOrNull(pad)
        val low = state.sliceCenter - .5f / state.sliceZoom
        val span = 1f / state.sliceZoom
        val bars = clip.waveform.bars(low, low + span)
        val width = size.width / bars.size
        if (layer == 1) for (i in bars.indices) {
            val sample = (low + i * span / bars.size) * clip.pcm.size
            val selected = sl != null && sample > sl.start && sample < sl.end
            val height = (size.height * bars[i] * .5f).roundToInt() * 2f
            drawRect(if (selected) Color(0xFF957928) else Color(0xFF6E7072),
                Offset(i * width, (size.height - height) / 2), Size(width + .5f, height))
        }
        val ink = Color(0xFF000005)
        if (layer == 0) drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.width * .004f)
        if (layer == 2 && sl != null) for (edge in listOf(sl.start, sl.end)) {
            val x = (edge.toFloat() / clip.pcm.size - low) / span * size.width
            if (x < -2f || x > size.width + 2f) continue
            drawLine(ink, Offset(x, 0f), Offset(x, size.height * .955f), size.width * .004f)
            drawPath(Path().apply {
                moveTo(x, size.height * .955f)
                lineTo(x - size.height * .027f, size.height)
                lineTo(x + size.height * .027f, size.height)
                close()
            }, ink)
        }
    }
}

/**
 * Vertical drag that leaves horizontal swipes to the pager: nothing is consumed until the finger has
 * clearly moved up or down.
 */
fun Modifier.verticalDrag(onStart: (Offset) -> Unit = {}, onDy: (Float) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var total = Offset.Zero
        var locked = false
        while (true) {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            if (!ch.pressed || ch.isConsumed) break
            val d = ch.positionChange()
            if (!locked) {
                total += d
                if (abs(total.x) > viewConfiguration.touchSlop && abs(total.x) > abs(total.y)) break
                if (abs(total.y) > viewConfiguration.touchSlop / 2) {
                    locked = true
                    onStart(down.position)
                    onDy(total.y)
                }
            } else if (d.y != 0f) {
                onDy(d.y)
            }
            if (locked) ch.consume()
        }
    }
}

// ------------------------------------------------------------------ lower pages

@Composable
fun KeypadPage(
    state: AppState, track: Int, interactive: Boolean, melodic: Boolean,
    editingSteps: Boolean, sliceEdit: Boolean,
) {
    state.version
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = maxWidth / 4
        val ch = maxHeight / 4
        CardCanvas(Modifier.fillMaxSize(), if (editingSteps) Color(0xFFD3D7D2) else if (melodic) Color(0xFFD0CDCE) else Color(0xFFD3D5D1)) { layer ->
            if (layer == 0) { gridLines(4, 4); return@CardCanvas }
            state.frame
            state.version
            val t = track
            val tr = state.song.tracks[track]
            val clip = tr.clip
            val cell = Size(size.width / 4, size.height / 4)
            for (k in 0 until 16) {
                val x = (k % 4) * cell.width
                val y = (k / 4) * cell.height
                val age = (state.engine.framesRendered - state.engine.padHitFrame[t][k]).toFloat() / SR
                val pulse = if (editingSteps) {
                    if (k == state.editorStep) 1f else 0f
                } else if (k in state.heldPads || age in 0f..0.1f) 1f else 0f
                if (editingSteps || clip != null) {
                    if (pulse > 0.01f) {
                        scale(1f + (if (editingSteps) .1f else .107f) * pulse, Offset(x + cell.width / 2, y + cell.height / 2)) {
                            keypadCell(state, track, k, x, y, cell, layer, melodic, editingSteps)
                        }
                    } else keypadCell(state, track, k, x, y, cell, layer, melodic, editingSteps)
                }
                // numbers only on drum pads: melodic pads show their note, EDIT shows the steps
                if (layer == 2 && !editingSteps && !(melodic && clip != null)) {
                    drawLabel("${k + 1}", x + cell.width * 0.92f, y + cell.height * 0.9f, cell.height * 0.17f, INK, PaintAlign.RIGHT)
                }
            }
        }
        if (interactive) for (k in 0 until 16) {
            Box(
                Modifier
                    .offset(cw * (k % 4), ch * (k / 4))
                    .size(cw, ch)
                    .then(if (sliceEdit) Modifier.semantics {
                        contentDescription = "Audition pad ${k + 1}"
                        onClick {
                            if (state.selTrack.clip == null) state.openSample()
                            else {
                                state.padDown(k, audition = true)
                                state.padUp(k)
                            }
                            true
                        }
                    } else Modifier)
                    .then(
                        if (editingSteps && state.selTrack.clip != null) Modifier.stepGesture(state, k)
                        else Modifier.pressable({
                            if (state.selTrack.clip == null) state.openSample()
                            else state.padDown(k, audition = sliceEdit)
                        }, { state.padUp(k) })
                    )
            )
        }
    }
}

/** The vertical displacement is relative to the pressed cell, including motion outside it. */
private fun Modifier.stepGesture(state: AppState, k: Int): Modifier = pointerInput(k, state.track, state.pattern, state.edit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        state.holdPattern(true)
        val lane = state.song.steps[state.pattern][state.track]
        val before = state.stepDown(k)
        val initialMask = lane[k]
        var cellsUp = 0f
        var completed = false
        var dragging = false
        var dragOrigin = down.position
        try {
            while (true) {
                val ev = awaitPointerEvent()
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (c.isConsumed) break
                if (!c.pressed) {
                    state.stepUp(k, before, cellsUp)
                    completed = true
                    c.consume()
                    break
                }
                if (!dragging && (c.position - down.position).getDistance() >= 10f) {
                    dragging = true
                    dragOrigin = c.previousPosition
                }
                if (dragging) {
                    cellsUp = (dragOrigin.y - c.position.y) / size.height
                    state.stepDrag(k, initialMask, cellsUp)
                }
                c.consume()
            }
        } finally {
            if (!completed) { lane[k] = before; state.bump() }
            state.holdPattern(false)
        }
    }
}

private fun DrawScope.keypadCell(state: AppState, t: Int, k: Int, x: Float, y: Float, cell: Size, layer: Int, keys: Boolean, editingSteps: Boolean) {
    val tr = state.song.tracks[t]
    val clip = tr.clip
    val song = state.song

    val icon = cell.minDimension
    fun picto(pad: Int, alpha: Int = 255) {
        val s = clip?.playableSlice(pad) ?: return
        drawIntoCanvas { Picto.draw(it.gfx(), Picto.iconFor(s, pad, t), x + (cell.width - icon) / 2, y + (cell.height - icon) / 2, icon, alpha, layer) }
    }
    fun keyColor(pad: Int): Color {

        return Color(Picto.KEY_RINGS[t][if (song.isUpper(pad)) 0 else 1])
    }
    fun note(pad: Int, alpha: Float = 1f) {
        // a thick ring with the note's name, the upper and lower octave in the clip's colour pair
        val col = keyColor(pad)
        val m = Offset(x + cell.width / 2, y + cell.height / 2)
        val rr = cell.minDimension * 0.4f
        if (layer == 1) drawCircle(col.copy(alpha = alpha), rr * 0.86f, m, style = androidx.compose.ui.graphics.drawscope.Stroke(rr * 0.24f))
        if (layer == 2) drawLabel(song.solfege(pad), m.x, m.y + rr * 0.27f, rr * 0.72f, INK.copy(alpha = alpha), PaintAlign.CENTER, bold = true)
    }
    if (!editingSteps) {
        // A pad without a slice stays blank even when selected.
        if (keys) note(k) else picto(k)
        return
    }

    val mask = if (clip == null) 0 else song.steps[state.pattern][t][k]
    val m = Offset(x + cell.width / 2, y + cell.height / 2)
    val rr = cell.minDimension * 0.4f
    if (mask != 0) {
        val pad = mask.countTrailingZeroBits()
        val ordinal = if (keys) pad xor 12 else pad
        val col = Color(Picto.padColor(t, ordinal))
        if (layer == 1 && (keys || clip?.playableSlice(pad) != null)) drawCircle(col, rr * .78f, m, style = androidx.compose.ui.graphics.drawscope.Stroke(rr * .44f))
        if (layer == 2) drawLabel("${ordinal + 1}", m.x, m.y + rr * .27f, rr * .78f, INK, PaintAlign.CENTER)
    } else if (layer == 2) hatchCircle(m, rr, Color(0xFF97979C))

}

/** The XY range ends 1/16 of the card inside each edge, so its extremes can be reached without the border. */
private const val XY_INSET = .0625f

/** Track XY controls pitch/filter; FX XY selects the video. EDIT exposes both axes per step. */
@Composable
fun XyPage(state: AppState, track: Int = state.xyTrack, interactive: Boolean = true, editing: Boolean = state.edit) {
    var touch by remember { mutableStateOf<Offset?>(null) }
    CardCanvas(
        Modifier
            .fillMaxSize()
            // Live touches ignore the pattern, so a chain moving on must not cancel a held finger.
            .pointerInput(editing, track, if (editing) state.pattern else -1, interactive) {
                if (!interactive) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val axis = if (down.position.y < size.height / 2f) 0 else 1
                    if (editing && (down.position.x / size.width !in .1f.. .9f ||
                            down.position.y / size.height - axis * .5f !in .05f.. .45f)) return@awaitEachGesture
                    down.consume()
                    if (editing) state.holdPattern(true)
                    val lane = state.song.xySteps[state.pattern][track]
                    val before = if (editing) lane.copyOf() else null
                    var completed = false
                    fun at(p: Offset) {
                        if (editing) {
                            val st = ((p.x / size.width - .1f) / .8f * 16).toInt().coerceIn(0, 15)
                            val distance = size.height * (.25f + axis * .5f) - p.y
                            // Snap within 2 dp, then smoothly recover the original mapping by 8 dp.
                            val band = minOf(2.dp.toPx(), size.height * .01f)
                            val magnitude = abs(distance)
                            val adjusted = when {
                                magnitude <= band -> 0f
                                magnitude >= 4f * band -> distance
                                else -> {
                                    val t = (magnitude - band) / (3f * band)
                                    distance * (1f - (1f - t) * (1f - t))
                                }
                            }
                            val value = .5f + adjusted / (size.height * .4f)
                            state.xyEdit(st, axis, value.coerceIn(0f, 1f))
                            return
                        }
                        val x = ((p.x / size.width - XY_INSET) / (1f - 2f * XY_INSET)).coerceIn(0f, 1f)
                        val y = 1f - ((p.y / size.height - XY_INSET) / (1f - 2f * XY_INSET)).coerceIn(0f, 1f)
                        touch = Offset(x, y)
                        state.xyTouch(x, y)
                    }
                    try {
                        at(down.position)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (ch.isConsumed) break
                            if (!ch.pressed) { completed = true; ch.consume(); break }
                            at(ch.position)
                            ch.consume()
                        }
                    } finally {
                        if (!completed && before != null) { before.copyInto(lane); state.bump() }
                        if (editing) state.holdPattern(false)
                        touch = null
                        state.xyRelease()
                    }
                }
            },
        background = if (editing) Color(0xFFDFCDC6) else Color(0xFFDED4CD),
    ) { layer ->
        if (editing || layer == 2) state.frame
        val w = size.width
        val h = size.height
        if (!editing || layer == 0) xyBackground(w, h, layer)
        if (editing) {
            state.version
            val lane = state.song.xySteps[state.pattern][track]
            for (axis in 0..1) {
                val baseline = h * (.25f + axis * .5f)
                if (layer == 1) for (st in 0 until 16) {
                    val value = lane[st]
                    val v = if (value < 0) .5f else if (axis == 0) xyX(value) else xyY(value)
                    val delta = h * .4f * (v - .5f)
                    if (delta == 0f) continue
                    val width = w * .0375f
                    val x = w * (.1f + .8f * (st + .5f) / 16f) - width / 2
                    val col = if (axis == 0) Color(0xFFB08900) else Color(0xFF8F1C3E)
                    clipRect(0f, if (delta > 0f) 0f else baseline, w, if (delta > 0f) baseline else h) {
                        drawRoundRect(col.copy(alpha = if (st == state.editorStep) 1f else .6f),
                            Offset(x, minOf(baseline, baseline - delta) - if (delta < 0f) width / 2 else 0f), Size(width, abs(delta) + width / 2), CornerRadius(width / 2))
                    }
                }
                if (layer == 2) drawLine(INK, Offset(0f, baseline), Offset(w, baseline), h * .006f)
            }
            return@CardCanvas
        }
        if (layer != 2) return@CardCanvas
        fun posOf(x: Float, y: Float) = Offset(w * (XY_INSET + (1f - 2f * XY_INSET) * x), h * (XY_INSET + (1f - 2f * XY_INSET) * (1f - y)))
        fun posOf(v: Int) = posOf(xyX(v), xyY(v))
        touch?.let { drawCircle(Color(0xFF000005).copy(alpha = 0.55f), w * 0.056f, posOf(it.x, it.y)) }
        val now = state.engine.xyNow[track]
        if (touch == null && now >= 0) {
            // automation playing back: a ghost finger
            val p = posOf(now)
            drawCircle(INK.copy(alpha = 0.25f), w * 0.06f, p)
            drawCircle(CREAM, w * 0.06f, p, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
        }
    }
}

private fun DrawScope.xyBackground(w: Float, h: Float, layer: Int) {

    val xo = w * (465f / 1200)      // orange | blue
    val xm = w * (975f / 1200)      // brick | magenta
    val yb = h * (580f / 1200)      // blue / brick | magenta
    val yg = h * (745f / 1200)      // orange, brick / green
    val dark = Color(0xFF000005)
    if (layer == 0) {
        drawLine(dark, Offset(0f, yg), Offset(xm, yg), w / 1200)
        drawLine(dark, Offset(xo, yb), Offset(xo, yg), w / 1200)
        drawLine(dark, Offset(xm, yb), Offset(xm, h), w / 1200)
    }
    // orange, diagonal hatching
    if (layer == 1) drawRect(Color(0xFFBE4118), Offset(0f, 0f), Size(xo, yg))
    if (layer == 0) clipRect(0f, 0f, xo, yg) {
        var x = w * (25.5f / 1200) - yg
        while (x < xo) {
            drawLine(dark, Offset(x, yg), Offset(x + yg, 0f), w / 1200)
            x += w * .05f
        }
    }
    // blue pinstripes
    if (layer == 2) drawRect(Color(0xFF477A8D), Offset(xo, 0f), Size(w - xo, yb))
    var x = xo + w / 2400
    while (layer == 0 && x < w) {
        drawLine(dark, Offset(x, 0f), Offset(x, yb), w / 1200)
        x += w * .0125f
    }
    // bricks
    if (layer == 1) drawRect(Color(0xFFA27C28), Offset(xo, yb), Size(xm - xo, yg - yb))
    if (layer == 0) clipRect(xo, yb, xm, yg) {
        val rows = 4
        val rh = h * (45f / 1200)
        val jc = dark
        for (row in 0 until rows) {
            val yy = yb + h / 2400 + row * rh
            drawLine(jc, Offset(xo, yy), Offset(xm, yy), w / 1200)
            var bx = xo + w * (if (row % 2 == 0) 30f else 75f) / 1200
            while (bx < xm) {
                drawLine(jc, Offset(bx, yy), Offset(bx, yy + rh), w / 1200)
                bx += w * .075f
            }
        }
    }
    // magenta, horizontal lines
    if (layer == 1) drawRect(Color(0xFF8F1C3E), Offset(xm, yb), Size(w - xm, h - yb))
    var sy = yb + h / 2400
    while (layer == 0 && sy < h) {
        drawLine(dark, Offset(xm, sy), Offset(w, sy), w / 1200)
        sy += h * .0375f
    }
    // green, dots
    if (layer == 2) drawRect(Color(0xFF0F4D32), Offset(0f, yg), Size(xm, h - yg))
    val step = w / 32
    var dy = h * (792.5f / 1200)
    while (layer == 0 && dy < h) {
        var dx = w * (36.5f / 1200)
        while (dx < xm) {
            drawCircle(dark, w * (5f / 1200), Offset(dx, dy))
            dx += step
        }
        dy += step
    }
}

// An FX pad is a single switch. The first lift opens it even if another
// finger is still on the same pad. A fresh down can close it again.
private fun Modifier.liveFxPad(state: AppState, k: Int) = pointerInput(state, k) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false).consume()
        var active = true
        try {
            state.padDown(k)
            while (true) {
                val changes = awaitPointerEvent().changes
                for (change in changes) {
                    change.consume()
                    if (change.pressed == change.previousPressed || change.pressed == active) continue
                    active = change.pressed
                    if (active) state.padDown(k) else state.padUp(k)
                }
                if (changes.none { it.pressed }) break
            }
        } finally {
            if (active) state.padUp(k)
        }
    }
}

private fun Modifier.fxStepGesture(state: AppState, k: Int): Modifier =
    pointerInput(state, state.pattern, k) {
        val increment = 12.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            state.holdPattern(true)
            val lane = state.song.fxSteps[state.pattern]
            val before = lane[k]
            val initial = if (before == 0) state.fxSelected else before.countTrailingZeroBits()
            fun set(mask: Int) {
                if (lane[k] != mask) {
                    lane[k] = mask
                    state.bump()
                }
            }
            if (before == 0) set(1 shl initial)
            var completed = false
            var dragged = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val dy = down.position.y - change.position.y
                    if (abs(dy) > viewConfiguration.touchSlop) dragged = true
                    if (dragged) {
                        val fx = (initial + (dy / increment).roundToInt()).coerceIn(0, 15)
                        set(if (fx == initial && before != 0) before else 1 shl fx)
                    }
                    change.consume()
                    if (!change.pressed) {
                        if (!dragged && before != 0) set(0)
                        completed = true
                        break
                    }
                }
            } finally {
                if (!completed) set(before)
                state.holdPattern(false)
            }
        }
    }

@Composable
fun FxPage(state: AppState, interactive: Boolean = true, editing: Boolean = state.edit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cw = maxWidth / 4
        val ch = maxHeight / 4
        CardCanvas(Modifier.fillMaxSize(), if (editing) Color(0xFFD3D7D2) else Color(0xFFD9D2CB)) { layer ->
            state.version
            state.frame
            if (layer == 0) { gridLines(4, 4); return@CardCanvas }
            val cell = Size(size.width / 4, size.height / 4)
            for (k in 0 until 16) {
                val x = (k % 4) * cell.width
                val y = (k / 4) * cell.height
                val center = Offset(x + cell.width / 2, y + cell.height / 2)
                if (editing) {
                    val mask = state.song.fxSteps[state.pattern][k]
                    if (mask == 0) {
                        if (layer == 2) hatchCircle(center, cell.minDimension * .4f, Color(0xFF97979C))
                        continue
                    }
                    val multiple = mask.countOneBits() > 1
                    val fx = mask.countTrailingZeroBits()
                    val radius = cell.minDimension * (if (k == state.editorStep) .44f else .4f)
                    if (layer == 1) drawCircle(Color(if (multiple) Pal.HATCH else Picto.fxColor(fx)),
                        radius * .78f, center, style = Stroke(radius * .44f))
                    if (layer == 2) drawLabel(if (multiple) "≡" else (fx + 1).toString(),
                        center.x, center.y + radius * .27f, radius * .78f, INK, PaintAlign.CENTER)
                } else if (layer == 1) {
                    val active = k in state.heldPads || state.engine.effectiveFxMask and (1 shl k) != 0
                    scale(if (active) 1.107f else 1f, center) {
                        drawIntoCanvas { Picto.drawFx(it.gfx(), k, x, y, cell.width) }
                    }
                }
            }
        }
        if (interactive) for (k in 0 until 16) {
            Box(Modifier.offset(cw * (k % 4), ch * (k / 4)).size(cw, ch)
                .then(if (editing) Modifier.fxStepGesture(state, k)
                    else Modifier.liveFxPad(state, k)))
        }
    }
}
