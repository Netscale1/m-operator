package com.moperator.ui

import com.moperator.platform.nanoTime
import com.moperator.gfx.gfx
import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos

private val UPPER = listOf("VIDEO", "PATTERN", "MIXER", "TEMPO", "SLICES")
private const val KEYPADS = 8 // Four tracks with drum and melodic layouts.
private const val FX_PANEL = KEYPADS * 2
private const val FX_STEPS_PANEL = FX_PANEL + 1
private val LOWER = listOf("KEYPAD", "XY")
private val CARD = RoundedCornerShape(18.dp)

@Composable
fun MainScreen(state: AppState) {
    BindAutoReveal(state)
    val video = androidx.compose.runtime.remember(state) { com.moperator.video.LiveVideo() }
    androidx.compose.runtime.DisposableEffect(video) { onDispose { video.close() } }
    LaunchedEffect(Unit) {
        while (true) state.pace.frame { state.poll(it); video.present() }
    }
    val upper = rememberSaveable(saver = CardPager.saver(UPPER.size)) { CardPager(UPPER.size) }
    val sliceEdit = state.edit && upper.current == 4 && !state.fxPanel
    val lower = rememberSaveable(saver = CardPager.saver(LOWER.size)) { CardPager(LOWER.size) }
    var deskLayout by remember { mutableStateOf(false) }
    LaunchedEffect(video) {
        // Ticks that pass while a picture is being made are skipped.
        androidx.compose.runtime.snapshotFlow { state.videoTick }.collect {
            if (!state.importing && (state.preview || deskLayout || upper.away(0) < 1.25f)) video.update(state.engine, state.song, state.videoClock.frame,
                if (state.preview) state.engine.videoTrackFor(if (state.fxPanel) 0 else state.track) else state.videoTrack)
        }
    }
    LaunchedEffect(upper.current) {
        if (upper.current == 1) state.releasePattern()
    }

    // The original's rate is enough for what moves by itself. A touch brings the display's own rate back.
    Box(Modifier.fillMaxSize().preferredFrameRate(60f).background(CREAM)) {

        var origin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        var verticalCards by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        BoxWithConstraints(Modifier.fillMaxSize().mainPadding().onGloballyPositioned { origin = it.positionInWindow().y }) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val baseWidth = maxWidth.coerceAtMost(520.dp)
            val fullBarHeight = topBarHeight(maxWidth)
            val stackedHeight = minOf(baseWidth * (5f / 6),
                (maxHeight - fullBarHeight - 132.5.dp) / (1 + CardPager.PITCH), maxHeight / 2 - 98.2.dp)
            // Half open across a horizontal fold, everything moves below the hinge, as on a laptop.
            val fold = LocalFold.current?.let { f ->
                with(density) { (f.top - origin).toDp() to (f.bottom - origin).toDp() }
            }?.takeIf { (top, bottom) -> top > maxHeight / 4 && bottom < maxHeight - 240.dp }
            // A landscape or nearly square window (an open foldable), or one too short for two stacked cards,
            // puts them side by side. Their cards then move up and down, with the transport under the upper
            // card and the tracks under the keypad. Keep four 48dp pads across each card.
            // A tablet or an open foldable lays out every card it has room for at once: the video, the upper
            // card, the keypad and the XY pad, each as large as the window allows.
            // Half open like a laptop, the upper cards stand on the screen behind the hinge and the rest lies in front.
            val desk = minOf(maxWidth, maxHeight) >= 600.dp &&
                (fold == null || fold.first >= 260.dp && maxHeight - fold.second >= 330.dp)
            val columns = !desk && (fold != null || maxWidth >= 472.8.dp && (maxWidth >= maxHeight * .8f || stackedHeight < 192.dp))
            androidx.compose.runtime.SideEffect { verticalCards = columns; deskLayout = desk }
            @Composable fun UpperLabel(width: Dp) {
                // In columns the neighbouring titles would land on the other column.
                Box(Modifier.width(width).height(30.3.dp).then(if (columns) Modifier.clipToBounds() else Modifier)) {
                    SlidingLabel(upper, UPPER) { upper.goTo((upper.current + 1) % UPPER.size) }
                }
            }
            @Composable fun LowerLabel(width: Dp) {
                Box(Modifier.width(width).height(32.2.dp).then(if (columns) Modifier.clipToBounds() else Modifier)) {
                    LowerLabels(state, lower, sliceEdit)
                }
            }
            // [panel] is the width of a card with its exposed edges. Stacked, the card is 5/6 of it high and its
            // neighbours show out to the window edge ([reach]). In columns the panel is square: the card keeps
            // the same shape and size and its neighbours show above and below it, inside the panel.
            @Composable fun CardPanel(panel: Dp, key: String, content: @Composable () -> Unit) {
                if (!columns) BoxWithAspect(Modifier.width(panel).anchor(state, key)) { content() }
                else Box(Modifier.size(panel).clipToBounds()) {
                    Box(Modifier.align(Alignment.Center).width(panel).height(panel * (5f / 6)).anchor(state, key))
                    content()
                }
            }
            @Composable fun UpperPanel(panel: Dp, reach: Dp) {
                CardPanel(panel, "upper") {
                    // The picture takes only vertical drags, so a sideways swipe anywhere on it turns the page; slice
                    // keeps its edges for the trim handles, and the lower row's pads sound on touch. Moving up and
                    // down, the picture keeps its drag and the cards turn from their edges.
                    CardRow(upper, panel / 12, reach = reach, vertical = columns, grab = {
                        when (it) { 0 -> if (columns) EDGE_GRAB else Dp.Infinity; 4 -> 0.dp; else -> EDGE_GRAB }
                    }) { page ->
                        when (page) {
                            0 -> VideoPage(state, video)
                            1 -> PatternPage(state)
                            2 -> MixerPage(state)
                            3 -> TempoPage(state)
                            else -> SlicePage(state)
                        }
                    }
                }
            }
            @Composable fun LowerPanel(panel: Dp, reach: Dp) {
                CardPanel(panel, "lower") {
                    val reveal = state.autoReveal
                    if (reveal != null) {
                        // The same square as the card it covers: inset on every side only when the panel is square.
                        Box(Modifier.fillMaxSize().padding(horizontal = panel / 12, vertical = if (columns) panel / 12 else 0.dp)) {
                            RevealGrid(reveal)
                        }
                    } else CardRow(lower, panel / 12, nestedLayers = true, reach = reach, vertical = columns) { page ->
                        if (page == 1) XyCard(state) else KeypadCard(state, sliceEdit, columns)
                    }
                }
            }
            if (desk) Desk(state, video, upper, lower, sliceEdit, maxWidth, maxHeight, fold)
            else if (columns) {
                val areaTop = fold?.second ?: 0.dp
                val areaHeight = maxHeight - areaTop
                // The margins grow from nothing at the narrowest window that takes two 48dp-pad cards.
                val margin = ((maxWidth - 472.8.dp) / 6).coerceIn(0.dp, 24.dp)
                val gap = 12.dp + margin / 2
                val widest = ((maxWidth - gap - margin * 2) / 2).coerceAtMost(520.dp)
                // Label, card, labels and the bar under it; the transport bar is .128 of its width high.
                fun fits(panel: Dp) = panel + 30.3.dp + 32.2.dp + maxOf(panel * .128f, 66.dp) + 8.dp
                var panel = widest
                if (fits(panel) > areaHeight) panel = minOf(widest, (areaHeight - 30.3.dp - 32.2.dp - 74.dp) / 1.128f)
                panel = panel.coerceAtLeast(minOf(230.4.dp, widest))
                val barSlot = maxOf(panel * .128f, 66.dp)
                val scroll = fits(panel) > areaHeight
                if (fold != null) Canvas(Modifier.fillMaxWidth().height(fold.second - fold.first).offset(y = fold.first)) {
                    drawLine(MUTED.copy(alpha = .5f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx())
                }
                Column(
                    Modifier.fillMaxWidth().height(areaHeight).offset(y = areaTop)
                        .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            UpperLabel(panel)
                            UpperPanel(panel, 0.dp)
                            Spacer(Modifier.height(32.2.dp))
                            Box(Modifier.height(barSlot), contentAlignment = Alignment.Center) {
                                TopBar(state, panel, panel * .128f)
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(Modifier.height(30.3.dp))
                            LowerPanel(panel, 0.dp)
                            LowerLabel(panel)
                            Box(Modifier.width(panel).height(barSlot), contentAlignment = Alignment.Center) { BottomBar(state) }
                        }
                    }
                }
            } else {
                // A tablet held upright keeps the phone's proportions for the bar, centred above the cards.
                val barWidth = maxWidth.coerceAtMost(maxOf(baseWidth * 1.2f, 520.dp))
                val barHeight = topBarHeight(barWidth, (maxWidth - barWidth) / 2)
                val fittingHeight = stackedHeight
                val scroll = fittingHeight < 192.dp
                val panelWidth = (fittingHeight.coerceAtLeast(192.dp) * (6f / 5)).coerceAtMost(baseWidth)
                val cardHeight = panelWidth * (5f / 6)
                val reach = ((maxWidth - panelWidth) / 2).coerceAtLeast(0.dp)
                val labelTop = maxHeight / 2 - cardHeight * CardPager.PITCH - 30.3.dp
                Column(
                    Modifier.fillMaxSize().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TopBar(state, barWidth, barHeight)
                    Spacer(Modifier.height(if (scroll) 4.dp else (labelTop - barHeight).coerceAtLeast(4.dp)))
                    UpperLabel(panelWidth)
                    UpperPanel(panelWidth, reach)
                    Spacer(Modifier.height(cardHeight * (CardPager.PITCH - 1)))
                    LowerPanel(panelWidth, reach)
                    LowerLabel(panelWidth)
                    if (!scroll) Spacer(Modifier.weight(1f))
                    BottomBar(state)
                }
            }
        }

        state.version
        val uAnchor = if (!deskLayout) state.anchors["upper"] else if (upper.current == 1) state.anchors["first"] else null
        if ((deskLayout || upper.offset < 1.25f) && state.emptyTrack && uAnchor != null) {
            val start = androidx.compose.runtime.remember { nanoTime() }
            val unit = uAnchor.width * (5f / 6) / 1200
            val left = uAnchor.left + uAnchor.width / 12
            fun phase() = ((state.frame - start).coerceAtLeast(0L) % 1_000_000_000L) / 1_000_000_000f
            Box(Modifier.fillMaxSize().graphicsLayer {
                val shift = if (deskLayout) 0f else -upper.offset * unit * 1200 * CardPager.PITCH
                if (verticalCards) translationY = shift else translationX = shift
            }) {
                Canvas(Modifier.fillMaxSize()) {
                    val t = (phase() * 3).coerceAtMost(1f)
                    val height = (28.85f + 383.7f * t * t * (3 - 2 * t)) * unit
                    val cx = left + 784 * unit
                    val bottom = uAnchor.top + 291 * unit
                    val top = bottom - height
                    val col = Color(0xFF0F5A40)
                    clipRect(top = uAnchor.top - 146.1f * unit, bottom = bottom) {
                        drawLine(col, Offset(cx, top + 24 * unit), Offset(cx, bottom), 8 * unit)
                        drawPath(Path().apply {
                            moveTo(cx, top); lineTo(cx + 17 * unit, top + 28 * unit)
                            lineTo(cx - 17 * unit, top + 28 * unit); close()
                        }, col)
                    }
                }
                val density = androidx.compose.ui.platform.LocalDensity.current
                Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((left + 816 * unit).toInt(), (uAnchor.top + 91.5f * unit).toInt()) }
                    .graphicsLayer {
                        alpha = if (phase() < 5f / 6) 1f else 0f
                        scaleX = 1.05f
                        transformOrigin = TransformOrigin(0f, 0f)
                    }) {
                    val importSize = (46 * unit / density.density).sp
                    androidx.compose.foundation.text.BasicText(androidSpaced("IMPORT\nSAMPLES\nFROM\nVIDEO", "roboto400", importSize, 0.sp, density), style = androidx.compose.ui.text.TextStyle(
                        color = NAVY, fontSize = importSize,
                        lineHeight = (52 * unit / density.density).sp,
                        fontFamily = PlainFont,
                    ))
                }
            }
        }
        Overlays(state, upper.current, lower.current, video)
    }
}

