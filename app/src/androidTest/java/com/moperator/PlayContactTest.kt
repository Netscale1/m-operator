package com.moperator

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.geometry.Offset
import androidx.activity.compose.setContent
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import com.moperator.ui.MainScreen
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File

/** Standalone runner. Exercise the real transport control with an isolated song. */
class PlayContactTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val scope = MainScope()
        val log = StringBuilder()
        val result = runCatching {
            check(targetContext.packageName != "com.moperator") { "Use a separate test application ID" }
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val song = Song()
            val engine = Engine(song)
            val root = targetContext.cacheDir
            val state = AppState(engine, song, ClipStore(File(root, "play-clips")),
                ProjectStore(File(root, "play-projects")), scope, Prefs(targetContext))
            runOnMainSync {
                state.toggleFxPanel()
                activity.setContent { MainScreen(state) }
            }
            val deadline = SystemClock.uptimeMillis() + 5000
            var point: Offset? = null
            while (point == null && SystemClock.uptimeMillis() < deadline) {
                runOnMainSync { point = state.anchors["play"]?.center }
                if (point == null) SystemClock.sleep(20)
            }
            val initial = point
            var same = 0
            while (same < 5 && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(40)
                runOnMainSync {
                    val current = state.anchors["play"]?.center
                    same = if (activity.hasWindowFocus() && current == point && current != null) same + 1 else 0
                    point = current
                }
            }
            log.appendLine("initial=$initial ready=$point stable=$same")
            check(same == 5)
            val play = checkNotNull(point) { "PLAY did not finish layout" }
            val lower = checkNotNull(state.anchors["lower"])
            val pad = Offset(lower.left + lower.width * .625f, lower.top + lower.height * .125f)
            val outside = Offset(play.x, play.y + activity.window.decorView.height / 3f)
            val button = 0 to play
            var start = 0L
            var count = 0
            fun dispatch(action: Int, expected: Boolean, vararg contacts: Pair<Int, Offset>) {
                val now = SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) start = now
                val props = Array(contacts.size) { i -> MotionEvent.PointerProperties().apply {
                    id = contacts[i].first
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(contacts.size) { i -> MotionEvent.PointerCoords().apply {
                    x = contacts[i].second.x
                    y = contacts[i].second.y
                    pressure = 1f
                } }
                val event = MotionEvent.obtain(start, now, action, contacts.size, props, coords,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try {
                    runOnMainSync { activity.dispatchTouchEvent(event) }
                } finally {
                    event.recycle()
                }
                check(state.playing == expected && engine.playing == expected) {
                    "Contact $count event $action expected $expected, UI ${state.playing}, engine ${engine.playing}"
                }
                count++
            }
            try {
                for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
                    for (drift in listOf(false, true)) {
                        for (expected in listOf(true, false)) {
                            dispatch(MotionEvent.ACTION_DOWN, expected, button)
                            if (drift) dispatch(MotionEvent.ACTION_MOVE, expected, 0 to outside)
                            dispatch(end, expected, if (drift) 0 to outside else button)
                            waitForIdleSync()
                            check(state.playing == expected && engine.playing == expected)
                        }
                    }
                }
                val add = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                for (lift in 0..1) {
                    val two = arrayOf(button, 1 to play)
                    dispatch(MotionEvent.ACTION_DOWN, true, button)
                    dispatch(add, true, *two)
                    dispatch(MotionEvent.ACTION_POINTER_UP or (lift shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), true, *two)
                    dispatch(MotionEvent.ACTION_UP, true, two[1 - lift])
                    dispatch(MotionEvent.ACTION_DOWN, false, button)
                    dispatch(MotionEvent.ACTION_UP, false, button)
                }
                for (record in listOf(false, true)) for (fxFirst in listOf(false, true)) {
                    if (record) runOnMainSync { state.recButton() }
                    val first = 0 to if (fxFirst) pad else play
                    val second = 1 to if (fxFirst) play else pad
                    val afterBoth = !(fxFirst && record)
                    dispatch(MotionEvent.ACTION_DOWN, !fxFirst || record, first)
                    dispatch(add, afterBoth, first, second)
                    check(engine.fxHeldMask == 4)
                    dispatch(MotionEvent.ACTION_POINTER_UP, afterBoth, first, second)
                    dispatch(MotionEvent.ACTION_UP, afterBoth, second)
                    check(engine.fxHeldMask == 0)
                    runOnMainSync { state.transport(false) }
                }
                // REC must already be armed when a different finger hits an FX.
                val rec = checkNotNull(state.anchors["rec"]).center
                for (recFirst in listOf(true, false)) for (lift in 0..1) {
                    val block = FloatArray(128)
                    engine.renderOffline(block, 64)
                    song.fxSteps[0].fill(0)
                    val first = 0 to if (recFirst) rec else pad
                    val second = 1 to if (recFirst) pad else rec
                    val touches = arrayOf(first, second)
                    dispatch(MotionEvent.ACTION_DOWN, false, first)
                    check(state.liveRec == recFirst) { "REC must switch on contact" }
                    dispatch(add, recFirst, *touches)
                    check(state.liveRec && state.recording == recFirst && engine.fxHeldMask == 4)
                    engine.renderOffline(block, 64)
                    check(song.fxSteps[0][0] == if (recFirst) 4 else 0)
                    check(song.fxSteps[0].drop(1).all { it == 0 })
                    dispatch(MotionEvent.ACTION_POINTER_UP or (lift shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                        recFirst, *touches)
                    check(state.liveRec && state.recording == recFirst)
                    dispatch(MotionEvent.ACTION_UP, recFirst, touches[1 - lift])
                    check(state.liveRec && engine.fxHeldMask == 0)
                    runOnMainSync { state.transport(false) }
                    check(!state.liveRec)
                }
                for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
                    for (expected in listOf(true, false)) {
                        dispatch(MotionEvent.ACTION_DOWN, false, 0 to rec)
                        check(state.liveRec == expected)
                        dispatch(MotionEvent.ACTION_MOVE, false, 0 to outside)
                        dispatch(end, false, 0 to outside)
                        check(state.liveRec == expected)
                    }
                }
                // A pad hit while disarming must not start a new take.
                runOnMainSync { state.recButton() }
                dispatch(MotionEvent.ACTION_DOWN, false, 0 to rec)
                check(!state.liveRec)
                dispatch(add, false, 0 to rec, 1 to pad)
                dispatch(MotionEvent.ACTION_POINTER_UP, false, 0 to rec, 1 to pad)
                dispatch(MotionEvent.ACTION_UP, false, 1 to pad)
                check(!state.liveRec && engine.fxHeldMask == 0)
                runOnMainSync {
                    val previousTempo = song.bpm
                    song.bpm = 40f
                    state.recButton()
                    val startNanos = SystemClock.elapsedRealtimeNanos()
                    fun dot(ms: Long, visible: Boolean) {
                        state.poll(startNanos + ms * 1_000_000L)
                        check(state.recDotVisible == visible) { "REC lamp at $ms ms" }
                    }
                    dot(0, true)
                    dot(375, true)
                    state.transport(true)
                    dot(749, true)
                    dot(751, false)
                    dot(1125, false)
                    song.bpm = 120f
                    dot(1249, false)
                    dot(1251, true)
                    dot(1510, false)
                    state.transport(false)
                    state.recButton()
                    dot(1520, true)
                    dot(1769, true)
                    dot(1771, false)
                    state.transport(false)
                    song.bpm = previousTempo
                }
                // Each new contact on REC toggles exactly once, in either lift order.
                for (lift in 0..1) {
                    val left = 0 to (rec - Offset(10f, 0f))
                    val right = 1 to (rec + Offset(10f, 0f))
                    dispatch(MotionEvent.ACTION_DOWN, false, left)
                    check(state.liveRec)
                    dispatch(add, false, left, right)
                    check(!state.liveRec) { "Second REC contact must disarm" }
                    dispatch(MotionEvent.ACTION_POINTER_UP or (lift shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                        false, left, right)
                    dispatch(MotionEvent.ACTION_UP, false, if (lift == 0) right else left)
                    check(!state.liveRec)
                    dispatch(MotionEvent.ACTION_DOWN, false, 0 to pad)
                    dispatch(MotionEvent.ACTION_UP, false, 0 to pad)
                    check(!state.liveRec && engine.fxHeldMask == 0)
                }
                log.appendLine("Play contact checks passed=$count")
                val automation = uiAutomation
                fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (node.packageName == targetContext.packageName && node.contentDescription == label) return node
                    for (i in 0 until node.childCount) find(node.getChild(i), label)?.let { return it }
                    return null
                }
                fun buttonFor(label: String): AccessibilityNodeInfo {
                    val timeout = SystemClock.uptimeMillis() + 5000
                    do {
                        find(automation.rootInActiveWindow, label)?.let { return it }
                        SystemClock.sleep(40)
                    } while (SystemClock.uptimeMillis() < timeout)
                    error("Missing accessibility node $label")
                }
                for (label in listOf("PLAY", "STOP")) {
                    val node = buttonFor(label)
                    check(node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    val expected = label == "PLAY"
                    buttonFor(if (expected) "STOP" else "PLAY")
                    check(state.playing == expected && engine.playing == expected)
                    log.appendLine("Accessibility $label passed")
                }
                val node = buttonFor("PLAY")
                check(node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) { "focus request" }
                waitForIdleSync()
                for (key in listOf(android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_DPAD_CENTER)) {
                    for (event in 0..1) runOnMainSync {
                        activity.dispatchKeyEvent(android.view.KeyEvent(event, key))
                    }
                    val on = key == android.view.KeyEvent.KEYCODE_ENTER
                    buttonFor(if (on) "STOP" else "PLAY")
                    check(state.playing == on && engine.playing == on)
                    log.appendLine("key $key passed")
                }
                // A second finger can play an effect before the selector is released.
                val fx = 0 to checkNotNull(state.anchors["fx"]).center
                val seventh = 1 to Offset(lower.left + lower.width * .625f, lower.top + lower.height * .375f)
                val mask = 1 shl 6
                fun selectDrums() {
                    runOnMainSync { state.selectTrack(0) }
                    buttonFor("KEYPAD")
                    check(!state.fxPanel)
                }
                for (lift in 0..1) {
                    selectDrums()
                    dispatch(MotionEvent.ACTION_DOWN, false, fx)
                    check(state.fxPanel) { "FX must open on contact" }
                    SystemClock.sleep(700)
                    dispatch(add, false, fx, seventh)
                    check(engine.fxHeldMask == mask)
                    dispatch(MotionEvent.ACTION_POINTER_UP or (lift shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                        false, fx, seventh)
                    check(state.fxPanel && engine.fxHeldMask == if (lift == 0) mask else 0)
                    dispatch(MotionEvent.ACTION_UP, false, if (lift == 0) seventh else fx)
                    check(state.fxPanel && engine.fxHeldMask == 0 && state.heldPads.isEmpty())
                }
                selectDrums()
                dispatch(MotionEvent.ACTION_DOWN, false, fx)
                SystemClock.sleep(700)
                dispatch(add, false, fx, seventh)
                check(engine.fxHeldMask == mask)
                dispatch(MotionEvent.ACTION_CANCEL, false, fx, seventh)
                check(state.fxPanel && engine.fxHeldMask == 0 && state.heldPads.isEmpty())
                dispatch(MotionEvent.ACTION_DOWN, false, 0 to seventh.second)
                check(engine.fxHeldMask == mask)
                dispatch(MotionEvent.ACTION_UP, false, 0 to seventh.second)
                check(engine.fxHeldMask == 0 && state.heldPads.isEmpty())

                for (key in listOf(null, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_DPAD_CENTER)) {
                    selectDrums()
                    val selector = buttonFor("Open FX")
                    check(selector.isClickable)
                    if (key == null) {
                        check(selector.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    } else {
                        check(selector.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
                        for (event in 0..1) runOnMainSync {
                            activity.dispatchKeyEvent(android.view.KeyEvent(event, key))
                        }
                    }
                    buttonFor("FX")
                    check(state.fxPanel && !state.playing && !engine.playing)
                }
                log.appendLine("FX selector contacts and accessibility passed")
            } finally {
                runOnMainSync { activity.finish() }
            }
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
