package com.moperator

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.compose.setContent
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import com.moperator.ui.FxPage
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File

/** Standalone instrumentation runner for an isolated test application ID. */
class FxPadContactTest : Instrumentation() {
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
            val state = AppState(engine, song, ClipStore(File(root, "pad-clips")),
                ProjectStore(File(root, "pad-projects")), scope, Prefs(targetContext))
            runOnMainSync {
                state.toggleFxPanel()
                activity.setContent { FxPage(state) }
            }
            waitForIdleSync()
            val window = activity.window.decorView
            val w = window.width / 4f
            val h = window.height / 4f
            check(w > 0 && h > 0)
            var start = 0L
            fun send(action: Int, vararg contacts: Pair<Int, Int>) {
                val now = SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) start = now
                val props = Array(contacts.size) { i -> MotionEvent.PointerProperties().apply {
                    id = contacts[i].first
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(contacts.size) { i -> MotionEvent.PointerCoords().apply {
                    val (id, pad) = contacts[i]
                    x = (pad % 4 + if (id == 0) .3f else .7f) * w
                    y = (pad / 4 + .5f) * h
                    pressure = 1f
                } }
                val event = MotionEvent.obtain(start, now, action, contacts.size, props, coords,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { sendPointerSync(event) } finally { event.recycle() }
                waitForIdleSync()
            }
            val add = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            var failures = 0
            for (pad in 0..15) for (other in listOf(pad, (pad + 1) % 16)) for (lift in 0..1) {
                val a = 0 to pad
                val b = 1 to other
                send(MotionEvent.ACTION_DOWN, a)
                check(engine.fxHeldMask == 1 shl pad)
                send(add, a, b)
                check(engine.fxHeldMask == ((1 shl pad) or (1 shl other)))
                send(MotionEvent.ACTION_POINTER_UP or (lift shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), a, b)
                val remaining = if (lift == 0) b else a
                val expected = if (pad == other) 0 else 1 shl remaining.second
                if (engine.fxHeldMask != expected) {
                    failures++
                    log.appendLine("pads=$pad,$other lift=$lift expected=$expected actual=${engine.fxHeldMask}")
                }
                send(MotionEvent.ACTION_UP, remaining)
                check(engine.fxHeldMask == 0)
            }
            log.appendLine("first release failures=$failures/64")
            check(failures == 0)
            runOnMainSync { activity.finish() }
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