@Composable
private fun KeypadCard(state: AppState, sliceEdit: Boolean, vertical: Boolean = false) {
    state.version
    val keypad = state.track * 2 + if (state.melodic) 1 else 0
    // Keep the outgoing artwork independent of the new EDIT/SLICES state.
    val selected = when {
        state.fxPanel && state.edit -> FX_STEPS_PANEL
        state.fxPanel -> FX_PANEL
        state.edit && !sliceEdit -> keypad + KEYPADS
        else -> keypad
    }
    TrackPanels(selected, count = FX_STEPS_PANEL + 1) { panel, active ->
        when (panel) {
            FX_PANEL -> FxPage(state, active)
            FX_STEPS_PANEL -> FxSteps(state, active, if (vertical) Offset(0f, -1f) else Offset(-1f, 0f))
            else -> KeypadPage(
                state, (panel % KEYPADS) / 2, active, melodic = panel % 2 == 1,
                editingSteps = panel >= KEYPADS, sliceEdit = sliceEdit,
            )
        }
    }
    if (selected == FX_STEPS_PANEL) FxStepPads(state)
}

@Composable
private fun XyCard(state: AppState) {
    TrackPanels(if (state.edit) 1 else 0, count = 2) { panel, active ->
        XyPage(state, interactive = active, editing = panel == 1)
    }
}

