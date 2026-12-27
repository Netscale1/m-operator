package com.moperator.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.moperator.platform.nanoTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val REST_AFTER_NS = 30_000_000_000L
private const val REST_FRAME_MS = 50L // 20 frames per second.
// Halves the rate of 120 and 144 Hz displays and keeps that of 60 and 90 Hz ones.
private const val CONTENT_NS = 10_500_000L
private const val PAUSE_NS = 1_000_000_000L

/**
 * How often the screen is drawn. Every display frame while something happens; after 30 seconds with no touch
 * and nothing playing or being worked on, 20 times a second, and the device may turn its screen off.
 */
class Pace {
    var resting by mutableStateOf(false); private set
    private var held = false
    private var touched = true
    private var lastActive = 0L
    private var lastUpdate = 0L

    /** Called on every frame drawn. [active] is anything that keeps the full rate without a touch. */
    fun update(now: Long, active: Boolean) {
        // Coming back from the background counts as a touch.
        if (active || held || touched || now - lastUpdate > PAUSE_NS) lastActive = now
        touched = false
        lastUpdate = now
        val rest = now - lastActive > REST_AFTER_NS
        if (rest != resting) resting = rest
    }

    fun touch(down: Boolean) {
        held = down
        touched = true
        if (resting) resting = false
    }

    private var lastContent = 0L

    /**
     * [frame] for what the cards show, at about 60 pictures per second like the original even where the display is
     * faster. Moving the cards themselves follows every display frame.
     */
    suspend fun content(onFrame: (Long) -> Unit) = frame {
        if (it - lastContent !in 0 until CONTENT_NS) {
            lastContent = it
            onFrame(it)
        }
    }

    /** [withFrameNanos] at the current rate. A touch ends the wait at once. */
    suspend fun <R> frame(onFrame: (Long) -> R): R {
        // Every loop wakes at the same moments, so that they share one frame.
        if (resting) withTimeoutOrNull(REST_FRAME_MS - nanoTime() / 1_000_000 % REST_FRAME_MS) {
            snapshotFlow { resting }.first { !it }
        }
        return withFrameNanos(onFrame)
    }
}

internal val LocalPace = staticCompositionLocalOf { Pace() }

/** Reports touches anywhere inside to [pace], without taking them from the controls. */
internal fun Modifier.wakes(pace: Pace) = pointerInput(pace) {
    try {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                pace.touch(down)
            }
        }
    } finally {
        pace.touch(false)
    }
}
