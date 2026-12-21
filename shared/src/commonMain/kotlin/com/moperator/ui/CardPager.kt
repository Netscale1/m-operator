package com.moperator.ui

import com.moperator.gfx.gfx
import com.moperator.gfx.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round
import kotlin.random.Random

/** [span] cards are in full view at once, from [current] on; the phone shows one, large screens two. */
@Stable
class CardPager(val count: Int, start: Int = 0, val span: Int = 1) {
    val last = count - span
    var current by mutableIntStateOf(start.coerceIn(0, last)); private set
    var offset by mutableFloatStateOf(current.toFloat()); private set
    internal val cards = List(count) { CardMotion(this, it) }
    private var velocity = 0f
    private var dragging = false
    private var inertia = false
    private var dragVelocity = 0f
    private var dragStart = offset
    // The page a fling chose, settled on once the inertia runs out; -1 rounds to the nearest page.
    private var target = -1
    private var previousOffset = offset
    val moving get() = !dragging && (inertia || offset != current.toFloat() || velocity != 0f)

    fun goTo(page: Int) {
        current = page.coerceIn(0, last)
        dragging = false
        inertia = false
    }

    internal fun neighbour(direction: Int) = goTo(round(offset + direction).toInt())

    /** How far [page] has left the cards in full view: positive before them, negative after. */
    internal fun away(page: Int, at: Float = offset) = when {
        page < at -> at - page
        page > at + span - 1 -> at + span - 1 - page
        else -> 0f
    }

    internal fun drag(delta: Float) {
        if (!dragging) dragStart = offset
        dragging = true
        target = -1
        inertia = false
        velocity = 0f
        val before = offset
        offset = (offset + delta).coerceIn(0f, last.toFloat())
        dragVelocity = offset - before
        current = round(offset).toInt()
    }

    /**
     * Ends a drag. A quick flick, [velocity] in pages per second, moves on to the next card in its direction
     * even when the drag covered less than half a card; a slow release settles on the nearest card.
     */
    internal fun release(cancelled: Boolean = false, velocity: Float = 0f) {
        dragging = false
        inertia = !cancelled
        val moved = offset - dragStart
        target = if (!cancelled && abs(velocity) > FLING_VELOCITY && abs(moved) > FLING_DISTANCE && (velocity > 0) == (moved > 0))
            flung(velocity > 0).coerceIn(0, last) else if (span > 1) round(offset).toInt() else -1
        current = if (target >= 0) target else round(offset).toInt()
    }

    /** The page a flick moves on to. Where a hand's sweep is wider than a card, barely passing one doesn't skip the next. */
    private fun flung(forward: Boolean): Int {
        val slack = if (span > 1) .35f else 0f
        val start = round(dragStart).toInt()
        return if (forward) maxOf(ceil(offset - slack).toInt(), if (span > 1) start + 1 else 0)
        else minOf(floor(offset + slack).toInt(), if (span > 1) start - 1 else last)
    }

    internal fun advance(dt: Float, nestedLayers: Boolean = false) {
        // Nested cards render before their wrapper propagates the preceding frame's focus.
        if (nestedLayers) cards.forEach { if (abs(away(it.page)) < 1.25f) it.focus = away(it.page, previousOffset) }
        previousOffset = offset
        if (moving) {
            if (inertia) {
                dragVelocity *= .75f
                val before = offset
                offset = (offset + dragVelocity).coerceIn(0f, last.toFloat())
                // On large screens the inertia ends where the flick's page is reached, rather than carry past it and back.
                val arrived = span > 1 && target >= 0 && (offset - target) * dragVelocity >= 0f
                if (arrived) offset = if ((before - target) * dragVelocity < 0f) target.toFloat() else before
                if (arrived || abs(dragVelocity) < .01f) {
                    inertia = false
                    current = if (target >= 0) target else round(offset).toInt()
                    target = -1
                }
            } else {
                // Implicit critically damped spring, shared by every card through interruptions.
                val divisor = 1f + 30f * dt
                velocity = (velocity + (current - offset) * 900f * dt) / (divisor * divisor)
                offset += velocity * dt
                if (abs(current - offset) < .00001f && abs(velocity) < .0001f) {
                    offset = current.toFloat()
                    velocity = 0f
                }
            }
        }
        if (!nestedLayers) cards.forEach { if (abs(away(it.page)) < 1.25f) it.focus = away(it.page) }
    }

    companion object {
        const val PITCH = 1.025f
        // Android's ViewPager thresholds, about 400 dp/s after at least 25 dp, in cards.
        private const val FLING_VELOCITY = 1f
        private const val FLING_DISTANCE = .06f
        fun saver(count: Int, span: Int = 1) = Saver<CardPager, Int>(save = { it.current }, restore = { CardPager(count, it, span) })
    }
}

