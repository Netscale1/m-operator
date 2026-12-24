package com.moperator.ui

import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SampleScreen(state: AppState) {
    val sources = rememberVideoSources(
        onFile = { file -> state.showSample = false; state.ingest(file, state.track) },
        onError = { state.error = it },
    )
    var guide by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().barsPadding().clickable(interactionSource = null, indication = null) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {

        Spacer(Modifier.fillMaxWidth().height(70.dp).background(CREAM.copy(alpha = 0.6f)))
    Column(Modifier.fillMaxWidth().weight(1f).background(CREAM), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(43.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 38.dp), contentAlignment = Alignment.TopCenter) {
            // Shorter screens (iPhones keep the home indicator inset) shrink both squares to keep the bottom row visible.
            val side = minOf(maxWidth, (maxHeight - 11.dp) / 2)
            Column {
                // RECORD WITH CAMERA
                Canvas(
                    Modifier.size(side).clip(RoundedCornerShape(18.dp)).background(Color(Pal.CRIMSON))
                        .clickable(interactionSource = null, indication = null) { sources.record() }
                ) { filmCamera(CREAM) }
                Spacer(Modifier.height(11.dp))
                // LOAD
                Canvas(
                    Modifier.size(side).clip(RoundedCornerShape(18.dp)).background(Color(0xFFD3D5D1))
                        .clickable(interactionSource = null, indication = null) { sources.pick() }
                ) {
                    val r = size.minDimension * 0.41f
                    drawCircle(Color(0xFF4F95B8), r, center)
                    drawCircle(Color(0xFFD3D5D1), r * 0.7f, center)
                    drawCircle(INK, r * 0.56f, center)

                    for (i in 0 until 7) {
                        rotate(i * 360f / 7 - 12f, center) {
                            drawRect(Color(0xFFD3D5D1), Offset(center.x - r * 0.1f, center.y - r * 0.6f), androidx.compose.ui.geometry.Size(r * 0.2f, r * 0.17f))
                        }
                    }
                    drawLabel("LOAD", center.x, center.y + r * 0.06f, r * 0.15f, CREAM.copy(alpha = 0.8f), PaintAlign.CENTER)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clickable(interactionSource = null, indication = null) { state.showSample = false }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(30.dp)) {
                    val k = size.width * 0.18f
                    drawLine(Color(Pal.MUSTARD), Offset(0f, 0f), Offset(size.width, size.height), k)
                    drawLine(Color(Pal.MUSTARD), Offset(size.width, 0f), Offset(0f, size.height), k)
                }
                Spacer(Modifier.width(6.dp))
                Label("EXIT", 14.sp, NAVY)
            }
            Spacer(Modifier.width(14.dp))
            for (t in 0 until 4) {
                Canvas(Modifier.weight(1f).height(38.dp).padding(horizontal = 3.dp).clickable(interactionSource = null, indication = null) { state.selectTrack(t) }) {
                    state.version
                    drawRoundRect(if (state.track == t) Color(0xFFA9A8B8) else TR_OFF.copy(alpha = 0.5f), cornerRadius = CornerRadius(size.height * 0.12f))
                    drawLabel("${t + 1}", size.width / 2, size.height * 0.72f, size.height * 0.6f, CREAM, PaintAlign.CENTER)
                }
            }
            Spacer(Modifier.width(10.dp))
            AutoSwitch(state)
        }
    }
    }
    // the top bar's GUIDE stays live here: it explains the three things on this screen
    state.anchors["guide"]?.let { g ->
        val dens = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.foundation.layout.Box(
            Modifier.offset { androidx.compose.ui.unit.IntOffset(g.left.toInt(), g.top.toInt()) }
                .size(with(dens) { g.width.toDp() }, with(dens) { g.height.toDp() })
                .clickable(interactionSource = null, indication = null) { guide = true }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawLabelBox("GUIDE", size.width / 2, size.height * 0.72f, size.height * 0.4f, size.width * 0.84f, NAVY)
            }
        }
    }
    if (guide) SampleGuide(state) { guide = false }
}

