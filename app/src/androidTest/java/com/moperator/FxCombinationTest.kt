@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.moperator

import android.app.Instrumentation
import android.graphics.Bitmap
import com.moperator.gfx.canvasFor
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.Fx
import com.moperator.audio.MODE_KEYS
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.media.Slice
import com.moperator.platform.Prefs
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.moperator.ui.AppState
import com.moperator.ui.FX_MENU_CLEAR
import com.moperator.ui.FX_MENU_OUT
import com.moperator.ui.fxMenuHit
import com.moperator.video.VideoClock
import com.moperator.video.VideoRenderer
import java.io.File
import java.util.stream.IntStream
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Every pair of punch-in effects in both orders, LOOP in every position, and random presses: each one has to add to the others. */
class FxCombinationTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    private val log = StringBuilder()

    override fun onStart() {
        val result = runCatching { editing(); audioPairs(); loopEverywhere(); randomPresses(); videoPairs() }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }

    private val drums = FloatArray(SR * 4).also { pcm ->
        val r = Random(4)
        for (hit in 0 until 16) for (i in 0 until SR / 4) {
            val t = i / SR.toFloat()
            pcm[hit * SR / 4 + i] = .6f * exp(-t * 14) * (sin(2 * PI.toFloat() * (60 + hit * 25) * t) + .5f * (r.nextFloat() - .5f))
        }
    }
    private val keys = FloatArray(SR * 6) { i ->
        val t = i / SR.toFloat()
        .25f * (sin(2 * PI.toFloat() * 220 * t) + .6f * sin(2 * PI.toFloat() * 660 * t) + .3f * sin(2 * PI.toFloat() * 1760 * t)) * (.7f + .3f * sin(t * 9))
    }
    private fun pictures(count: Int, tint: Int) = List(count) { n ->
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { b ->
            val px = IntArray(96 * 96) { i ->
                val x = i % 96; val y = i / 96
                val on = ((x + n * 5) / 24 + (y + n * 3) / 32) % 2 == 0
                val v = if (on) 220 else 60
                (0xff shl 24) or ((v * (if (tint == 0) 1 else 0) + x) .coerceAtMost(255) shl 16) or ((v * 3 / 4 + y / 4) shl 8) or ((v * tint + n).coerceAtMost(255))
            }
            b.setPixels(px, 0, 96, 0, 0, 96, 96)
        }
    }

    private fun song(frames: Boolean) = Song().apply {
        bpm = 120f
        tracks[0].clip = Clip("d", "d", drums, if (frames) pictures(120, 0) else emptyList(), 30f,
            List(16) { Slice(it * SR / 4, (it + 1) * SR / 4, Category.TONE, Float.NaN) })
        tracks[1].clip = Clip("k", "k", keys, if (frames) pictures(180, 1) else emptyList(), 30f,
            List(3) { Slice(it * SR * 2, (it + 1) * SR * 2, Category.TONE, 57f) })
        for (s in listOf(0, 4, 8, 12)) set(0, 0, s, s / 4, true)
        for (s in listOf(2, 6, 10, 14)) set(0, 0, s, 8, true)
        for (s in listOf(0, 8)) set(0, 1, s, s / 8, true)
    }

    /** Presses [presses] (effect to millisecond) and returns the sound from [from] ms on. */
    private fun play(presses: List<Pair<Int, Int>>, from: Int = 2000, to: Int = 3500, song: Song = song(false)): FloatArray {
        val e = Engine(song)
        e.transport(true)
        val buf = FloatArray(384)
        val out = FloatArray((to - from) * 96)
        var mask = 0
        val end = to * 48
        while (e.framesRendered < end) {
            val at = e.framesRendered.toInt()
            for ((fx, ms) in presses) if (ms * 48 <= at) mask = mask or (1 shl fx)
            e.setLiveFx(mask, false)
            e.renderOffline(buf, 192)
            for (i in buf.indices) { val o = (at - from * 48) * 2 + i; if (o in out.indices) out[o] = buf[i] }
        }
        return out
    }
    private fun rms(x: FloatArray) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)
    private fun diff(a: FloatArray, b: FloatArray) = sqrt(a.indices.sumOf { val d = (a[it] - b[it]).toDouble(); d * d } / a.size)

    private val press = 1070

    private fun audioPairs() {
        val single = arrayOfNulls<FloatArray>(16)
        IntStream.range(0, 16).parallel().forEach { single[it] = play(listOf(it to press)) }
        val bad = java.util.Collections.synchronizedList(mutableListOf<String>())
        IntStream.range(0, 256).parallel().forEach { n ->
            val a = n / 16; val b = n % 16
            if (a != b) {
                val x = play(listOf(a to press, b to press + 600))
                val level = rms(x)
                val added = diff(x, single[a]!!) / maxOf(1e-9, level, rms(single[a]!!))
                if (!level.isFinite() || level < .01 || x.any { abs(it) > 1f }) bad += "${a + 1} then ${b + 1}: level $level"
                // A frozen sound no longer reads the tracks, so the four speed effects cannot reach it.
                if (added < .1 && !(a == Fx.FREEZE && b <= Fx.LOOP)) bad += "${a + 1} then ${b + 1}: adds $added"
            }
        }
        check(bad.isEmpty()) { bad.joinToString() }
        log.appendLine("audio pairs ok")
    }

    /** Drums alone, with rests between the hits, and LOOP pressed on each step with REVERSE before, after or absent. */
    private fun loopEverywhere() {
        val bad = java.util.Collections.synchronizedList(mutableListOf<String>())
        IntStream.range(0, 48).parallel().forEach { n ->
            val song = song(false).apply {
                tracks[1].clip = null
                steps[0][0].fill(0)
                for (x in listOf(0, 4, 8, 12)) set(0, 0, x, x / 4, true)
            }
            val at = 1000 + n % 16 * 125 + 20
            val presses = listOf(listOf(3 to at), listOf(3 to at, 1 to at + 30), listOf(1 to at, 3 to at + 30))[n / 16]
            val level = rms(play(presses, at + 500, at + 1500, song))
            if (level < .01) bad += "step ${n % 16} $presses: $level"
        }
        check(bad.isEmpty()) { bad.joinToString() }
        log.appendLine("loop on every step ok")
    }

    /** Eight seconds of random presses and releases, then the dry pattern has to come back. */
    private fun randomPresses() {
        val bad = java.util.Collections.synchronizedList(mutableListOf<String>())
        IntStream.range(0, 48).parallel().forEach { seed ->
            val r = Random(seed)
            val e = Engine(song(false)); e.transport(true)
            val buf = FloatArray(384)
            var mask = 0; var quiet = 0; var worst = 0; var tapeOff = 0; var tail = 0.0
            for (block in 0 until 250 * 11) {
                val held = block < 250 * 8
                if (held && block % 25 == 0) mask = if (r.nextInt(12) == 0) r.nextInt(65536) else mask xor (1 shl r.nextInt(16))
                if (!held) mask = 0
                tapeOff = if (mask and 1 != 0) 0 else tapeOff + 1
                e.setLiveFx(mask, false)
                e.renderOffline(buf, 192)
                if (buf.any { !it.isFinite() || abs(it) > 1f }) bad += "seed $seed block $block: broken sound"
                quiet = if (tapeOff > 125 && rms(buf) < 1e-4) quiet + 1 else 0
                worst = maxOf(worst, quiet)
                if (block >= 250 * 10) tail += rms(buf) / 250
            }
            if (worst > 125) bad += "seed $seed: silent for ${worst * 4} ms"
            if (tail < .08) bad += "seed $seed: the pattern does not come back, $tail"
        }
        check(bad.isEmpty()) { bad.take(8).joinToString() }
        log.appendLine("random presses ok")
    }

    /** On the steps the gestures are those of a track; the menu adds the chosen effect, keeps the others, and takes off only the chosen one. */
    private fun editing() {
        val scope = MainScope()
        val song = Song()
        val root = targetContext.cacheDir
        val state = AppState(Engine(song), song, ClipStore(File(root, "sum-clips")), ProjectStore(File(root, "sum-projects")), scope, Prefs(targetContext))
        val lane = song.fxSteps[0]
        fun tap(k: Int) = state.stepUp(k, state.stepDown(k), slid = false)
        fun slide(k: Int, vararg cellsUp: Float) {
            val before = state.stepDown(k)
            val mask = lane[k]
            val voice = state.stepVoice(k)
            for (up in cellsUp) state.stepDrag(k, mask, up, voice)
            state.stepUp(k, before, slid = true)
        }
        fun turn(k: Int, next: Boolean) { val before = state.stepDown(k); state.turnFx(k, next); state.stepUp(k, before, slid = true) }
        fun mask(vararg fx: Int) = fx.fold(0) { bits, it -> bits or (1 shl it) }
        state.toggleFxPanel(); state.toggleEdit()
        tap(0)
        check(lane[0] == 1) { "with nothing played, a tap puts the first effect" }
        tap(0)
        check(lane[0] == 0) { "a second tap takes it off" }
        state.toggleEdit()
        for (fx in listOf(9, 6)) { state.padDown(fx); state.padUp(fx) }
        state.toggleEdit()
        tap(5)
        check(lane[5] == 1 shl 6) { "a tap puts the last effect played" }
        for ((up, fx) in listOf(1f to 8, -.5f to 7, 9f to 15, -9f to 0)) {
            slide(5, up)
            check(lane[5] == 1 shl fx) { "sliding $up cells gives ${lane[5]}" }
        }
        slide(5, 1.5f); tap(6)
        check(lane[6] == 1 shl 3) { "the effect reached by sliding goes on the next step" }
        lane[7] = (1 shl 2) or (1 shl 3) or (1 shl 5)
        slide(7, .5f)
        check(lane[7] == (1 shl 3) or (1 shl 4) or (1 shl 5)) { "sliding passes over the other effects and keeps them: ${lane[7]}" }
        check(state.fxBeat(7) != null && state.fxBeat(5) == null) { "only the step in use beats, and only with several effects" }
        for (k in listOf(6, 7)) { val was = lane[k]; slide(k, 1f, .5f, 0f); check(lane[k] == was) { "a slide back to the start keeps step $k" } }
        lane[7] = mask(2, 5, 9)
        lane[8] = 1; state.stepDown(8)
        turn(7, next = true)
        check(state.stepVoice(7) == 5 && lane[7] == mask(2, 5, 9)) { "the first slide sideways picks the second effect" }
        slide(7, 1f)
        check(lane[7] == mask(2, 7, 9)) { "the picked effect is the one that changes: ${lane[7]}" }
        slide(7, .5f, 1f)
        check(lane[7] == mask(2, 9, 10) && state.stepVoice(7) == 10) { "and it stays picked past the others: ${lane[7]}" }
        turn(7, next = false); turn(7, next = false); check(state.stepVoice(7) == 2)
        turn(7, next = false); check(state.stepVoice(7) == 10 && lane[7] == mask(2, 9, 10)) { "before the first comes the last" }
        turn(8, next = false); check(lane[8] == 1 && state.stepVoice(8) == 0) { "a slide left on a single effect adds nothing" }
        turn(8, next = true); check(lane[8] == mask(0, 10) && state.stepVoice(8) == 10) { "a slide right adds the last effect used: ${lane[8]}" }
        turn(8, next = true); check(lane[8] == mask(0, 10, 11) && state.stepVoice(8) == 11) { "or the next free one: ${lane[8]}" }
        slide(8, -1f); check(lane[8] == mask(0, 8, 10) && state.stepVoice(8) == 8) { "and up or down changes the added one: ${lane[8]}" }
        turn(8, next = false); check(lane[8] == mask(0, 10) && state.stepVoice(8) == 10) { "a slide left takes it back, even changed: ${lane[8]}" }
        turn(8, next = false); check(lane[8] == 1 && state.stepVoice(8) == 0) { "then the one added before" }
        turn(8, next = false); check(lane[8] == 1) { "but not what was there" }
        lane[8] = mask(3, 6); state.stepDown(9); state.stepDown(8); lane[9] = 0
        repeat(5) { turn(8, next = false) }; check(lane[8] == mask(3, 6)) { "with nothing added, a slide left only picks" }
        lane[8] = mask(3, 12); state.selectTrack(0); state.toggleFxPanel(); slide(9, 0f); tap(9)
        turn(8, next = true); check(state.stepVoice(8) == 12); turn(8, next = true)
        val more = lane[8]; check(more.countOneBits() == 3)
        slide(9, 0f); tap(9); repeat(4) { turn(8, next = false) }; check(lane[8] == more) { "after using another step what was added stays" }
        lane[8] = 1 shl 15; slide(8, 9f); turn(8, next = true)
        check(lane[8] == mask(0, 15) && state.stepVoice(8) == 0) { "after the sixteenth it starts again from the first" }
        lane[8] = 65535; state.stepDown(8); repeat(16) { turn(8, next = true) }; check(lane[8] == 65535)
        lane[8] = 0
        tap(7)
        check(state.fxMenu == 7 && lane[7] == mask(2, 9, 10)) { "a tap on several opens them" }
        state.pressFxMenu(9); state.pressFxMenu(10); state.closeFxMenu()
        tap(7)
        check(state.fxMenu == null && lane[7] == 0 && song.steps.all { p -> p.all { t -> t.all { it == 0 } } }) { "a tap empties the step, and no track is touched" }
        lane.fill(0)
        state.openFxMenu(2)
        for (fx in listOf(Fx.LOWPASS, Fx.LOFI_ANALOG, Fx.LOOP)) state.pressFxMenu(fx)
        check(song.fxSteps[0][2] == (1 shl Fx.LOWPASS) or (1 shl Fx.LOFI_ANALOG) or (1 shl Fx.LOOP))
        state.pressFxMenu(Fx.LOOP)
        check(song.fxSteps[0][2] == (1 shl Fx.LOWPASS) or (1 shl Fx.LOFI_ANALOG))
        state.pressFxMenu(FX_MENU_CLEAR)
        check(state.fxMenu == 2 && song.fxSteps[0].all { it == 0 }) { "CLEAR empties the step and stays" }
        state.pressFxMenu(FX_MENU_OUT)
        check(state.fxMenu == null)
        for (part in listOf(3, FX_MENU_CLEAR)) state.pressFxMenu(part)
        check(song.fxSteps[0].all { it == 0 }) { "a closed step changes nothing" }
        val card = Rect(100f, 1000f, 740f, 1640f)
        val clear = Rect(80f, 1660f, 220f, 1700f)
        for (fx in 0 until 16) {
            val at = Offset(420f + (fx % 4 - 1.5f) * 160f, 1320f + (fx / 4 - 1.5f) * 160f)
            check(fxMenuHit(card, clear, at) == fx) { "effect ${fx + 1} is ${fxMenuHit(card, clear, at)}" }
        }
        check(fxMenuHit(card, clear, clear.center) == FX_MENU_CLEAR && fxMenuHit(card, null, clear.center) == FX_MENU_OUT)
        for (at in listOf(Offset(90f, 1320f), Offset(420f, 1680f), Offset(420f, 300f))) check(fxMenuHit(card, clear, at) == FX_MENU_OUT)
        // The same gestures on the steps of a track, drums and melodic.
        song.tracks[1].mode = MODE_KEYS
        for (track in 0..1) {
            state.selectTrack(track)
            val steps = song.steps[0][track]
            tap(3)
            val placed = steps[3]
            check(placed.countOneBits() == 1) { "a tap adds a step on track $track" }
            slide(3, 1f, .5f, 0f); check(steps[3] == placed) { "a slide back to the start keeps the step" }
            slide(3, .2f); check(steps[3] == placed) { "a slide too short to change the sound keeps the step" }
            slide(3, 0f); check(steps[3] == placed)
            slide(3, 1f); slide(3, -1f); check(steps[3].countOneBits() == 1)
            slide(4, 1f, 0f); check(steps[4].countOneBits() == 1) { "a slide from an empty step leaves its sound" }
            tap(3); tap(4)
            check(steps.all { it == 0 }) { "a tap removes the step" }
        }
        scope.cancel()
        // All sixteen written on every step.
        song(false).let { s -> s.fxSteps[0].fill(65535); check(play(emptyList(), 0, 2000, s).all { it.isFinite() && abs(it) <= 1f }) }
        log.appendLine("editing ok")
    }

    private class Look(val changed: Double, val stuckMs: Int, val images: List<IntArray>)

    private fun watch(song: Song, presses: List<Pair<Int, Int>>): Look {
        val e = Engine(song); val clock = VideoClock(); val r = VideoRenderer(96)
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888); val c = canvasFor(bmp)
        e.transport(true)
        val buf = FloatArray(320)
        var mask = 0; var last: IntArray? = null; var same = 0; var worst = 0; var moves = 0; val keep = mutableListOf<IntArray>()
        for (f in 0 until 30 * 7 / 2) {
            val ms = f * 1000 / 30
            for ((fx, at) in presses) if (at <= ms) mask = mask or (1 shl fx)
            e.setLiveFx(mask, false)
            repeat(10) { e.renderOffline(buf, 160) }
            clock.advance(1 / 30f, e.effectiveFxMask, song.bpm, true)
            r.draw(c, 96, 96, e, song, e.framesRendered, clock.frame, previewTrack = 0)
            val px = IntArray(96 * 96).also { bmp.getPixels(it, 0, 96, 0, 0, 96, 96) }
            if (ms >= 2000) {
                if (last != null && px.contentEquals(last)) { same++; worst = maxOf(worst, same) } else { same = 0; moves++ }
                keep += px
            }
            last = px
        }
        r.close()
        return Look(moves / 60.0, worst * 1000 / 30, keep)
    }

    private fun videoPairs() {
        val s = song(true)
        val single = Array(16) { watch(s, listOf(it to press)) }
        val bad = mutableListOf<String>()
        for (a in 0..15) for (b in 0..15) if (a != b) {
            val look = watch(s, listOf(a to press, b to press + 600))
            // Only TAPE STOP may stop the picture, as it does with the sound.
            if (a != Fx.TAPE_STOP && b != Fx.TAPE_STOP && look.stuckMs > 300) bad += "${a + 1} then ${b + 1}: still for ${look.stuckMs} ms"
            var pixels = 0; var changed = 0
            for (i in look.images.indices) for (p in look.images[i].indices step 3) { pixels++; if (look.images[i][p] != single[a].images[i][p]) changed++ }
            // FREEZE hides the clip, so a change of its speed cannot show.
            if (changed * 200 < pixels && !(a == Fx.FREEZE && b <= Fx.LOOP)) bad += "${a + 1} then ${b + 1}: changes $changed of $pixels"
        }
        check(bad.isEmpty()) { bad.joinToString() }
        log.appendLine("video pairs ok")
    }
}