internal class CardMotion(val pager: CardPager, val page: Int) {
    val x = 600f + Random.nextFloat() * 250f
    val y = 250f + Random.nextFloat() * 100f
    val angle = -10f + Random.nextFloat() * 60f
    /** Where the neighbours are in full view they rest whole and pale; their sheets part only on the way. */
    val whole = pager.span > 1
    val spread get() = if (whole) focus * (1f - abs(focus)).coerceAtLeast(0f) * 1.6f else focus
    val fade get() = if (!whole) 1f else abs(focus).let { if (it <= 1f) 1f - .65f * it else (.35f * (1.25f - it) / .25f).coerceAtLeast(0f) }
    var focus by mutableFloatStateOf(pager.away(page).let { if (abs(it) < 1.25f) it else 0f })
}

private val LocalTrackHide = staticCompositionLocalOf { 0f }

private val LocalCardMotion = staticCompositionLocalOf<CardMotion?> { null }

/** A card outside any pager still lets its outgoing sheets fall away, as cards in a pager do. */
@Composable
internal fun StillCard(content: @Composable () -> Unit) {
    val motion = remember { CardMotion(CardPager(1), 0) }
    CompositionLocalProvider(LocalCardMotion provides motion) { content() }
}

/** Keep outgoing track and mode artwork alive while its sheets fall away. */
@Composable
internal fun TrackPanels(selected: Int, count: Int = 5, content: @Composable (Int, Boolean) -> Unit) {
    val hidden = remember(count) { List(count) { mutableFloatStateOf(if (it == selected) 0f else 1f) } }
    val velocity = remember(count) { FloatArray(count) }
    LaunchedEffect(selected) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(.1f)
            last = now
            var moving = false
            for (t in 0 until count) {
                val target = if (t == selected) 0f else 1f
                val delta = target - hidden[t].floatValue
                val divisor = 1f + 30f * dt
                velocity[t] = (velocity[t] + delta * 900f * dt) / (divisor * divisor)
                hidden[t].floatValue += velocity[t] * dt
                if (abs(delta) < .0001f && abs(velocity[t]) < .001f) {
                    hidden[t].floatValue = target
                    velocity[t] = 0f
                } else moving = true
            }
            if (!moving) break
        }
    }
    for (t in (0 until count).filter { it != selected } + selected) {
        if (t == selected || hidden[t].floatValue < 1f) androidx.compose.runtime.key(t) {
            CompositionLocalProvider(LocalTrackHide provides hidden[t].floatValue) { content(t, t == selected) }
        }
    }
}

/** Each layer contains its real controls and a translucent sheet; the sheets darken where they overlap. */
@Composable
internal fun CardCanvas(modifier: Modifier, background: Color, layers: Int = 3, overlay: DrawScope.(Int) -> Unit = {}, draw: DrawScope.(Int) -> Unit) {
    val motion = LocalCardMotion.current
    val hidden = LocalTrackHide.current
    val tint = remember(background, layers) {
        Color((background.red / CREAM.red).pow(1f / layers).coerceIn(0f, 1f),
            (background.green / CREAM.green).pow(1f / layers).coerceIn(0f, 1f),
            (background.blue / CREAM.blue).pow(1f / layers).coerceIn(0f, 1f))
    }
    val ink = remember(background) {
        Paint().apply {
            blend = com.moperator.gfx.Blend.MULTIPLY
            // Existing artwork colours describe the composed panel, so remove its tint before multiplying.
            colorMatrix = (floatArrayOf(
                1f / background.red, 0f, 0f, 0f, 0f,
                0f, 1f / background.green, 0f, 0f, 0f,
                0f, 0f, 1f / background.blue, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ))
        }
    }
    val veil = remember { Paint() }
    val visible by remember(motion) { derivedStateOf { motion == null || abs(motion.pager.away(motion.page)) < 1.25f } }
    Box(modifier) {
        if (visible) for (layer in 0 until layers) {
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                if (motion != null && layer > 0) {
                    translationX = (-layer * motion.x * motion.spread + (1.5f - layer) * motion.y * hidden) * size.width / 1200f
                    translationY = ((layer - 1.5f) * motion.y * motion.spread + 1600f * hidden) * size.width / 1200f
                    rotationZ = -motion.angle * (layer - 1.5f) * (motion.spread + hidden)
                }
            }) {
                // The fade is drawn into the sheet: a layer's own alpha doesn't reach text and video on iOS.
                val shown = (1f - hidden).coerceIn(0f, 1f) * (motion?.fade ?: 1f)
                if (shown <= 0f) return@Canvas
                val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.width * .0625f))) }
                drawRoundRect(tint, cornerRadius = CornerRadius(size.width * .0625f), alpha = shown, blendMode = BlendMode.Multiply)
                drawRoundRect(Color.White.copy(alpha = .25f), cornerRadius = CornerRadius(size.width * .0625f), alpha = shown, style = Stroke(size.width / 600))
                clipPath(outline) {
                    val canvas = drawContext.canvas.gfx()
                    fun faded(paint: Paint, content: () -> Unit) {
                        paint.alpha = (255 * shown).toInt()
                        val checkpoint = canvas.saveLayer(0f, 0f, size.width, size.height, paint)
                        try { content() } finally { canvas.restoreToCount(checkpoint) }
                    }
                    faded(ink) { draw(layer) }
                    if (shown == 1f) overlay(layer) else faded(veil) { overlay(layer) }
                }
            }
        }
    }
}

