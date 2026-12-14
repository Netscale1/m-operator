package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.AudioFeatures
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.Slice
import com.moperator.media.SoundKind
import com.moperator.ui.Picto
import com.moperator.media.DemoClip
import com.moperator.media.ProjectStore
import com.moperator.platform.Prefs
import com.moperator.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File

class PatternInteractionTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val log = StringBuilder()
        val result = runCatching {
            val song = Song().apply { bpm = 120f }
            val engine = Engine(song)
            val root = targetContext.cacheDir
            val state = AppState(engine, song, ClipStore(File(root, "clips")),
                ProjectStore(File(root, "projects")), scope, Prefs(targetContext))
            fun tap(p: Int) {
                state.patternDown(p)
                state.patternUp(p, cancelled = false)
            }
            val pcm = FloatArray(384)
            fun render(blocks: Int) {
                repeat(blocks) { engine.renderOffline(pcm, 192) }
                state.poll(System.nanoTime())
            }

            tap(3)
            check(state.pattern == 3)
            state.toggleLink()
            check(state.linkOrder.isEmpty())
            state.toggleCopy()
            check(state.linkMode && state.linkOrder.isEmpty() && state.copySource == 3)
            state.toggleCopy()
            listOf(0, 6, 0).forEach { tap(it) }
            check(state.linkOrder == listOf(0, 6, 0))
            state.transport(true)
            render(3)
            for ((i, pattern) in listOf(0, 6, 0, 0, 6).withIndex()) {
                if (i > 0) render(500)
                check(state.linkPosition == i % 3 && state.pattern == pattern)
            }
            log.appendLine("PASS 1-7-1 including repeated 1 across wrap")

            song.set(0, 3, 5, 2, true)
            song.xySteps[0][4][3] = 123
            song.fxSteps[0][4] = 2
            song.videoSteps[0][5] = 3
            state.toggleCopy()
            render(2)
            check(!state.playing && state.copySource == 0 && state.pattern == 0)
            check(state.linkMode && state.linkOrder == listOf(0, 6, 0) && state.linkPosition == 0)
            val before = song.toJson()
            tap(1)
            tap(9)
            tap(0)
            state.patternUp(5, cancelled = true)
            check(song.toJson() == before)
            state.toggleCopy()
            for (p in listOf(1, 9)) {
                check(song.has(p, 3, 5, 2) && song.xySteps[p][4][3] == 123)
                check(song.fxSteps[p][4] == 2 && song.videoSteps[p][5] == 3)
            }
            check(!song.has(5, 3, 5, 2))
            check(song.chain.contentEquals(intArrayOf(0, 6, 0)))
            check(state.linkMode && state.linkOrder == listOf(0, 6, 0))
            tap(8)
            check(state.linkOrder == listOf(0, 6, 0, 8))
            log.appendLine("PASS COPY first LINK entry, preserved order, append, targets, cancelled touch and lanes")

            state.toggleLink()
            tap(0)
            state.toggleEdit()
            val clip = DemoClip.build()
            song.tracks[0].clip = clip
            val intact = song.toJson()
            state.padDown(3, audition = true)
            render(3)
            check(state.edit && state.editPad == 3 && !state.playing)
            check(pcm.any { it != 0f })
            state.padUp(3)
            check(state.heldPads.isEmpty() && song.toJson() == intact)
            state.transport(true)
            render(3)
            state.padDown(2, audition = true)
            render(2)
            state.padUp(2)
            check(state.playing && state.editPad == 2 && song.toJson() == intact)
            log.appendLine("PASS EDIT slice audition stopped and playing, audible and no sequence edit")

            state.transport(false)
            render(2)
            state.padSel[0] = 0
            fun icon() = Picto.iconFor(checkNotNull(state.editSlice()), 0, 0)
            val originalIcon = icon()
            state.moveSliceEdge(1, 52000)
            check(icon() != originalIcon && state.editSlice()?.category == Category.HIT)
            state.moveSliceEdge(1, 24000)
            check(icon() == originalIcon)

            val samples = FloatArray(96000) { if (it % 2 == 0) .5f else -.5f }
            val legacy = Slice(0, 12000, Category.LOW, Float.NaN).apply { sound = SoundKind.KICK }
            song.tracks[0].clip = Clip("old", "old", samples, emptyList(), 30f, listOf(legacy))
            val oldIcon = icon()
            state.moveSliceEdge(1, 16000)
            check(legacy.category == Category.HIGH && icon() != oldIcon)

            val analysis = AudioFeatures(100f, FloatArray(0), FloatArray(0), FloatArray(0)).apply {
                sounds = arrayOf(SoundKind.KICK, SoundKind.CLAP, SoundKind.BELL)
            }
            val first = Slice(0, 12000, Category.LOW, Float.NaN).apply { sound = SoundKind.KICK }
            val other = Slice(60000, 70000, Category.HIGH, Float.NaN).apply { sound = SoundKind.HIHAT }
            val imported = Clip("cuts", "cuts", samples, emptyList(), 30f, listOf(first, other), analysis)
            song.tracks[0].clip = imported
            val kick = icon()
            state.moveSliceEdge(1, 46000)
            check(icon() == kick)
            state.moveSliceEdge(1, 48000)
            check(first.sound == SoundKind.CLAP && icon() != kick && other.sound == SoundKind.HIHAT)
            val store = ClipStore(File(root, "roundtrip"))
            store.save(imported)
            val reopened = checkNotNull(store.load(imported.id))
            check(reopened.slices[0]?.sound == SoundKind.CLAP && reopened.slices[1]?.sound == SoundKind.HIHAT)
            state.moveSliceEdge(1, 12000)
            check(icon() == kick)
            log.appendLine("PASS live category before release, demo, legacy, analysis, sibling and reopen")
            val sequence = song.toJson()
            state.moveSliceEdge(1, first.start)
            check(imported.playableSlice(0) == null && state.editSlice() === first)
            state.commitSlice()
            state.padDown(0, audition = true)
            state.padUp(0)
            check(state.editPad == 0 && song.toJson() == sequence)
            store.saveMeta(imported)
            val folded = checkNotNull(store.load(imported.id))
            song.tracks[0].clip = folded
            check(folded.playableSlice(0) == null && state.editSlice()?.length == 0)
            val isolated = Engine(song)
            isolated.trigger(0, 0)
            isolated.renderOffline(pcm, 192)
            check(pcm.all { it == 0f })
            state.moveSliceEdge(1, 12000)
            check(folded.playableSlice(0)?.length == 12000 && icon() == kick)
            isolated.trigger(0, 0)
            isolated.renderOffline(pcm, 192)
            check(pcm.any { it != 0f })
            store.saveMeta(folded)
            val restored = checkNotNull(store.load(imported.id))
            check(restored.playableSlice(0)?.length == 12000 && restored.playableSlice(1)?.sound == SoundKind.HIHAT)
            check(song.toJson() == sequence)
            log.appendLine("PASS collapse, silent audition, reopen, restore, sound and sequence")
        }
        scope.cancel()
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
