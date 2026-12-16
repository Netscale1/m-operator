package com.moperator.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalWindowInfo
import com.moperator.gfx.gfx
import com.moperator.media.Clip
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A drawing snapshot. Neither pad assignments nor the sequencer are animation scratch space. */
internal class AutoReveal(val track: Int, clip: Clip, steps: IntArray, keys: Boolean,
                          seed: Int = Random.nextInt()) {
    // One visual shuffle per import. Drawing frames never consumes randomness.
    private val stops = IntArray(16) { it }.apply { shuffle(Random(seed)) }
    private val tick = 74 + (seed and 15)
    val icons = IntArray(16) { i -> clip.playableSlice(i)?.let { Picto.iconFor(it, i, track) } ?: -1 }
    private val result = IntArray(16) { i ->
        val mask = steps[i]
        if (mask == 0) -1 else mask.countTrailingZeroBits() xor (if (keys) 12 else 0)
    }
    var ms by mutableIntStateOf(0)
    val progress get() = (ms / DURATION.toFloat()).coerceIn(0f, 1f)

    // Once the rings arrive only redraw the grid for a roll or a step settling.
    val gridTime by derivedStateOf {
        when {
            ms < 495 -> ms
            ms >= 1500 -> 1500
            else -> maxOf(495, ms / tick * tick, if (ms < 1080) 0 else 1080 + (ms - 1080) / 28 * 28)
        }
    }

    // Stagger the stops without consuming any random numbers from the song.
    fun ordinal(i: Int, time: Int): Int {
        if (time >= 1080 + stops[i] * 28) return result[i]
        return (i * 5 + track * 3 + (time / tick) * (3 + 2 * (i % 5))) and 15
    }

    companion object { const val DURATION = 1720 }
}

@Composable
internal fun BindAutoReveal(state: AppState) {
    val scope = rememberCoroutineScope()
    val focused = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(state, focused) {
        var running: Job? = null
        if (focused) state.animateImport = { reveal ->
            val scale = scope.coroutineContext[MotionDurationScale]
            if ((scale?.scaleFactor ?: 1f) <= 0f) null else scope.launch {
                var previous = withFrameNanos { it }
                var elapsed = 0f
                while (reveal.ms < AutoReveal.DURATION) {
                    val frame = withFrameNanos { it }
                    val factor = scale?.scaleFactor ?: 1f
                    if (factor <= 0f) break
                    elapsed += (frame - previous) / 1_000_000f / factor
                    previous = frame
                    reveal.ms = elapsed.toInt()
                }
            }.also { running = it }
        }
        onDispose {
            state.animateImport = null
            running?.cancel()
        }
    }
}

private val numbers = Array(16) { (it + 1).toString() }

@Composable
internal fun RevealGrid(reveal: AutoReveal) {
    CardCanvas(Modifier.fillMaxSize(), Color(0xFFD3D7D2)) { layer ->
        if (layer == 0) {
            gridLines(4, 4)
            return@CardCanvas
        }
        val ms = reveal.gridTime
        val cell = size.minDimension / 4f
        for (i in 0..15) {
            val x = i % 4 * cell
            val y = i / 4 * cell
            val scatter = (i * 11 % 17) - 8
            val fall = ((ms - 130 - scatter * 4) / 245f).coerceIn(0f, 1f)
            if (fall < 1f && reveal.icons[i] >= 0) {
                drawIntoCanvas {
                    Picto.draw(it.gfx(), reveal.icons[i], x + cell * scatter * .075f * fall,
                        y + cell * (4 - i / 4) * fall * fall, cell, (255 * (1f - fall)).toInt(), layer)
                }
            }
            val arrival = ((ms - 255 - scatter * 5) / 200f).coerceIn(0f, 1f)
            if (arrival <= 0f || layer != 2) continue
            val center = Offset(x + cell * .5f, y + cell * (.5f + 2f * (1f - arrival) * (1f - arrival)))
            val pad = reveal.ordinal(i, ms)
            if (pad < 0) hatchCircle(center, cell * .4f, Color(0xFF97979C))
            else ring(center, cell * .4f, Color(Picto.padColor(reveal.track, pad)), numbers[pad])
        }
    }
}