/**
 * The layout for tablets and open foldables: the phone's screen, two cards wide. Every card has the same size and
 * the same space around it, so the columns line up: two upper cards, which swipe as on the phone with their
 * neighbours showing at the sides, over the keypad and the XY pad, which stay. The transport is always at the top
 * and the tracks at the bottom. Half open across a horizontal [fold], the hinge runs between the two rows.
 */
@Composable
private fun Desk(
    state: AppState, video: com.moperator.video.LiveVideo, upper: CardPager, lower: CardPager,
    sliceEdit: Boolean, width: Dp, height: Dp, fold: Pair<Dp, Dp>?,
) {
    val reel = rememberSaveable(saver = CardPager.saver(UPPER.size, 2)) { CardPager(UPPER.size, upper.current, 2) }
    LaunchedEffect(Unit) { lower.goTo(0) }
    // The guide, the overlays and slice editing go by the second of the two cards; the first is the one before it.
    LaunchedEffect(reel.current) { upper.goTo(reel.current + 1) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            // Folding the device keeps the card in view.
            if (reel.current < reel.last) upper.goTo(reel.current)
            state.anchors.remove("first")
            state.anchors.remove("xy")
        }
    }
    val upperLabel = 30.3.dp
    val lowerLabel = 32.2.dp
    val foot = 14.dp
    val hinge = 10.dp
    // The bars keep the phone's proportions, with their outer controls on the outer edges of the cards.
    fun bar(side: Dp) = minOf(side * (1 + CardPager.PITCH) * 1.06f, width)
    fun strip(side: Dp) = side * (1 + CardPager.PITCH) / (TRACKS_END - TRACKS_START)
    fun tracks(side: Dp) = strip(side) * .083f + 6.dp + foot
    val widest = minOf(width / (1 + CardPager.PITCH + .2f), 620.dp)
    // Try the size without a camera cutout first, then give the bar what it really needs.
    @Composable fun fits(first: Dp): Dp {
        val top = topBarHeight(bar(first), (width - bar(first)) / 2)
        val room = if (fold == null) (height - top - upperLabel - lowerLabel - tracks(first)) / (1 + CardPager.PITCH)
        else minOf(fold.first - top - upperLabel - hinge, height - fold.second - hinge - lowerLabel - tracks(first))
        return minOf(room, widest)
    }
    val side = fits(fits(fits(widest)))
    val gap = side * (CardPager.PITCH - 1)
    val barWidth = bar(side)
    val barHeight = topBarHeight(barWidth, (width - barWidth) / 2)
    // Each card's anchor is 1.2 cards wide like the phone's panels, so the guide finds every card the same way.
    @Composable fun Card(key: String?, content: @Composable () -> Unit) {
        Box(Modifier.size(side), contentAlignment = Alignment.Center) {
            if (key != null) Box(Modifier.requiredWidth(side * 1.2f).fillMaxHeight().wholeAnchor(state, key))
            content()
        }
    }
    @Composable fun Reel() {
        CardReel(reel, side, (width - side * 2 - gap) / 2, upperLabel, fixed = 4, title = { page ->
            PageLabel(UPPER[page], minOf(130.dp, side)) { reel.goTo(page) }
        }) { page ->
            Card(when (page) { reel.current -> "first"; reel.current + 1 -> "upper"; else -> null }) {
                when (page) {
                    0 -> VideoPage(state, video)
                    1 -> PatternPage(state)
                    2 -> MixerPage(state, swiped = true)
                    3 -> TempoPage(state)
                    else -> SlicePage(state)
                }
            }
        }
    }
    @Composable fun Fixed() {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Card("lower") {
                    val reveal = state.autoReveal
                    if (reveal != null) RevealGrid(reveal) else StillCard { KeypadCard(state, sliceEdit) }
                }
                Box(Modifier.width(side).height(lowerLabel).clipToBounds(), contentAlignment = Alignment.Center) {
                    Box(Modifier.requiredWidth(side * 1.2f)) { LowerLabels(state, lower, sliceEdit, cap = side * 1.2f, centred = true) }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Card("xy") { StillCard { XyCard(state) } }
                Box(Modifier.width(side).height(lowerLabel).padding(top = 4.dp), contentAlignment = Alignment.Center) { PageLabel("XY") {} }
            }
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (fold != null) {
            Column(Modifier.fillMaxWidth().height(fold.first), horizontalAlignment = Alignment.CenterHorizontally) {
                TopBar(state, barWidth, barHeight)
                Spacer(Modifier.weight(1f))
                Reel()
                Spacer(Modifier.height(hinge))
            }
            Canvas(Modifier.fillMaxWidth().height(fold.second - fold.first)) {
                drawLine(MUTED.copy(alpha = .5f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx())
            }
            Spacer(Modifier.height(hinge))
            Fixed()
            Spacer(Modifier.weight(1f))
        } else {
            // A window held upright has height to spare: most of it goes outside, so the bars stay with their cards.
            Spacer(Modifier.weight(1f))
            TopBar(state, barWidth, barHeight)
            Spacer(Modifier.weight(.6f))
            Reel()
            Spacer(Modifier.height(gap))
            Fixed()
            Spacer(Modifier.weight(.6f))
        }
        val strip = strip(side)
        Box(Modifier.requiredWidth(strip).offset(x = strip * (.5f - (TRACKS_START + TRACKS_END) / 2))) { BottomBar(state, strip, tracks(side)) }
        if (fold == null) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun BoxWithAspect(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    BoxWithConstraints(modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(maxWidth * (5f / 6))) { content() }
    }
}

/** The song's video alone on black, where the video panel sits; tap anywhere to leave. */
@Composable
private fun Preview(state: AppState, video: com.moperator.video.LiveVideo) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).clickable(interactionSource = null, indication = null) { state.closePreview() }) {
        val top = 113.dp.coerceAtMost((maxHeight - 32.dp).coerceAtLeast(0.dp))
        val panelWidth = minOf(maxWidth, 520.dp, (maxHeight - top - 32.dp).coerceAtLeast(0.dp) * (6f / 5))
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(top))
            BoxWithAspect(Modifier.width(panelWidth)) {
                Canvas(Modifier.fillMaxSize().padding(horizontal = panelWidth / 12).clip(CARD)) {
                    drawIntoCanvas { video.draw(it.gfx(), size.width.toInt(), size.height.toInt()) }
                }
            }
            Spacer(Modifier.weight(1f))
            Label("TAP TO EXIT", 12.sp, MUTED, Modifier.padding(bottom = 18.dp), spacing = 1.sp)
        }
    }
}

