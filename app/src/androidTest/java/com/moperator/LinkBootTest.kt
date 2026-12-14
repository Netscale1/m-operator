package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File

class LinkBootTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val log = StringBuilder()
        val result = runCatching {
            check(targetContext.packageName == "com.moperator.roletest")
            val prefs = Prefs(targetContext)
            val root = File(targetContext.cacheDir, "boot-" + SystemClock.elapsedRealtimeNanos())
            val files = ProjectStore(File(root, "songs"))
            val clips = ClipStore(File(root, "clips"))
            val order = intArrayOf(2, 0, 3, 1, 11)
            val original = Song().apply {
                chain = order
                set(2, 0, 0, 4, true)
                fxSteps[3][2] = 9
                xySteps[1][2][0] = 21
            }.toJson()
            files.save("a", "Sequence", original)
            prefs.putString("project", "a")
            prefs.putBoolean("demoScrub1", true)
            val song = Song()
            val engine = Engine(song)
            val state = AppState(engine, song, clips, files, scope, prefs)
            fun waitFor(condition: () -> Boolean) {
                val deadline = SystemClock.uptimeMillis() + 15000
                while (true) {
                    var ok = false
                    runOnMainSync { ok = condition() }
                    if (ok) return
                    check(SystemClock.uptimeMillis() < deadline) { "State transition timed out" }
                    SystemClock.sleep(20)
                }
            }
            runOnMainSync { state.boot(startOnFirstPattern = true) }
            waitFor { state.ready }
            check(state.chain.contentEquals(intArrayOf(0))) { "Cold playback resumed saved LINK" }
            check(state.pattern == 0 && engine.currentPattern == 0)
            check(state.linkMode && state.linkOrder.isEmpty())
            state.saveProject()
            check(files.load("a") == original)
            log.appendLine("PASS initial pattern and intact sequence")
            fun requireOriginal() {
                state.saveProject()
                check(files.load("a") == original && song.chain.contentEquals(order))
            }
            fun onMain(block: () -> Unit) {
                var failure: Throwable? = null
                runOnMainSync { failure = runCatching(block).exceptionOrNull() }
                failure?.let { throw it }
            }
            onMain {
                state.transport(true)
                state.transport(false)
                state.toggleCopy()
                state.toggleCopy()
                state.patternDown(8)
                state.patternUp(8, true)
                state.toggleLink()
                state.toggleLink()
                check(state.canRestoreSequence && state.chain.contentEquals(intArrayOf(0)))
                state.openFile()
                state.closeFile()
                requireOriginal()
                state.openFile()
                state.copyProject()
            }
            waitFor { state.busy == null }
            val duplicate = files.list().single { it.id != "a" }.id
            check(files.load(duplicate) == original)
            onMain {
                state.selectFile(duplicate)
                state.restoreSequence()
                check(state.showFile && state.canRestoreSequence)
                state.openProject(duplicate)
                // Keep the main-thread completion pending after the I/O thread switches IDs.
                val deadline = SystemClock.uptimeMillis() + 2000
                while (state.projectId != duplicate && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(5)
                }
                check(state.projectId == duplicate && state.busy == "LOADING")
                state.saveProject()
                check(!prefs.getBoolean("firstPattern.$duplicate", false)) { "LOAD inherited suspension" }
            }
            waitFor { state.busy == null }
            check(state.projectId == duplicate && state.chain.contentEquals(order))
            check(!state.canRestoreSequence && state.linkOrder == order.toList())
            onMain { state.openProject("a") }
            waitFor { state.busy == null }
            onMain {
                check(state.projectId == "a" && !state.linkMode && state.canRestoreSequence)
                check(state.pattern == 0 && engine.currentPattern == 0)
                requireOriginal()
                state.openFile()
                state.restoreSequence()
                check(!state.showFile && !state.canRestoreSequence && state.linkMode)
                check(state.chain.contentEquals(order) && state.linkOrder == order.toList())
                check(state.pattern == 2 && engine.currentPattern == 2)
                requireOriginal()
                state.openProject(duplicate)
            }
            waitFor { state.busy == null }
            onMain { state.openProject("a") }
            waitFor { state.busy == null }
            check(state.chain.contentEquals(order) && !state.canRestoreSequence)
            log.appendLine("PASS COPY, LOAD, RESTORE LINK, cancelled touches and autosave")
            onMain { state.newProject() }
            waitFor { state.busy == null }
            val fresh = state.projectId
            check(fresh != "a" && song.bpm == 120f)
            onMain { state.openProject("a") }
            waitFor { state.busy == null }
            check(state.projectId == "a" && song.bpm == 110f)
            val stored = Song()
            check(stored.load(checkNotNull(files.load(fresh))))
            check(stored.bpm == 120f)
            log.appendLine("PASS NEW at 120 BPM and reopen at saved 110 BPM")

            for (saved in listOf(intArrayOf(2), intArrayOf(0), IntArray(128) { (it * 5) % 16 })) {
                val testId = "sequence-" + saved.size + "-" + saved.first()
                val json = Song().apply { chain = saved }.toJson()
                files.save(testId, "Test", json)
                prefs.putString("project", testId)
                val model = Song()
                val player = Engine(model)
                val fresh = AppState(player, model, clips, files, scope, prefs)
                onMain { fresh.boot(startOnFirstPattern = true) }
                waitFor { fresh.ready }
                onMain {
                    check(fresh.pattern == 0 && fresh.chain.contentEquals(intArrayOf(0)))
                    check(fresh.canRestoreSequence == !saved.contentEquals(intArrayOf(0)))
                    fresh.openFile()
                    check(files.load(testId) == json)
                    fresh.restoreSequence()
                    check(fresh.chain.contentEquals(saved) && player.currentPattern == saved.first())
                    fresh.closeFile()
                }
            }
            log.appendLine("PASS single pattern, default and repeated 128-entry LINK")
            prefs.putString("project", "a")
            val nextSong = Song()
            val next = AppState(Engine(nextSong), nextSong, clips, files, scope, prefs)
            onMain { next.boot(startOnFirstPattern = true) }
            waitFor { next.ready }
            onMain {
                check(next.canRestoreSequence && next.linkOrder.isEmpty())
                for (p in listOf(1, 1, 4)) {
                    next.patternDown(p)
                    next.patternUp(p, false)
                }
                check(!next.canRestoreSequence && next.chain.contentEquals(intArrayOf(1, 1, 4)))
                next.saveProject()
                val changed = Song()
                check(changed.load(checkNotNull(files.load("a"))))
                check(changed.chain.contentEquals(next.chain) && changed.has(2, 0, 0, 4))
                check(changed.fxSteps[3][2] == 9 && changed.xySteps[1][2][0] == 21)
            }
            log.appendLine("PASS deliberate replacement preserves notes, FX and XY")
            // Recreate the Android activity with the same process, then repeat after restoring.
            val appFiles = ProjectStore(File(targetContext.filesDir, "projects"))
            val project = "p" + System.currentTimeMillis()
            appFiles.save(project, "Recreation", original)
            prefs.putString("project", project)
            val intent = android.content.Intent(targetContext, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = startActivitySync(intent) as MainActivity
            val field = MainActivity::class.java.getDeclaredField("state").apply { isAccessible = true }
            fun ui(a: MainActivity) = field.get(a) as AppState
            fun recreate(a: MainActivity): MainActivity {
                val monitor = addMonitor(MainActivity::class.java.name, null, false)
                onMain { a.recreate() }
                val nextActivity = waitForMonitorWithTimeout(monitor, 5000) as MainActivity
                check(nextActivity !== a)
                waitFor { ui(nextActivity).ready }
                return nextActivity
            }
            waitFor { ui(activity).ready }
            check(ui(activity).canRestoreSequence && ui(activity).linkMode)
            val second = recreate(activity)
            onMain {
                val s = ui(second)
                check(s.linkMode && s.linkOrder.isEmpty() && s.canRestoreSequence && s.pattern == 0)
                s.openFile()
                s.restoreSequence()
            }
            val third = recreate(second)
            onMain {
                check(!ui(third).canRestoreSequence && ui(third).chain.contentEquals(order))
                third.finish()
            }
            log.appendLine("PASS recreation with suspended and restored LINK")
            // onPause saves before onStop. Do not lose a tap waiting for the next audio callback.
            val pendingSong = Song().apply { bpm = 120f }
            files.save("pending", "Pending", pendingSong.toJson())
            prefs.putString("project", "pending")
            val pending = AppState(Engine(pendingSong), pendingSong, clips, files, scope, prefs)
            onMain { pending.boot() }
            waitFor { pending.ready }
            onMain {
                pending.toggleFxPanel()
                pending.recButton()
                pending.transport(true)
                pending.engine.renderOffline(FloatArray(38400), 19200)
                pending.padDown(6)
                pending.padUp(6)
                pending.saveProject()
                check(pending.playing)
                pending.transport(false)
            }
            val savedTap = Song().apply { check(load(checkNotNull(files.load("pending")))) }
            val tapOk = savedTap.fxSteps[0][3] == 64
            log.appendLine("Pending FX saved before STOP = $tapOk")

            // An unwritable temporary file makes the final save fail after the new song loaded.
            files.save("retry", "Retry", original)
            prefs.putBoolean("firstPattern.retry", true)
            val blocked = File(root, "songs/retry.tmp")
            check(blocked.mkdir())
            try {
                onMain { pending.openProject("retry") }
                waitFor { pending.busy == null }
                check(pending.error != null && pendingSong.chain.contentEquals(order))
            } finally {
                check(blocked.delete())
            }
            onMain { pending.saveProject() }
            val prefOk = prefs.getBoolean("firstPattern.retry", false)
            log.appendLine("LINK survives a failed save on LOAD = $prefOk")
            check(tapOk && prefOk)
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