@Composable
internal fun CardRow(
    pager: CardPager, inset: Dp, nestedLayers: Boolean = false, reach: Dp = 0.dp, grab: (Int) -> Dp = { 0.dp },
    vertical: Boolean = false, content: @Composable (Int) -> Unit,
) {
    val pace = LocalPace.current
    LaunchedEffect(pager, nestedLayers) {
        var last = pace.frame { it }
        while (true) {
            val now = pace.frame { it }
            pager.advance(((now - last) / 1_000_000_000f).coerceAtMost(.1f), nestedLayers)
            last = now
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Stacked, the cards slide sideways. In two columns they move up and down, between the exposed
        // top and bottom edges, and keep their width.
        val pageW = (if (vertical) maxHeight else maxWidth) - inset * 2
        val density = androidx.compose.ui.platform.LocalDensity.current
        val pitch = with(density) { pageW.toPx() * CardPager.PITCH }
        val insetPx = with(density) { inset.toPx() }
        // A drag along the pager may also start on the card itself, within [grab] of its edges, where its
        // controls have no use for it. It works in the Initial pass so it can take the gesture from them once
        // the finger clearly moves that way; taps and drags across stay with the card.
        Box(Modifier.fillMaxSize().pointerInput(pager, pitch, insetPx, vertical) {
            pageDrag(pager, pitch, PointerEventPass.Initial, vertical = vertical) { at ->
                val length = (if (vertical) size.height else size.width).toFloat()
                val along = if (vertical) at.y else at.x
                val band = grab(pager.current).let { if (it == Dp.Infinity) length else it.toPx() }
                val end = length - insetPx
                band > 0f && (along in insetPx..minOf(insetPx + band, end) && pager.current > 0 ||
                    along in maxOf(end - band, insetPx)..end && pager.current < pager.count - 1)
            }
        }.pointerInput(pager, pitch, insetPx, vertical) {
            // Anywhere else on the card, a touch that no control took (blank parts of a page) can swipe too.
            pageDrag(pager, pitch, PointerEventPass.Final, free = true, vertical = vertical) { at ->
                if (vertical) at.y in insetPx..size.height - insetPx else at.x in insetPx..size.width - insetPx
            }
        }) {
            for (page in 0 until pager.count) {
                val motion = pager.cards[page]
                Box(Modifier.fillMaxSize().padding(horizontal = inset, vertical = if (vertical) inset else 0.dp)
                    .graphicsLayer {
                        if (vertical) translationY = (page - pager.offset) * pitch
                        else translationX = (page - pager.offset) * pitch
                    }) {
                    CompositionLocalProvider(LocalCardMotion provides motion) { content(page) }
                }
            }
            // The exposed edge selects the adjacent card without triggering its controls. In a window
            // wider than the panel the neighbour shows up to the screen edge, so [reach] extends it there.
            for (direction in listOf(-1, 1)) Box(
                (if (vertical) Modifier.fillMaxWidth().height(inset + reach)
                    .align(if (direction < 0) Alignment.TopCenter else Alignment.BottomCenter)
                    .offset(y = reach * direction)
                else Modifier.fillMaxHeight().width(inset + reach)
                    .align(if (direction < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .offset(x = reach * direction))
                .semantics {
                    if (pager.current + direction in 0 until pager.count) {
                        contentDescription = if (direction < 0) "Previous panel" else "Next panel"
                        onClick { pager.neighbour(direction); true }
                    }
                }.pointerInput(pager, pitch, vertical) {
                    pageDrag(pager, pitch, PointerEventPass.Main, vertical = vertical) { true }
                }.pointerInput(pager, direction) {
                    detectTapGestures { pager.neighbour(direction) }
                })
        }
    }
}

/**
 * The upper cards on a large screen: two whole cards of [side], the first starting at [lead], in a strip as wide
 * as the window. They move, part and fade as on the phone, and the neighbours show out to the window's edges.
 * A sideways swipe may start anywhere but on a card in [fixed], whose own drag goes sideways.
 */
@Composable
internal fun CardReel(
    pager: CardPager, side: Dp, lead: Dp, label: Dp, fixed: Int, title: @Composable (Int) -> Unit, content: @Composable (Int) -> Unit,
) {
    val pace = LocalPace.current
    LaunchedEffect(pager) {
        var last = pace.frame { it }
        while (true) {
            val now = pace.frame { it }
            pager.advance(((now - last) / 1_000_000_000f).coerceAtMost(.1f))
            last = now
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pitch = with(density) { side.toPx() * CardPager.PITCH }
    val leadPx = with(density) { lead.toPx() }
    Box(Modifier.fillMaxWidth().height(label + side).pointerInput(pager, pitch, leadPx) {
        pageDrag(pager, pitch, PointerEventPass.Initial) { at ->
            val page = floor((at.x - leadPx) / pitch + pager.offset).toInt()
            page != fixed || page !in pager.current until pager.current + pager.span
        }
    }.pointerInput(pager, pitch) { pageDrag(pager, pitch, PointerEventPass.Final, free = true) { true } }) {
        for (page in 0 until pager.count) {
            Box(Modifier.offset(x = lead).width(side).height(label + side).graphicsLayer { translationX = (page - pager.offset) * pitch }) {
                Box(Modifier.fillMaxWidth().height(label).graphicsLayer { alpha = 1f - abs(pager.away(page)).coerceAtMost(1f) }, contentAlignment = Alignment.Center) {
                    title(page)
                }
                Box(Modifier.offset(y = label).size(side)) {
                    CompositionLocalProvider(LocalCardMotion provides pager.cards[page]) { content(page) }
                }
            }
        }
        // A tap on a neighbour brings it in without reaching its controls.
        for (direction in listOf(-1, 1)) Box(Modifier.width(lead).fillMaxHeight()
            .align(if (direction < 0) Alignment.CenterStart else Alignment.CenterEnd)
            .semantics {
                if (pager.current + direction in 0..pager.last) {
                    contentDescription = if (direction < 0) "Previous panel" else "Next panel"
                    onClick { pager.neighbour(direction); true }
                }
            }.pointerInput(pager, direction) { detectTapGestures { pager.neighbour(direction) } })
    }
}

/** How far into a card a page swipe may start where the card's own controls leave the edge free. */
internal val EDGE_GRAB = 20.dp

/**
 * Drags [pager] with a gesture along its axis (sideways, or up and down when [vertical]) that starts where
 * [zone] allows; with [free], only where the touch down reached no control. Once the finger has moved past
 * the touch slop along the axis the gesture is the pager's and its events are consumed; a start across the
 * axis leaves it alone. The release passes on the finger's velocity so a short flick still turns the page.
 */
private suspend fun PointerInputScope.pageDrag(
    pager: CardPager, pitch: Float, pass: PointerEventPass, free: Boolean = false, vertical: Boolean = false,
    zone: (Offset) -> Boolean,
) {
    awaitEachGesture {
        // [free]: only a touch down that no control consumed.
        val down = awaitFirstDown(requireUnconsumed = free, pass = pass)
        if (!zone(down.position)) return@awaitEachGesture
        val tracker = VelocityTracker().apply {
            addPosition(down.uptimeMillis, if (vertical) Offset(down.position.y, down.position.x) else down.position)
        }
        val slop = viewConfiguration.touchSlop
        // Measured in the pager's own axes: x along the cards, y across them.
        var total = Offset.Zero
        var dragging = false
        var released = false
        try {
            while (true) {
                val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed && !dragging) break
                tracker.addPosition(change.uptimeMillis, if (vertical) Offset(change.position.y, change.position.x) else change.position)
                if (!change.pressed) {
                    if (dragging) {
                        change.consume()
                        pager.release(velocity = -tracker.calculateVelocity().x / pitch)
                        released = true
                    }
                    break
                }
                val delta = change.positionChangeIgnoreConsumed().let { if (vertical) Offset(it.y, it.x) else it }
                if (!dragging) {
                    total += delta
                    // As soon as a drag across the pager would claim it.
                    if (abs(total.y) > slop / 2 && abs(total.y) >= abs(total.x)) break
                    if (abs(total.x) > slop && abs(total.x) > abs(total.y)) {
                        dragging = true
                        pager.drag(-(total.x - slop * kotlin.math.sign(total.x)) / pitch)
                    }
                } else if (delta.x != 0f) pager.drag(-delta.x / pitch)
                if (dragging) change.consume()
            }
        } finally {
            if (dragging && !released) pager.release(cancelled = true)
        }
    }
}