/** The title belongs to the base sheet and follows the shared page position. */
@Composable
private fun SlidingLabel(pager: CardPager, names: List<String>, cap: Dp = 520.dp, onClick: () -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = cap).fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val pitch = with(density) { (maxWidth * (5f / 6)).toPx() * CardPager.PITCH }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            for (page in names.indices) Box(Modifier.graphicsLayer { translationX = (page - pager.offset) * pitch }) {
                PageLabel(names[page], onClick = onClick)
            }
        }
    }
}

@Composable
private fun PageLabel(text: String, width: Dp = 130.dp, onClick: () -> Unit) {

    Canvas(Modifier.semantics { contentDescription = text }.clickable(interactionSource = null, indication = null, onClick = onClick).size(width, 26.dp).padding(top = 0.dp)) {
        val cap = 9.5.dp.toPx()
        drawLabelBox(text, size.width / 2, size.height * 0.5f + cap / 2, cap, null, MUTED, squeeze = 0.66f)
    }
}

// ------------------------------------------------------------------ top bar

/** Reserve the screenshot's central camera gap; wider cutouts move the controls below it. */
@Composable
private fun topBarHeight(width: Dp, left: Dp = 0.dp): Dp {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cutoutTop = cutoutTopPx()
    val rects = cutoutRects()
    val px = with(density) { width.toPx() }
    val offset = with(density) { left.toPx() }
    val overlapsControls = rects.any { it.top < cutoutTop && it.right > offset && it.left < offset + px &&
        (it.left < offset + px * .44f || it.right > offset + px * .56f) }
    val top = if (overlapsControls) maxOf(width * .045f, with(density) { cutoutTop.toDp() } + 4.dp) else width * .045f
    return top + width * .083f
}

