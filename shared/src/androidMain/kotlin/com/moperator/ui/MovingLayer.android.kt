package com.moperator.ui

import android.graphics.RenderNode
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize

/**
 * When a composable is drawn again, or a layer of its moves, Compose has Android draw the whole window again.
 * So what changes goes into a [Recording], which is replaced on its own.
 */
@Composable
internal actual fun MovingLayer(modifier: Modifier, place: GraphicsLayerScope.() -> Unit, draw: DrawScope.() -> Unit) {
    val recording = remember { Recording() }
    val turn = remember { intArrayOf(0) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    // Two layers, so that moving the first doesn't record the second again.
    Canvas(modifier.onSizeChanged { area = it }.graphicsLayer { place() }.preferredFrameRate(CALM_RATE).graphicsLayer {
        if (area == IntSize.Zero) return@graphicsLayer
        recording.record(this, area, draw)
        // Compose shows a layer again only if something about it changed. Without a clip or a shadow its shape has no effect.
        turn[0] = turn[0] xor 1
        shape = SHAPES[turn[0]]
    }) { recording.show(this) }
}

/**
 * A drawing kept to be shown again. Android works out what to draw again from the bounds of its nodes, but only if they
 * clip to them, as this one does. Compose's layers clip to an outline instead, which counts as the whole window.
 */
private class Recording {
    private val node = RenderNode("moving")
    private val scope = CanvasDrawScope()
    private var latest: (() -> Unit)? = null
    private var busy = false
    private var stale = false

    fun record(density: Density, area: IntSize, draw: DrawScope.() -> Unit) {
        latest = {
            node.setPosition(0, 0, area.width, area.height)
            val canvas = node.beginRecording()
            try { scope.draw(density, LayoutDirection.Ltr, Canvas(canvas), area.toSize(), draw) } finally { node.endRecording() }
        }
        renew()
    }

    /** Reading a derived state while drawing can report a change at once, and ask for this same recording again. */
    private fun renew() {
        stale = true
        if (busy) return
        busy = true
        try {
            while (stale) { stale = false; latest?.invoke() }
        } finally { busy = false }
    }

    fun show(on: DrawScope) {
        // Android drops recordings while the app is away.
        if (!node.hasDisplayList()) renew()
        on.drawContext.canvas.nativeCanvas.drawRenderNode(node)
    }
}

private class Plain : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rectangle(size.toRect())
}

private val SHAPES = arrayOf(Plain(), Plain())
