package com.moperator.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import com.moperator.gfx.Paint
import com.moperator.gfx.gfx

internal const val FX_MENU_OUT = -1
internal const val FX_MENU_CLEAR = 16

/** What [at] touches while a step is open over [card]: an effect 0–15, the [clear] label under it, or nothing. */
internal fun fxMenuHit(card: Rect, clear: Rect?, at: Offset): Int = when {
    card.contains(at) -> ((at.y - card.top) * 4 / card.height).toInt().coerceIn(0, 3) * 4 + ((at.x - card.left) * 4 / card.width).toInt().coerceIn(0, 3)
    clear?.contains(at) == true -> FX_MENU_CLEAR
    else -> FX_MENU_OUT
}

private fun AppState.fxMenuAt(at: Offset) = anchors[FX_STEPS]?.let { fxMenuHit(it, anchors["mode"], at) } ?: FX_MENU_OUT

internal const val FX_STEPS = "fxSteps"

/** The pads of the steps, edited like those of a track. Holding one opens its effects, to put several on it. */
@Composable
internal fun FxStepPads(state: AppState) {
    BoxWithConstraints(Modifier.fillMaxSize().wholeAnchor(state, FX_STEPS)) {
        for (k in 0 until 16) Box(Modifier.offset(maxWidth / 4 * (k % 4), maxHeight / 4 * (k / 4)).size(maxWidth / 4, maxHeight / 4)
            .stepGesture(state, k, fx = true))
    }
}

/** Where the exchange of the steps and the effects has got to: the cards change places first, then the zoom reaches the step. */
private class FxMove(open: Int?) {
    /** How far the effects have replaced the steps. */
    val swap = Settle(if (open == null) 0f else 1f)
    val zoom = Settle(if (open == null) 0f else 1f)
    /** The pad in the middle of the zoom. */
    val column = Settle((open ?: 0) % 4f)
    val row = Settle((open ?: 0) / 4 * 1f)

    /** Closing runs the opening backwards. */
    fun advance(open: Int?, dt: Float): Boolean {
        if (open != null && zoom.value < .001f) { column.jump(open % 4f); row.jump(open / 4 * 1f) }
        val turning = open != null && column.advance(open % 4f, dt) or row.advance(open / 4 * 1f, dt)
        val moving = if (open != null) swap.advance(1f, dt) or zoom.advance(swap.value, dt, ZOOM_PACE)
        else zoom.advance(0f, dt, ZOOM_PACE) or swap.advance(zoom.value, dt)
        return turning || moving
    }

    /** Where the zoom puts the 16 pads in a frame of [size]. */
    fun place(size: Size) = Rect(
        Offset(-column.value * size.width * zoom.value, -row.value * size.height * zoom.value), size * (1f + 3f * zoom.value),
    )
}

private const val ZOOM_PACE = 22f

/**
 * The steps of the FX track. Opening one, the card with the effects of every step takes their place while they leave [aside],
 * and the zoom goes on to that step. When not [active] the cards stay as they are, for the panel to leave with them.
 */
@Composable
internal fun FxSteps(state: AppState, active: Boolean, aside: Offset) {
    val open = state.fxMenu
    val move = remember { FxMove(open) }
    var opened by remember { mutableIntStateOf(open ?: 0) }
    if (open != null) opened = open
    LaunchedEffect(open, active) {
        if (!active) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            if (!move.advance(open, dt)) break
        }
    }
    CardCanvas(Modifier.fillMaxSize(), FX_EDIT, drawn = 2, aside = aside, gone = { move.swap.value * move.swap.value }) { layer ->
        state.version
        state.frame
        val place = move.place(size)
        withTransform({
            translate(place.left, place.top)
            scale(place.width / size.width, Offset.Zero)
        }) {
            steps(state, layer) { k ->
                val left = place.left + k % 4 * place.width / 4
                val top = place.top + k / 4 * place.height / 4
                left >= size.width || top >= size.height || left + place.width / 4 <= 0f || top + place.height / 4 <= 0f
            }
        }
    }
    FxCard(state, opened, move)
}

/** The effects of every step, each pad an FX card of its own, with those of the step at full strength. [opened] is the one being edited. */
@Composable
private fun FxCard(state: AppState, opened: Int, move: FxMove) {
    state.version
    val steps = state.song.fxSteps[state.pattern]
    val mask = steps[opened]
    val lit = remember(opened) { List(16) { Settle(if (mask and (1 shl it) != 0) 1f else 0f) } }
    LaunchedEffect(mask, lit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            var moving = false
            for (fx in 0 until 16) if (lit[fx].advance(if (mask and (1 shl fx) != 0) 1f else 0f, dt)) moving = true
            if (!moving) break
        }
    }
    FramedCard(Modifier.fillMaxSize(), FX_FACE, { 1f - move.swap.value }, move::place) { layer, card, seen ->
        state.version
        if (layer == 0) effectLines(card, seen, move.zoom.value.coerceIn(0f, 1f))
        if (layer == 1) effects(card, seen) { k, fx ->
            if (k == opened) lit[fx].value.coerceIn(0f, 1f) else if (steps[k] and (1 shl fx) != 0) 1f else 0f
        }
    }
}

/** While a step is open, takes every touch: an effect, CLEAR under the card, or anywhere else to close it. */
@Composable
internal fun FxMenu(state: AppState) {
    val open = state.fxMenu ?: return
    Box(Modifier.fillMaxSize().pointerInput(state, open) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            // As on the steps of a track: an effect is added on press, and removed only by a tap.
            val touch = state.fxMenuAt(down.position)
            val lane = state.song.fxSteps[state.pattern]
            val before = lane[open]
            val added = touch in 0..15 && before and (1 shl touch) == 0
            if (added) state.pressFxMenu(touch)
            var completed = false
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    change.consume()
                    if (!change.pressed) {
                        completed = true
                        if (!added && state.fxMenuAt(change.position) == touch) state.pressFxMenu(touch)
                        break
                    }
                }
            } finally {
                if (added && !completed) { lane[open] = before; state.bump() }
            }
        }
    })
}