@Composable
private fun TopBar(state: AppState, width: Dp, height: Dp) {
    BoxWithConstraints(Modifier.width(width).height(height)) {
        val unit = maxWidth
        val h = unit * .083f
        val top = height - h
        fun position(x: Float, width: Float) = Modifier.offset(unit * x, top).size(unit * width, h)
        // EDIT tag: 75 x 37 dp, rounded left corners, a rounded arrow tip
        Canvas(position(.03f, .17f).anchor(state, "edit").clickable(interactionSource = null, indication = null) { state.toggleEdit() }) {
            state.version
            val w = size.width; val h = size.height
            val p = Path().apply {
                moveTo(w * 0.067f, 0f)
                lineTo(w * 0.715f, 0f)
                lineTo(w * 0.95f, h * 0.36f)
                quadraticBezierTo(w * 1.0f, h * 0.5f, w * 0.95f, h * 0.64f)
                lineTo(w * 0.715f, h)
                lineTo(w * 0.067f, h)
                quadraticBezierTo(0f, h, 0f, h * 0.86f)
                lineTo(0f, h * 0.14f)
                quadraticBezierTo(0f, 0f, w * 0.067f, 0f)
                close()
            }
            drawPath(p, UI_MUSTARD)
            drawLabelBox("EDIT", w * 0.455f, h * 0.72f, h * 0.44f, w * 0.625f, CREAM)
            if (state.edit) drawCircle(UI_MUSTARD, h * 0.1f, Offset(w * 0.98f, h * 1.03f))
        }
        // REC: 37 dp, turns mustard while editing
        Canvas(
            position(.23f, .083f).anchor(state, "rec").pointerInput(state) {
                // Each finger arms or disarms immediately, before the next pad hit.
                awaitPointerEventScope {
                    while (true) {
                        for (change in awaitPointerEvent().changes) {
                            if (change.pressed && !change.previousPressed && !change.isConsumed) {
                                change.consume()
                                state.recButton()
                            }
                        }
                    }
                }
            }
        ) {
            drawRoundRect(if (state.edit) UI_MUSTARD else UI_ORANGE, cornerRadius = CornerRadius(size.width * 0.16f))
            if (state.edit || !state.liveRec || state.recDotVisible) drawCircle(CREAM, size.width * 0.24f)
        }
        // PLAY: a triangle with softened corners, 26 x 31 dp. It never turns into a stop sign: while
        // the song plays it breathes with the beat, swelling about 19 % on every beat.
        Canvas(
            position(.35f, .083f).anchor(state, "play")
                .semantics { contentDescription = if (state.playing) "STOP" else "PLAY" }
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = state::togglePlay)
                .pointerInput(state) {
                    // Start or stop on contact. Consume the down before clickable sees it,
                    // keeping its keyboard and accessibility actions without a second toggle.
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        state.togglePlay()
                    }
                },
        ) {
            var sc = 1f
            if (state.playing) {
                state.frame
                val e = state.engine
                val frac = ((e.framesRendered - e.stepStartFrame).toFloat() / e.uiStepLen.toFloat()).coerceIn(0f, 1f)
                val phase = (((state.step.coerceAtLeast(0) % 4) + frac) / 4f)
                sc = 1f + 0.19f * (0.5f + 0.5f * cos(2f * PI.toFloat() * phase))
            }
            val r = size.height * (31f / 37) * 0.07f
            val hh = size.height * (31f / 37)
            val ww = size.width * (26f / 37)
            val ox = (size.width - ww) / 2f
            val oy = (size.height - hh) / 2f
            val p = Path().apply {
                moveTo(ox + r, oy + r)
                lineTo(ox + ww - r, oy + hh * 0.5f)
                lineTo(ox + r, oy + hh - r)
                close()
            }
            scale(sc, Offset(ox + ww * 0.4f, oy + hh * 0.5f)) {
                drawPath(p, UI_PLAY)
                drawPath(p, UI_PLAY, style = Stroke(r * 2f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        // SAMPLE (green): film a new sample for the selected track; resting while FX is open
        Canvas(position(.565f, .1125f).anchor(state, "sample").clickable(interactionSource = null, indication = null) { if (!state.fxPanel) state.openSample() }) {
            state.version
            val w = size.width; val h = size.height
            drawRoundRect(UI_GREEN.copy(alpha = if (state.fxPanel) 0.3f else 1f), cornerRadius = CornerRadius(h * 0.1f))
            // a line coming in from the left, down and up through two bends, then an arrow
            val p = Path().apply {
                moveTo(0f, h * 0.5f)
                lineTo(w * 0.195f, h * 0.5f)
                quadraticBezierTo(w * 0.27f, h * 0.5f, w * 0.27f, h * 0.58f)
                lineTo(w * 0.27f, h * 0.62f)
                arcTo(androidx.compose.ui.geometry.Rect(Offset(w * 0.345f, h * 0.62f), w * 0.075f), 180f, -180f, false)
                lineTo(w * 0.42f, h * 0.31f)
                arcTo(androidx.compose.ui.geometry.Rect(Offset(w * 0.5f, h * 0.31f), w * 0.08f), 180f, 180f, false)
                lineTo(w * 0.58f, h * 0.47f)
                quadraticBezierTo(w * 0.58f, h * 0.5625f, w * 0.64f, h * 0.5625f)
                lineTo(w * 0.74f, h * 0.5625f)
            }
            drawPath(p, CREAM, style = Stroke(h * 0.08f, cap = StrokeCap.Butt, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            val arrow = Path().apply {
                moveTo(w * 0.738f, h * 0.42f)
                lineTo(w * 0.926f, h * 0.566f)
                lineTo(w * 0.738f, h * 0.714f)
                close()
            }
            drawPath(arrow, CREAM)
        }
        Canvas(position(.71f, .133f).anchor(state, "guide").clickable(interactionSource = null, indication = null) { state.showGuide = true }) {
            drawLabelBox("GUIDE", size.width / 2, size.height * 0.72f, size.height * 0.4f, size.width * 0.84f, NAVY)
        }
        // settings: a grey ring round a black cog with square notches
        Canvas(position(.885f, .083f).anchor(state, "menu").clickable(interactionSource = null, indication = null) { state.openFile() }) {
            settingsIcon(UI_GEAR)
        }
    }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.settingsIcon(ring: Color) {
    val d = size.width
    drawCircle(ring, d * 0.5f)
    drawCircle(CREAM, d * 0.35f)
    drawCircle(UI_PLAY, d * 0.29f)
    for (i in 0 until 8) {
        rotate(15f + i * 45f, center) {
            drawRect(CREAM, Offset(center.x - d * 0.045f, center.y - d * 0.31f), Size(d * 0.09f, d * 0.09f))
        }
    }
}

// ------------------------------------------------------------------ lower labels and bottom bar

@Composable
private fun LowerLabels(state: AppState, pager: CardPager, sliceEdit: Boolean, cap: Dp = 520.dp, centred: Boolean = false) {
    state.version
    state.track
    BoxWithConstraints(Modifier.widthIn(max = cap).fillMaxWidth().padding(top = 4.dp)) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        // [centred]: the title keeps the middle of its card and the mode starts at the card's edge.
        val compact = !centred && maxWidth < 340.dp
        val modeInset = if (compact || centred) maxWidth / 12 else 40.dp
        val labelWidth = if (centred) 80.dp else if (compact) (maxWidth - modeInset * 2 - 100.dp).coerceIn(26.dp, 130.dp) else 130.dp
        val modePivotX = with(density) { maxWidth.toPx() / 2 - modeInset.toPx() }
        val cardWidth = with(density) { (maxWidth * (5f / 6)).toPx() }
        for (page in 0 until pager.count) {
            val motion = pager.cards[page]
            val clear = state.fxMenu != null
            if (page == 0 && (clear || !state.edit && !state.fxPanel)) Row(
                Modifier.align(Alignment.CenterStart).padding(start = modeInset)
                    .graphicsLayer {
                        translationX = (page - pager.offset) * cardWidth * CardPager.PITCH - motion.x * motion.focus * cardWidth / 1200f
                        translationY = -.5f * motion.y * motion.focus * cardWidth / 1200f
                        rotationZ = .5f * motion.angle * motion.focus
                        transformOrigin = TransformOrigin(modePivotX / size.width, .5f - cardWidth * (653f / 1200f) / size.height)
                    }.then(if (compact) Modifier.width(96.dp) else Modifier)
                    .anchor(state, "mode").clickable(interactionSource = null, indication = null) {
                        if (clear) state.pressFxMenu(FX_MENU_CLEAR) else state.toggleMode()
                    }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(11.dp)) {
                    if (clear) { eraserMark(NAVY); return@Canvas }
                    drawRect(NAVY, Offset(0f, 0f), Size(size.width * 0.65f, size.height * 0.65f), style = Stroke(1.5f))
                    drawRect(NAVY, Offset(size.width * 0.35f, size.height * 0.35f), Size(size.width * 0.65f, size.height * 0.65f), style = Stroke(1.5f))
                }
                Spacer(Modifier.width(5.dp))
                Label(if (clear) "CLEAR" else if (state.melodic) "MELODIC" else "DRUMS", 12.sp, NAVY)
            }
            Box(Modifier.align(if (compact) Alignment.CenterEnd else Alignment.Center)
                .padding(end = if (compact) modeInset else 0.dp)
                .graphicsLayer { translationX = (page - pager.offset) * cardWidth * CardPager.PITCH }) {
                PageLabel(if (page == 1) "XY" else if (sliceEdit) "KEYPAD" else if (clear) "STEP ${state.fxMenu!! + 1}" else if (state.edit) "EDIT" else if (state.fxPanel) "FX" else "KEYPAD", labelWidth) {
                    pager.goTo((pager.current + 1) % pager.count)
                }
            }
        }
    }
}

/** Where the tracks bar's first and last marks stand, as fractions of its width. */
private const val TRACKS_START = .118f
private const val TRACKS_END = .955f

@Composable
private fun BottomBar(state: AppState, widest: Dp = 520.dp, height: Dp = 66.dp) {
    BoxWithConstraints(Modifier.widthIn(max = widest).fillMaxWidth().height(height).anchor(state, "tracks")) {
        val unit = maxWidth
        val h = unit * .083f
        fun position(x: Float, width: Float) = Modifier.offset(unit * x, 6.dp).size(unit * width, h)
        Canvas(position(.11f, .075f)) {
            drawLabelBox("TR", size.width / 2, size.height * 0.9f, size.height * 0.62f, size.width, NAVY)
        }
        for (t in 0 until 4) {
            Canvas(
                position(.23f + t * .14f, .125f).anchor(state, "track$t")
                    .clickable(interactionSource = null, indication = null) { state.selectTrack(t) }
            ) {
                val sel = state.track == t && !state.fxPanel
                val w = size.width
                drawRoundRect(if (sel) UI_TR_ON else UI_TR_OFF, size = Size(w, size.height), cornerRadius = CornerRadius(size.height * 0.1f))
                drawLabelBox("${t + 1}", w / 2, size.height * 0.78f, size.height * 0.5f, null, CREAM)
            }
        }
        // FX: square but for a deeply rounded bottom-right corner
        Canvas(
            position(.82f, .135f).anchor(state, "fx")
                .semantics { contentDescription = "Open FX" }
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = state::toggleFxPanel)
                .pointerInput(state) {
                    // Route a second finger to FX immediately. A click on release would clear its pad.
                    awaitEachGesture {
                        awaitFirstDown().consume()
                        state.toggleFxPanel()
                    }
                },
        ) {
            state.version
            val w = size.width; val h = size.height
            val small = h * 0.05f; val big = h * 0.38f
            val p = Path().apply {
                moveTo(small, 0f); lineTo(w - small, 0f)
                quadraticBezierTo(w, 0f, w, small)
                lineTo(w, h - big)
                quadraticBezierTo(w, h, w - big, h)
                lineTo(small, h)
                quadraticBezierTo(0f, h, 0f, h - small)
                lineTo(0f, small)
                quadraticBezierTo(0f, 0f, small, 0f)
                close()
            }
            drawPath(p, if (state.fxPanel) FX_ON else UI_FX_OFF)
            drawLabelBox("FX", w * 0.48f, h * 0.7f, h * 0.38f, w * 0.54f, CREAM)
        }
    }
}

// ------------------------------------------------------------------ overlays

@Composable
private fun Overlays(state: AppState, upperPage: Int, lowerPage: Int, video: com.moperator.video.LiveVideo) {
    FxMenu(state)
    if (state.showFile) FileScreen(state)
    if (state.showSample) SampleScreen(state)
    if (state.preview && !state.importing) Preview(state, video)
    state.busy?.let { label ->
        if (label == "EXPORTING") ExportScreen(state) else if (label == "LOADING") {

            Box(Modifier.fillMaxSize().pointerInput(Unit) {})
        } else {

            // The analysis runs over the upper card, on large screens the first of the two.
            val u = state.anchors["first"] ?: state.anchors["upper"]
            Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
                if (u != null) {
                    val dens = androidx.compose.ui.platform.LocalDensity.current
                    val reveal = state.autoReveal
                    val frac = if (reveal != null) 1f else state.busyProgress.coerceIn(0.03f, 1f)
                    Box(
                        Modifier
                            .offset { androidx.compose.ui.unit.IntOffset((u.left + 37.3f * dens.density).toInt(), (u.top + u.height * 0.406f).toInt()) }
                            .size(with(dens) { ((u.width - 74.6f * dens.density) * frac).toDp() }, with(dens) { (u.height * 0.19f).toDp() })
                            .drawWithContent {
                                if (reveal == null) drawContent()
                                else clipRect(right = size.width * reveal.progress) { this@drawWithContent.drawContent() }
                            }
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 3.dp, bottomEnd = 3.dp))
                            .background(Color(0xFF0F5A40))
                    ) {
                        Label(label, 12.sp, CREAM, Modifier.padding(start = 10.dp, top = 16.dp), lines = 1, spacing = 0.sp, literal = true, plain = true)
                    }
                }
            }
        }
    }
    state.toast?.let { msg ->
        Box(Modifier.fillMaxSize().barsPadding(), contentAlignment = Alignment.Center) {
            Label(msg, 13.sp, CREAM, Modifier.background(NAVY, RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 5.dp), lines = 3, spacing = 0.sp, literal = true, plain = true, align = TextAlign.Start)
        }
    }
    state.error?.let {
        Dim(onDismiss = { state.error = null }) {
            Sheet {
                Label("oops", 22.sp, Color(Pal.CRIMSON), weight = FontWeight.Light)
                Spacer(Modifier.height(6.dp))
                Label(it, 12.sp, NAVY, lines = 4)
            }
        }
    }
    if (state.showGuide) GuideOverlay(state, upperPage, lowerPage)
    if (state.showHelp) {
        Dim(onDismiss = { state.showHelp = false }) {
            Sheet {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Label("guide", 22.sp, NAVY, weight = FontWeight.Light)
                    Spacer(Modifier.height(10.dp))
                    listOf(
                        "● record" to "arm live recording: what you play lands in the pattern while it plays",
                        "SAMPLE" to "the green button films a new sample for the selected track",
                        "EDIT" to "tap to add or remove a step. slide up or down on a step to change its sound or note",
                        "drums / melodic" to "one slice per pad, or one slice played as a scale (LA TI DO RE / MI FA SO SI)",
                        "top panel" to "swipe or tap the side panels: video · pattern · mixer · tempo · slices",
                        "video" to "drag up / down on the picture to change the video filter",
                        "pattern" to "tap to select, hold several to chain. COPY, tap destinations, then COPY to confirm. LINK, tap patterns in order, then play.",
                        "mixer" to "drag crayons for volume, tap numbers to mute",
                        "tempo" to "drag the metronome for bpm, the swing dial or box for swing, the key box for key",
                        "slice" to "select a sample on the keypad. Pinch to zoom; slide the waveform to pan. Tap the side panel to leave.",
                        "slice trim" to "drag the bottom in/out handles, separately or together. The ends can meet but cannot cross.",
                        "slice view" to "selecting a pad centers its start and keeps the zoom. Each track remembers its view.",
                        "xy" to "swipe the lower panel to XY. EDIT shows pitch above and filter below; drag either lane to edit each step",
                        "video XY" to "select FX, then XY: four corners select videos 1–4. REC records movement; EDIT changes X and Y per step",
                        "FX" to "hold effects together to combine them; REC records them",
                        "FX steps" to "in EDIT, tap to add the last effect or remove it, slide up / down to change it, slide right to add another, hold to choose several",
                        "FX combined" to "slide sideways to pick one, which beats, and up / down to change it. Right past the last adds one, left takes it back.",
                        "FX menu" to "tap a step with several effects to open them. CLEAR empties it",
                        "file" to "songs: new, copy, load, delete, export an mp4 music video",
                    ).forEach { (k, v) ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Label(k, 11.sp, Color(Pal.ORANGE), Modifier.width(96.dp))
                            Label(v, 11.sp, NAVY, lines = 4)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Dim(onDismiss: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x88E9E5DC))
            .then(if (onDismiss != null) Modifier.clickable(interactionSource = null, indication = null, onClick = onDismiss) else Modifier.pressable({}, {})),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Sheet(content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(24.dp)
            .widthIn(max = 400.dp)
            .fillMaxWidth()
            .background(Color(0xFFF3F0E9), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0xFFD5D1C7), RoundedCornerShape(18.dp))
            .padding(22.dp)
    ) { content() }
}

@Composable
private fun ExportScreen(state: AppState) {
    val navy = Color(0xFF20255E)
    Box(Modifier.fillMaxSize().background(navy).pointerInput(Unit) {}) {
        Column(Modifier.align(Alignment.TopEnd).barsPadding().padding(top = 14.dp, end = 22.dp).clickable(interactionSource = null, indication = null) { state.abortExport() }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label("ABORT", 16.sp, CREAM, spacing = 0.sp, literal = true, plain = true)
            Box(Modifier.width(46.dp).height(3.dp).background(CREAM))
        }
        Canvas(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(top = 212.dp).height(68.dp)) {
            val p = state.busyProgress.coerceIn(0.02f, 1f)
            drawRect(CREAM, Offset.Zero, Size(size.width * p, size.height))
            clipRect(left = size.width * p) {
                var x = -size.height
                while (x < size.width) {
                    drawLine(CREAM.copy(alpha = 0.85f), Offset(x, size.height), Offset(x + size.height, 0f), 2.4f)
                    x += 9f
                }
            }
            drawLabel("RENDERING", size.width * 0.058f, size.height * 0.6f, size.height * 0.21f, navy, PaintAlign.LEFT, plain = true)
        }
    }
}