@Composable
private fun SampleGuide(state: AppState, onClose: () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().barsPadding().background(Color(0xA3E8E4DD)).clickable(interactionSource = null, indication = null) { onClose() }
    ) {
        val w = maxWidth
        val h = maxHeight
        val inset = 38.dp
        val side = w - inset * 2
        @Composable fun Tag(text: String, color: Color, mod: Modifier, dark: Boolean = false) {
            Label(text, 13.sp, if (dark) INK else CREAM, mod.background(color, RoundedCornerShape(2.dp)).padding(horizontal = 4.dp, vertical = 3.dp), lines = 4, spacing = 0.sp, weight = androidx.compose.ui.text.font.FontWeight.Medium)
        }
        val topY = 43.dp + 70.dp
        Tag("RECORD A NEW\nVIDEO CLIP AND\nIMPORT", Color(Pal.CRIMSON), Modifier.offset(inset + side * 0.14f, topY + side * 0.5f - 22.dp))
        Tag("IMPORT VIDEO\nFROM YOUR\nCAMERA ROLL", Color(0xFF2F6D93), Modifier.offset(inset + side * 0.3f, topY + side + 11.dp + side * 0.5f - 22.dp))
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 74.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Tag("AUTO GENERATE\nTRACK AND VIDEO\n(MAN / AUTO 1 / AUTO 2)", Color(Pal.ORANGE), Modifier)
            Box(Modifier.padding(end = 28.dp)) { Arrow(1, Color(Pal.ORANGE), periodMs = 650) }
        }
    }
}

@Composable
private fun AutoSwitch(state: AppState) {
    // Three original vector detents connected by a neutral gate. Each animation
    // moves along the guide instead of cutting diagonally across the plate.
    val mode = state.autoMode
    fun xFor(mode: AppState.AutoMode) = when (mode) {
        AppState.AutoMode.MAN -> .20f
        AppState.AutoMode.AUTO1 -> .50f
        AppState.AutoMode.AUTO2 -> .80f
    }
    fun yFor(mode: AppState.AutoMode) = if (mode == AppState.AutoMode.AUTO1) .30f else .78f
    val x = remember { Animatable(xFor(mode)) }
    val y = remember { Animatable(yFor(mode)) }
    LaunchedEffect(mode) {
        if (x.value != xFor(mode) || y.value != yFor(mode)) {
            y.animateTo(.54f, tween(85))
            x.animateTo(xFor(mode), tween(135))
            y.animateTo(yFor(mode), tween(105))
        }
    }
    Column(
        Modifier.semantics { contentDescription = "Generation mode ${mode.label}" }
            .clickable(interactionSource = null, indication = null) { state.toggleAutoGenerate() }.padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Label(mode.label, 13.sp, NAVY)
        Canvas(Modifier.size(56.dp, 40.dp)) {
            val w = size.width
            val h = size.height
            fun point(x: Float, y: Float) = Offset(w * x, h * y)
            drawRoundRect(Color(Pal.ORANGE), point(.04f, .12f), Size(w * .92f, h * .82f), CornerRadius(h * .14f))
            val neutral = .54f
            val width = h * .12f
            drawLine(INK, point(.20f, neutral), point(.80f, neutral), width, StrokeCap.Round)
            AppState.AutoMode.entries.forEach { detent ->
                val px = xFor(detent)
                val py = yFor(detent)
                drawLine(INK, point(px, neutral), point(px, py), width, StrokeCap.Round)
                drawCircle(CREAM.copy(alpha = .7f), h * .035f, point(px, py))
            }
            // Knob and small stem remain legible above the gate at phone size.
            val knob = point(x.value, y.value)
            drawCircle(CREAM, h * .115f, knob)
            drawCircle(NAVY, h * .093f, knob)
            drawCircle(CREAM.copy(alpha = .65f), h * .024f, knob - Offset(h * .025f, h * .025f))
        }
    }
}

/** A film camera on a tripod, with RECORD WITH CAMERA beside it. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.filmCamera(c: Color) {
    val w = size.width
    val h = size.height
    drawCircle(c, w * 0.135f, Offset(w * 0.38f, h * 0.25f))
    drawCircle(c, w * 0.135f, Offset(w * 0.64f, h * 0.25f))
    drawRect(c, Offset(w * 0.38f, h * 0.39f), Size(w * 0.27f, h * 0.2f))
    drawPath(Path().apply {
        moveTo(w * 0.38f, h * 0.42f)
        lineTo(w * 0.22f, h * 0.38f)
        lineTo(w * 0.22f, h * 0.59f)
        lineTo(w * 0.38f, h * 0.55f)
        close()
    }, c)
    val top = Offset(w * 0.515f, h * 0.59f)
    drawLine(c, top, Offset(w * 0.515f, h * 0.65f), w * 0.02f)
    for (dx in listOf(-0.16f, 0f, 0.16f)) drawLine(c, Offset(top.x, h * 0.64f), Offset(top.x + w * dx, h * 0.93f), w * 0.012f)
    drawLabel("RECORD", w * 0.7f, h * 0.44f, h * 0.035f, c)
    drawLabel("WITH", w * 0.7f, h * 0.485f, h * 0.035f, c)
    drawLabel("CAMERA", w * 0.7f, h * 0.53f, h * 0.035f, c)
}