/** Everything drawn on the steps is on one sheet, so it moves as one. Pads that [out] tells have left the card are skipped. */
private fun DrawScope.steps(state: AppState, layer: Int, out: (Int) -> Boolean) {
    if (layer == 0) gridLines(4, 4)
    if (layer != 1) return
    val cell = size.width / 4
    for (k in 0 until 16) {
        if (out(k)) continue
        val x = k % 4 * cell
        val y = k / 4 * cell
        val mask = state.song.fxSteps[state.pattern][k]
        if (mask == 0) hatchCircle(Offset(x + cell / 2, y + cell / 2), cell * .4f, Color(0xFF97979C))
        else fxStepCell(mask, x, y, cell, if (state.playing && k == state.step) 1.1f else 1f, state.stepVoice(k), state.fxBeat(k))
    }
}

/** Where the icon of an active effect grows from: the bricks and the wave reach the edge of the card, which would cut them. */
internal fun fxPivot(fx: Int, x: Float, y: Float, cell: Float) = Offset(x + if (fx == 7 || fx == 15) cell else cell / 2, y + cell / 2)

/** The lines between the effects, and between the steps until the [zoom] leaves only one in view. */
private fun DrawScope.effectLines(card: Rect, seen: Rect, zoom: Float) {
    for (i in 1 until 16) {
        val step = i % 4 == 0
        val color = Color(0xFF08080C).copy(alpha = if (step) 1f - zoom else .35f + .65f * zoom)
        val width = if (step) 2f else 1f + zoom
        val x = card.left + card.width * i / 16
        val y = card.top + card.height * i / 16
        if (x in seen.left..seen.right) drawLine(color, Offset(x, card.top), Offset(x, card.bottom), width)
        if (y in seen.top..seen.bottom) drawLine(color, Offset(card.left, y), Offset(card.right, y), width)
    }
}

/** The effects of the 16 steps on [card], where [seen] shows them: those [on] at full strength and the others pale. */
private fun DrawScope.effects(card: Rect, seen: Rect, on: (Int, Int) -> Float) {
    val cell = card.width / 16
    val canvas = drawContext.canvas.gfx()
    fun each(content: (Float, Int, Float, Float) -> Unit) {
        for (k in 0 until 16) for (fx in 0 until 16) {
            val x = card.left + (k % 4 * 4 + fx % 4) * cell
            val y = card.top + (k / 4 * 4 + fx / 4) * cell
            if (x < seen.right && y < seen.bottom && x + cell > seen.left && y + cell > seen.top) content(on(k, fx), fx, x, y)
        }
    }
    fun faded(area: Rect, strength: Float, content: () -> Unit) {
        val checkpoint = canvas.saveLayer(area.left, area.top, area.right, area.bottom, Paint().apply { alpha = (255 * (.22f + .78f * strength)).toInt() })
        content()
        canvas.restoreToCount(checkpoint)
    }
    // The pale ones share one layer: a layer for each is costly while the card moves.
    faded(seen, 0f) { each { strength, fx, x, y -> if (strength <= 0f) Picto.drawFx(canvas, fx, x, y, cell) } }
    each { strength, fx, x, y ->
        if (strength >= 1f) Picto.drawFx(canvas, fx, x, y, cell)
        else if (strength > 0f) faded(Rect(x, y, x + cell, y + cell), strength) { Picto.drawFx(canvas, fx, x, y, cell) }
    }
}

/** The eraser beside CLEAR, drawn like the mark beside DRUMS. */
internal fun DrawScope.eraserMark(ink: Color) = rotate(-45f) {
    val h = size.height * .56f
    val top = (size.height - h) / 2
    drawRect(ink, Offset(0f, top), Size(size.width, h), style = Stroke(1.5f))
    drawLine(ink, Offset(size.width * .36f, top), Offset(size.width * .36f, top + h), 1.5f)
}

/**
 * The effects of a step: its icon, or the FX card drawn small with each of them at its place.
 * The margin keeps them whole where the corner of the card rounds off the pad. The [picked] one shrinks and grows with its [beat], inside its place.
 */
internal fun DrawScope.fxStepCell(mask: Int, left: Float, top: Float, pad: Float, swell: Float = 1f, picked: Int = -1, beat: Float? = null) {
    val x = left + pad * .08f
    val y = top + pad * .08f
    val s = pad * .84f
    val single = mask.countOneBits() == 1
    val part = if (single) s else s / 4
    if (!single) for (i in 1..3) {
        drawLine(MINI_GRID, Offset(x + part * i, y), Offset(x + part * i, y + s), 1f)
        drawLine(MINI_GRID, Offset(x, y + part * i), Offset(x + s, y + part * i), 1f)
    }
    fun icon(fx: Int, size: Float) {
        val px = if (single) x else x + fx % 4 * part
        val py = if (single) y else y + fx / 4 * part
        scale(size, Offset(px + part / 2, py + part / 2)) { drawIntoCanvas { Picto.drawFx(it.gfx(), fx, px, py, part) } }
    }
    for (fx in 0 until 16) if (mask and (1 shl fx) != 0 && (beat == null || fx != picked)) icon(fx, swell)
    if (beat != null) icon(picked, .6f + .4f * beat)
}

private val MINI_GRID = INK.copy(alpha = .35f)
internal val FX_EDIT = Color(0xFFD3D7D2)
internal val FX_FACE = Color(0xFFD9D2CB)
