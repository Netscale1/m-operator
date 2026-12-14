package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.Fx
import com.moperator.audio.MasterFx
import com.moperator.audio.SR
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.media.Slice
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Standalone instrumentation runner. Uses an in-memory song and an offline clock. */
class FxRecordingTest : Instrumentation() {
    private val results = StringBuilder()
    private var failures = 0

    private fun test(name: String, block: AppState.() -> Unit) {
        val scope = MainScope()
        try {
            val root = targetContext.cacheDir
            val song = Song().apply { bpm = 120f }
            val state = AppState(Engine(song), song, ClipStore(File(root, "fx-clips")),
                ProjectStore(File(root, "fx-projects")), scope, Prefs(targetContext))
            state.toggleFxPanel()
            state.block()
            results.appendLine("PASS $name")
        } catch (e: Exception) {
            failures++
            results.appendLine("FAIL $name $e")
        } finally {
            scope.cancel()
        }
    }

    private fun AppState.advance(frames: Int) = engine.renderOffline(FloatArray(frames * 2), frames)

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        test("first-step lowpass starts open even without an idle callback") {
            val tone = FloatArray(SR) { .03f * sin(2 * PI * 8000 * it / SR).toFloat() }
            song.tracks[0].clip = Clip("attack", "attack", tone, emptyList(), 30f,
                listOf(Slice(0, tone.size, Category.TONE, 60f)))
            song.set(0, 0, 0, 0, true)
            song.fxSteps[0][0] = 1 shl Fx.LOWPASS

            fun attackPower(idle: Boolean): Double {
                val player = Engine(song)
                val block = FloatArray(256)
                if (idle) player.renderOffline(block, 128)
                player.transport(true)
                var power = 0.0
                // The first 32 ms include the attack and the closing sweep.
                repeat(12) {
                    player.renderOffline(block, 128)
                    for (sample in block) power += sample * sample
                }
                return power
            }

            val play = attackPower(idle = true)
            val export = attackPower(idle = false)
            check(play > 1e-4 && export / play in 0.8..1.25) { "Play $play, export $export" }
        }
        test("analog noise follows short stereo blocks") {
            val bus = MasterFx()
            bus.engage(Fx.LOFI_ANALOG, 6000.0)
            val silence = FloatArray(32)
            val positions = DoubleArray(32)
            val output = FloatArray(64)
            val noise = FloatArray(2)
            var seed = 0
            fun draw(): Float {
                seed = seed * 1664525 + 1013904223
                return seed.toFloat() / 2147483648f
            }
            // Let the bypass fade finish. Silence isolates the noise from the delayed signal.
            repeat(32) {
                bus.processBlock(silence, positions, 32, output, 6000.0)
                repeat(2) { draw() }
                for (ch in 0..1) {
                    draw()
                    repeat(32) { noise[ch] = .9f * noise[ch] + draw() }
                }
            }
            for (count in listOf(32, 8, 24, 1, 31, 16, 7, 32)) {
                output.fill(Float.NaN)
                bus.processBlock(silence, positions, count, output, 6000.0)
                repeat(2) { draw() } // common and differential modulation
                for (ch in 0..1) {
                    draw() // colour
                    for (i in 0 until count) {
                        noise[ch] = .9f * noise[ch] + draw()
                        check(kotlin.math.abs(output[2 * i + ch] - .0003f * noise[ch]) < 1e-8f) {
                            "Analog noise mismatch at count=$count channel=$ch frame=$i"
                        }
                    }
                }
                check((2 * count until output.size).all { output[it].isNaN() })
            }
        }
        test("Freeze captures only Analog noise present during its analysis window") {
            val analog = 1 shl Fx.LOFI_ANALOG
            val freeze = 1 shl Fx.FREEZE
            // Feed silence so the only signal comes from Analog. Check energy on
            // both channels without assuming a particular random phase.
            fun checkCapture(first: Int, delayMs: Int, captured: Boolean) {
                val bus = MasterFx()
                val silence = FloatArray(32)
                val positions = DoubleArray(32)
                val output = FloatArray(64)
                val peaks = FloatArray(2)
                bus.engageMask(first, 6000.0)
                repeat(1500) { block ->
                    if (block * 32 == delayMs * 48) bus.engageMask(analog or freeze, 6000.0)
                    // Stop Analog at 500 ms. A recorded contribution must survive
                    // its bypass ramp, and a late contribution must stay silent.
                    if (block == 750) bus.engageMask(freeze, 6000.0)
                    bus.processBlock(silence, positions, 32, output, 6000.0)
                    if (block >= 1200) for (i in output.indices) {
                        val ch = i % 2
                        peaks[ch] = maxOf(peaks[ch], kotlin.math.abs(output[i]))
                    }
                }
                check(peaks.all { if (captured) it > 1e-6f else it == 0f }) {
                    "Unexpected capture first=$first delay=$delayMs peaks=${peaks.toList()}"
                }
            }
            checkCapture(freeze, 60, true)
            checkCapture(freeze, 180, false)
            checkCapture(analog, 180, true)
        }
        // A held Freeze crosses step 16 -> 1. A free step lets the next attack replace it.
        for (release in listOf(false, true)) test("Freeze across bar line, release=$release") {
            val first = 330
            val second = 494
            val tone = FloatArray(2 * SR) { i ->
                val hz = if (i < SR) first else second
                (.3 * sin(2 * PI * hz * i / SR)).toFloat()
            }
            song.tracks[0].clip = Clip("freeze", "freeze", tone, emptyList(), 30f,
                listOf(Slice(0, tone.size, Category.TONE, 60f)))
            song.steps[0][0][0] = 1
            val freeze = 1 shl Fx.FREEZE
            song.fxSteps[0].fill(freeze)
            song.fxSteps[0][9] = 0
            if (release) song.fxSteps[0][15] = 0

            val buffer = FloatArray(384)
            fun expectTone(ms: Int, expected: Int, blocks: Int = 25) {
                val start = ms * SR / 1000
                while (engine.framesRendered < start) engine.renderOffline(buffer, 192)
                val frames = blocks * 192
                val pcm = FloatArray(frames * 2)
                for (offset in pcm.indices step buffer.size) {
                    engine.renderOffline(buffer, 192)
                    buffer.copyInto(pcm, offset)
                }
                // Compare tone energy per channel without assuming fixed phase or gain.
                fun power(channel: Int, hz: Int): Double {
                    var re = 0.0
                    var im = 0.0
                    for (i in 0 until frames) {
                        val angle = 2 * PI * hz * i / SR
                        val x = pcm[2 * i + channel]
                        re += x * cos(angle)
                        im += x * sin(angle)
                    }
                    return (re * re + im * im) / (frames * frames)
                }
                val other = if (expected == first) second else first
                for (ch in 0..1) {
                    val signal = power(ch, expected)
                    check(signal > 1e-6 && signal > 10 * power(ch, other)) {
                        "Expected $expected Hz at $ms ms on channel $ch"
                    }
                }
            }
            engine.transport(true)
            repeat(3) { bar ->
                val start = bar * 2000
                val held = if (bar == 0 || release) first else second
                expectTone(start + 160, held)
                expectTone(start + 480, held)
                expectTone(start + 1048, held, blocks = 16)
                expectTone(start + 1560, second)
            }
        }
        // 6,000 stereo frames per step. Stay clear of floating-point ties at 3,600.
        for (frame in listOf(3504, 3696)) test("onset at $frame") {
            recButton()
            transport(true)
            advance(frame)
            padDown(0)
            advance(192)
            check(engine.effectiveFxMask == 1)
            padUp(0)
            advance(192)
            val target = if (frame < 3600) 0 else 1
            check(song.fxSteps[0].contentEquals(IntArray(16) { if (it == target) 1 else 0 }))
            check(engine.effectiveFxMask == if (target == 0) 1 else 0)
        }
        test("late hold, additional FX, existing automation") {
            song.fxSteps[0][1] = 4
            recButton()
            transport(true)
            advance(4704)
            padDown(0)
            advance(2400)
            padDown(6)
            advance(6000)
            padUp(0)
            advance(6000)
            padUp(6)
            advance(6000)
            check(song.fxSteps[0].take(5) == listOf(0, 69, 65, 64, 0))
            check(engine.fxHeldMask == 0 && engine.effectiveFxMask == 0)
        }
        test("last step wraps within pattern") {
            recButton()
            transport(true)
            advance(94800)
            padDown(11)
            advance(384)
            padUp(11)
            check(song.fxSteps[0].contentEquals(IntArray(16) { if (it == 0) 2048 else 0 }))
        }
        test("recording from stop") {
            recButton()
            padDown(6)
            advance(500)
            padUp(6)
            check(engine.playing && song.fxSteps[0][0] == 64)
        }
        test("no recording and cancel") {
            transport(true)
            advance(4500)
            padDown(0)
            padDown(6)
            advance(2400)
            check(engine.effectiveFxMask == 65)
            padUp(0)
            advance(240)
            check(engine.effectiveFxMask == 64)
            releaseTouches()
            advance(240)
            check(engine.playing && engine.effectiveFxMask == 0)
            check(song.fxSteps.all { lane -> lane.all { it == 0 } })
        }
        for ((start, end) in listOf(90 to 160, 285 to 335, 285 to 465,
            120 to 460, 300 to 343, 280 to 480)) {
            test("40 BPM, press from $start to $end ms") {
                song.bpm = 40f
                recButton()
                transport(true)
                advance(start * 48)
                padDown(0)
                advance((end - start) * 48)
                padUp(0)
                advance(192)
                val first = if (start < 225) 1 else 0
                val second = if (start >= 225 || end > 375) 1 else 0
                check(song.fxSteps[0].take(2) == listOf(first, second))
            }
        }
        for (hold in listOf(false, true)) test("pattern boundary, hold=$hold") {
            engine.setChain(intArrayOf(3, 5))
            recButton()
            transport(true)
            advance(94800)
            padDown(15)
            advance(192)
            if (!hold) padUp(15)
            advance(2400)
            if (hold) padUp(15)
            check(engine.currentPattern == 5)
            check(song.fxSteps[3][0] == 32768 && song.fxSteps[3][15] == 0)
            check(song.fxSteps[5][0] == if (hold) 32768 else 0)
        }
        test("swing does not retime the recording threshold") {
            song.swing = .4f
            recButton()
            transport(true)
            advance(4200)
            padDown(2)
            advance(384)
            padUp(2)
            check(song.fxSteps[0].take(2) == listOf(0, 4))
        }
        test("short taps between callbacks survive release") {
            recButton()
            transport(true)
            advance(960)
            repeat(16) {
                padDown(it)
                padUp(it)
            }
            advance(192)
            check(engine.fxHeldMask == 0 && song.fxSteps[0][0] == 65535)
            advance(6600)
            check(song.fxSteps[0][1] == 0 && engine.effectiveFxMask == 0)
        }
        test("arming REC during a hold waits for a new step") {
            transport(true)
            advance(960)
            padDown(5)
            advance(192)
            recButton()
            advance(192)
            check(song.fxSteps[0][0] == 0)
            advance(6000)
            padUp(5)
            check(song.fxSteps[0][1] == 32)
        }
        test("a released FX is not replayed after stop") {
            recButton()
            transport(true)
            advance(960)
            padDown(5)
            padUp(5)
            transport(false)
            engine.setChain(intArrayOf(2))
            transport(true)
            advance(192)
            check(engine.fxHeldMask == 0 && engine.effectiveFxMask == 0)
        }
        for (frame in listOf(19200, 22800)) test("STOP before next callback at $frame") {
            recButton()
            transport(true)
            advance(frame)
            padDown(6)
            padUp(6)
            transport(false)
            val index = if (frame == 19200) 3 else 4
            val expected = IntArray(16) { if (it == index) 64 else 0 }
            check(song.fxSteps[0].contentEquals(expected))
            val saved = song.toJson()
            val reload = Song()
            check(reload.load(saved))
            check(reload.fxSteps[0].contentEquals(expected))
            engine.setChain(intArrayOf(2))
            transport(true)
            advance(192)
            check(song.fxSteps[0].contentEquals(expected))
            check(song.fxSteps[2].all { it == 0 })
        }
        test("STOP before the first block") {
            engine.setChain(intArrayOf(4))
            recButton()
            padDown(3)
            padUp(3)
            transport(false)
            check(song.fxSteps[4][0] == 8)
            engine.setChain(intArrayOf(6))
            recButton()
            padDown(0)
            padUp(0)
            advance(192)
            check(song.fxSteps[6][0] == 1 && song.fxSteps[4][0] == 8)
        }
        finish(if (failures == 0) -1 else 0, Bundle().apply { putString("stream", results.toString()) })
    }
}
