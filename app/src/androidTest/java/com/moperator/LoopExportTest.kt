package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.export.Gallery
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.platform.Assets
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import com.moperator.ui.loadCanvasFont
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import java.io.File

/** For the disposable emulator only. A successful export creates one test movie. */
class LoopExportTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val scope = MainScope()
        val log = StringBuilder()
        val result = runCatching {
            check(targetContext.packageName == "com.moperator.roletest")
            check(android.os.Build.MODEL.contains("sdk_gphone"))
            val root = File(targetContext.cacheDir, "loop-" + SystemClock.elapsedRealtimeNanos())
            val song = Song().apply { bpm = 120f }
            val engine = Engine(song)
            val state = AppState(engine, song, ClipStore(File(root, "clips")),
                ProjectStore(File(root, "songs")), scope, Prefs(targetContext))
            runOnMainSync {
                Assets.manager = targetContext.assets
                Gallery.context = targetContext.applicationContext
                loadCanvasFont()
            }
            val data = FloatArray(960)
            fun render(blocks: Int) = repeat(blocks) { engine.renderOffline(data, 480) }
            fun export(loops: Int) {
                val deadline = SystemClock.uptimeMillis() + 30000
                runOnMainSync { state.export(loops) }
                do {
                    SystemClock.sleep(25)
                    var done = false
                    runOnMainSync { done = state.busy == null }
                    check(SystemClock.uptimeMillis() < deadline) { "Export timed out" }
                } while (!done)
                runOnMainSync {
                    if (loops == 0) {
                        check(state.error != null)
                        state.error = null
                    } else check(state.toast != null) { "Export failed: ${state.error}" }
                }
            }

            // 6,000 samples per step. Stop during the second step of the phrase.
            for (loops in listOf(-1, 0, 1)) {
                song.fxSteps[0].fill(0)
                song.fxSteps[0].fill(8, 1, 8)
                engine.transport(true)
                render(22)
                engine.transport(false)
                render(2)
                if (loops >= 0) export(loops)
                song.fxSteps[0][0] = 8
                engine.transport(true)
                render(6)
                val origin = engine.videoStepPosition.toInt()
                log.appendLine("loops=$loops first fragment=$origin")
                check(origin == if (loops == 1) 0 else 1)
                render(110)
                engine.transport(false)
                render(2)
            }
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
