package com.moperator.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.preferredFrameRate

@Composable
internal actual fun MovingLayer(modifier: Modifier, place: GraphicsLayerScope.() -> Unit, draw: DrawScope.() -> Unit) =
    Canvas(modifier.preferredFrameRate(CALM_RATE).graphicsLayer { place() }) { clipRect { draw() } }
