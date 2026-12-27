package com.moperator.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * The original's rate is enough for what moves by itself. A touch brings the display's own rate back.
 * What changes on its own must ask for it itself: the request of a parent that isn't drawn again doesn't count.
 */
internal const val CALM_RATE = 60f

/** A canvas for what changes while the rest of the screen doesn't. It is cut at its bounds. [place] moves it. */
@Composable
internal expect fun MovingLayer(modifier: Modifier, place: GraphicsLayerScope.() -> Unit = {}, draw: DrawScope.() -> Unit)
