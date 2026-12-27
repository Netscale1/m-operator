package com.moperator.ui

import com.moperator.platform.currentTimeMillis
import com.moperator.platform.nanoTime
import com.moperator.gfx.Bitmap
import com.moperator.gfx.height
import com.moperator.gfx.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moperator.audio.AutoPatterns
import com.moperator.audio.Engine
import com.moperator.audio.KEY_NAMES
import com.moperator.audio.MODE_KEYS
import com.moperator.audio.MODE_SLICE
import com.moperator.audio.TRACKS
import com.moperator.audio.xyX
import com.moperator.audio.xyY
import com.moperator.audio.Song
import com.moperator.audio.xyPack
import com.moperator.export.Exporter
import com.moperator.export.Gallery
import com.moperator.export.SavedVideo
import com.moperator.media.Analyzer
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.DemoClip
import com.moperator.media.ProjectInfo
import com.moperator.media.ProjectStore
import com.moperator.media.Slice
import com.moperator.video.VideoClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.moperator.platform.File
import com.moperator.platform.Prefs
import kotlinx.coroutines.IO
import kotlin.math.PI
import kotlin.math.sin

/** Everything the UI shows and every gesture. Audio only sees Song edits and engine commands. */
@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
class AppState(
    val engine: Engine,
    val song: Song,
    private val store: ClipStore,
    private val projectStore: ProjectStore,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
) {
    var projectId by mutableStateOf(""); private set
    var projectName by mutableStateOf(""); private set
    /** The FILE screen, and the song selected in it. */
    var showFile by mutableStateOf(false); private set
    var fileSel by mutableStateOf(""); private set
    private val thumbCache = HashMap<String, Bitmap?>()
    val projects = mutableStateListOf<ProjectInfo>()
    private var demo: com.moperator.media.Clip? = null
    var ready by mutableStateOf(false)
    var track by mutableIntStateOf(0)
    /** Per track: the drum pad last played, and the melodic note last played. */
    val padSel = mutableStateListOf(0, 0, 0, 0)
    val noteSel = mutableStateListOf(12, 12, 12, 12)
    /** The effect last played, which EDIT puts on a step. */
    var fxSel = 0; private set
    /** Among the effects of the step last touched in EDIT, the one that slides change. */
    private var fxFocus = 0
    private var fxFocusStep = -1
    private var fxFocusSince = 0L
    var edit by mutableStateOf(false)
    var liveRec by mutableStateOf(false)
    private var recBeat = -1.0
    var recDotVisible by mutableStateOf(true); private set
    var fxPanel by mutableStateOf(false)
    var playing by mutableStateOf(false); private set
    var pattern by mutableIntStateOf(0); private set
    var step by mutableIntStateOf(-1); private set
    var version by mutableIntStateOf(0); private set
    var frame by mutableLongStateOf(0L); private set
    /** Changes when the video moves on, at most 60 times a second. */
    var videoTick by mutableIntStateOf(0); private set
    var chain by mutableStateOf(intArrayOf(0)); private set
    val editorStep get() = if (playing) step.coerceAtLeast(0) else 0
    val xyTrack get() = if (fxPanel) TRACKS else track

    var busy by mutableStateOf<String?>(null); private set
    val importing get() = busy != null && busy != "EXPORTING" && busy != "LOADING"
    var busyProgress by mutableFloatStateOf(0f); private set
    var showGuide by mutableStateOf(false)
    var showHelp by mutableStateOf(false)
    val anchors = androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>()
    var error by mutableStateOf<String?>(null)

    /** Pattern page modes: COPY waits for a destination, LINK collects a chain tap by tap. */
    var copyMode by mutableStateOf(false); private set
    var copySource by mutableIntStateOf(0); private set
    var linkPosition by mutableIntStateOf(0); private set
    var linkMode by mutableStateOf(false); private set
    private val linkList = mutableListOf<Int>()
    private var linkStarted = false
    /** A restored chain is visible even before the next LINK gesture starts. */
    val linkOrder: List<Int>
        get() = when {
            !linkMode -> emptyList()
            !playing && !linkStarted && linkList.size == 1 -> emptyList()
            else -> linkList.toList()
        }

    val heldPads = mutableStateListOf<Int>()
    private val heldPatterns = mutableStateListOf<Int>()
    val picks = mutableStateListOf<Int>()


    val selTrack get() = song.tracks[track]
    val emptyTrack get() = !fxPanel && selTrack.clip == null
    val videoTrack get() = if (fxPanel) engine.videoTrackFor() else track
    val melodic get() = selTrack.mode == MODE_KEYS
    val recording get() = playing && liveRec

    val videoClock = VideoClock()
    val pace = Pace()
    private var videoFrameNanos = nanoTime()
    private var tempoFrameNanos = nanoTime()
    var metronomeAngle by mutableFloatStateOf(0f); private set
    private var metronomeVelocity = 0f

    fun poll(nowNanos: Long) {
        pace.update(nowNanos, active = engine.playing || busy != null)
        val elapsed = (nowNanos - tempoFrameNanos).coerceAtLeast(0L)
        val dt = (elapsed / 1e9).toFloat()
        // The REC lamp follows the tempo from arming, independently of PLAY.
        if (liveRec && !edit) {
            recBeat = if (recBeat < 0.0) 0.0 else (recBeat + elapsed * song.bpm.toDouble() / 60e9) % 1.0
            recDotVisible = recBeat < .5
        }
        tempoFrameNanos = nowNanos
        if (engine.playing) {
            metronomeAngle = 25f * sin(engine.musicalPos * .25f * PI.toFloat())
        } else {
            val divisor = 1f + 50f * dt
            metronomeVelocity = (metronomeVelocity - metronomeAngle * 2500f * dt) / (divisor * divisor)
            metronomeAngle += metronomeVelocity * dt
        }
        // Keep colour updates at most 60 Hz on displays with a higher refresh rate.
        if (busy != "EXPORTING" && (nowNanos - videoFrameNanos >= 16_200_000L || nowNanos / 16_666_667L != videoFrameNanos / 16_666_667L)) {
            videoClock.advance(((nowNanos - videoFrameNanos) / 1e9).toFloat(), engine.effectiveFxMask,
                song.bpm.toFloat(), song.tracks[engine.videoTrackFor(track)].clip?.frames?.isNotEmpty() == true)
            videoFrameNanos = nowNanos
            videoTick++
        }
        frame = nowNanos
        val s = if (engine.playing) engine.uiStep else -1
        if (s != step) step = s
        val p = engine.currentPattern
        // A finger editing steps keeps its pattern on screen; the view catches up once it lifts.
        if (!copyMode && editHolds == 0 && p != pattern) pattern = p
        val position = if (engine.playing) engine.chainPos else 0
        if (linkPosition != position) linkPosition = position
    }

    fun bump() {
        version++
    }

    /** Fingers currently editing steps in EDIT. While any is down, the view stays on its pattern. */
    private var editHolds = 0

    fun holdPattern(held: Boolean) {
        editHolds = (editHolds + if (held) 1 else -1).coerceAtLeast(0)
    }


    private fun updateRecording() {
        engine.setLiveFx(engine.fxHeldMask, recording)
        engine.xyRecord = recording && engine.xyLive.any { it >= 0 }
    }

    fun setFx(n: Int) {
        engine.setLiveFx(if (n < 0) 0 else 1 shl n, recording)
    }

    private fun syncHeldFx() {
        val mask = heldPads.fold(0) { bits, pad -> bits or (1 shl pad) }
        engine.setLiveFx(mask, recording)
    }

    fun transport(on: Boolean) {
        if (!on && !edit) liveRec = false
        if (on && copyMode) {
            copyMode = false
            picks.clear()
        }
        playing = on
        engine.transport(on)
        updateRecording()
    }

    // ------------------------------------------------------------ projects

    /**
     * Earlier versions left the demo groove on tracks after a new sample was filmed onto them, so it
     * played on the user's own sample. Removes exactly those demo hits from every saved project, once.
     */
    private fun scrubDemoLeftovers() {
        if (prefs.getBoolean("demoScrub1", false)) return
        val ref = Song().apply { loadDemo(DemoClip.ID) }
        for (info in projectStore.list()) {
            val json = projectStore.load(info.id) ?: continue
            val sg = Song()
            if (!sg.load(json)) continue
            var changed = false
            for (t in 0 until 4) {
                if (sg.tracks[t].clipId == DemoClip.ID) continue
                for (p in 0 until 16) for (st in 0 until 16) {
                    val m = sg.steps[p][t][st] and ref.steps[p][t][st].inv()
                    if (m != sg.steps[p][t][st]) {
                        sg.steps[p][t][st] = m
                        changed = true
                    }
                }
            }
            if (changed) projectStore.save(info.id, info.name, sg.toJson())
        }
        prefs.putBoolean("demoScrub1", true)
    }

    /** Opens the last project, migrating the pre-projects song (or the demo) on first run. */
    fun boot(startOnFirstPattern: Boolean = false) {
        scope.launch {
            withContext(Dispatchers.IO) {
                scrubDemoLeftovers()
                demo = DemoClip.build()
                var id = prefs.getString("project", null)
                val json = id?.let { projectStore.load(it) }
                if (json == null || !song.load(json)) {
                    val legacy = prefs.getString("song3", null)
                    if (legacy == null || !song.load(legacy)) {
                        song.reset()
                        song.loadDemo(DemoClip.ID)
                    }
                    id = "p${currentTimeMillis()}"
                    projectStore.save(id, projectStore.freshName(), song.toJson())
                }
                projectId = id
                projectName = projectStore.nameOf(id)
                prefs.putString("project", id)
                loadClips()
            }
            resetUi(startOnFirstPattern)
            ready = true
        }
    }

    private fun loadClips() {
        for (t in song.tracks) {
            val id = t.clipId ?: continue
            t.clip = if (id == DemoClip.ID) demo else store.load(id)
            if (t.clip == null) t.clipId = null
        }
    }

    // The transport can start on pattern 1 while the project keeps its complete arrangement.
    var sequenceSuspended by mutableStateOf(false)
        private set

    private fun resetUi(startOnFirstPattern: Boolean = false) {
        releaseTouches()
        track = 0
        edit = false
        liveRec = false
        fxPanel = false
        copyMode = false
        val suspended = prefs.getBoolean("firstPattern.$projectId", false)
        sequenceSuspended = (startOnFirstPattern || suspended) &&
            (song.chain.size > 1 || song.chain[0] != 0)
        linkMode = song.chain.size > 1 && (startOnFirstPattern || !suspended)
        linkList.clear()
        if (!sequenceSuspended) linkList.addAll(song.chain.toList())
        linkStarted = false
        heldPatterns.clear()
        picks.clear()
        for (t in 0 until 4) {
            padSel[t] = song.tracks[t].clip?.firstSlice() ?: 0
            noteSel[t] = 12
        }
        fxSel = 0
        activateChain(if (sequenceSuspended) intArrayOf(0) else song.chain)
        bump()
    }

    fun saveProject() {
        // switchTo already saved the previous song. Until resetUi, its UI can still
        // be visible even though the I/O thread has loaded a different project.
        if (projectId.isEmpty() || busy == "LOADING") return
        engine.flushRecordedFx()
        projectStore.save(projectId, projectName, song.toJson())
        // LOAD remembers the transport choice without shortening the stored sequence.
        val key = "firstPattern.$projectId"
        if (prefs.getBoolean(key, false) != sequenceSuspended) {
            prefs.putBoolean(key, sequenceSuspended)
        }
    }

    fun refreshProjects() {
        saveProject()
        projects.clear()
        projects.addAll(projectStore.list())
    }

    /** The SAMPLE screen: film or load a video for the selected track. */
    var showSample by mutableStateOf(false)

    fun openSample() {
        releaseTouches()
        edit = false
        liveRec = false
        transport(false)
        showSample = true
    }

    /** SAMPLE's AUTO / MAN switch: generate patterns automatically, or preserve existing steps. */
    enum class AutoMode(val label: String) { MAN("MAN"), AUTO1("AUTO 1"), AUTO2("AUTO 2") }
    var autoMode by mutableStateOf(AutoMode.entries.firstOrNull { it.name == prefs.getString("autoMode", null) }
        ?: if (prefs.getBoolean("autoSlice", true)) AutoMode.AUTO1 else AutoMode.MAN); private set
    val autoGenerate get() = autoMode != AutoMode.MAN

    fun toggleAutoGenerate() {
        autoMode = AutoMode.entries[(autoMode.ordinal + 1) % AutoMode.entries.size]
        prefs.putString("autoMode", autoMode.name)
        prefs.putBoolean("autoSlice", autoGenerate)
    }

    /** Full-screen video preview: plays the song from the top; a tap ends it. */
    var preview by mutableStateOf(false); private set
    private var previewStarted = false

    fun openPreview() {
        val frame = song.tracks[videoTrack].clip?.frames?.firstOrNull() ?: return
        if (frame.width < 10 || frame.height < 10) return
        preview = true
        previewStarted = !playing
        liveRec = false
        transport(true)
    }

    fun closePreview() {
        preview = false
        if (previewStarted) transport(false)
    }

    fun openFile() {
        releaseTouches()
        edit = false
        liveRec = false
        transport(false)
        refreshProjects()
        fileSel = projectId
        showFile = true
    }

    fun closeFile() {
        showFile = false
    }

    fun renameProject(id: String, input: String): Boolean {
        val name = input.trim()
        val index = projects.indexOfFirst { it.id == id }
        if (index < 0 || name.isEmpty() || busy != null) return false
        val old = projects[index]
        if (name == old.name) return true
        val contents = if (id == projectId) song.toJson() else projectStore.load(id) ?: return false
        if (runCatching { projectStore.save(id, name, contents) }.isFailure) return false
        if (id == projectId) projectName = name
        projects[index] = ProjectInfo(id, name, old.modified, old.tracks)
        return true
    }

    fun selectFile(id: String) {
        fileSel = id
    }

    /** A clip's picture for the file screen (null for the built-in kit or a missing clip). */
    fun clipThumb(id: String): Bitmap? =
        if (id == DemoClip.ID) null else thumbCache.getOrPut(id) { store.thumb(id) }

    /** COPY on the file screen: an independent song and editable sample set. */
    fun copyProject() {
        if (busy != null) return
        saveProject()
        val json = projectStore.load(fileSel) ?: return
        val id = "p${currentTimeMillis()}"
        val loaded = song.tracks.mapNotNull { it.clip }.associateBy { it.id }

        val base = projectStore.nameOf(fileSel).replace(Regex(" \\d+$"), "")
        val used = projects.map { it.name }.toSet()
        var n = 1
        while ("$base $n" in used) n++
        busy = "COPYING"
        scope.launch {
            val copied = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    // Keep pruning from deleting new clips before the project references them.
                    store.locked {
                        val duplicate = Song()
                        check(duplicate.load(json)) { "Could not read project" }
                        val ids = duplicate.tracks.mapNotNull { it.clipId }.distinct()
                            .associateWith { source ->
                                val destination = "c${kotlin.uuid.Uuid.random()}"
                                copied.add(destination)
                                if (source == DemoClip.ID) {
                                    val clip = checkNotNull(demo)
                                    store.save(Clip(destination, clip.name, clip.pcm, clip.frames, clip.fps,
                                        clip.slices.toList(), clip.analysis, clip.waveform, clip.playableFrames, clip.videoAudio))
                                } else {
                                    loaded[source]?.let { store.saveMeta(it) }
                                    store.copy(source, destination)
                                }
                                destination
                            }
                        for (t in duplicate.tracks) ids[t.clipId]?.let { t.clipId = it }
                        projectStore.save(id, "$base $n", duplicate.toJson())
                        copied.clear()
                    }
                }
                refreshProjects()
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { copied.forEach { store.delete(it) } }
                error = "Could not copy project (${e::class.simpleName})"
            } finally {
                busy = null
            }
        }
    }

    private fun switchTo(load: () -> Unit) {
        transport(false)
        saveProject()
        val previousId = projectId
        busy = "LOADING"
        busyProgress = 0.5f
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    pruneClips()
                    load()
                    autoPatterns.reset()
                    extendedAutoPatterns.reset()
                    loadClips()
                    prefs.putString("project", projectId)
                    projectStore.save(projectId, projectName, song.toJson())
                }
                resetUi()
                showFile = false
                bump()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // If the final save failed, the new song is already in memory.
                // Rebind the transport before the next autosave sees its project id.
                if (projectId != previousId) resetUi()
                error = "Could not load project (${e::class.simpleName})"
            } finally {
                busy = null
            }
        }
    }

    fun openProject(id: String) {
        if (id == projectId) {
            showFile = false
            return
        }
        switchTo {
            val json = checkNotNull(projectStore.load(id)) { "Project is missing" }
            // A failed parse must not replace the open song or overwrite the damaged file.
            check(Song().load(json)) { "Could not read project" }
            check(song.load(json))
            projectId = id
            projectName = projectStore.nameOf(id)
        }
    }

    fun newProject() = switchTo {
        song.reset()
        // Only FILE > NEW starts at 120 BPM. Keep the saved and demo tempos.
        song.bpm = 120f
        projectName = projectStore.freshName()
        projectId = "p${currentTimeMillis()}"
    }

    fun deleteProject(id: String) {
        if (id == projectId) return
        projectStore.delete(id)
        prefs.putString("firstPattern.$id", null)
        projects.removeAll { it.id == id }
        fileSel = ""
        scope.launch(Dispatchers.IO) { pruneClips() }
    }

    /** Deletes clips that no project uses any more. */
    private fun pruneClips() = store.locked {
        // An unreadable project may still own clips, so defer deletion until it can be read.
        val keep = projectStore.clipsInUse()?.toMutableSet() ?: return@locked
        song.tracks.mapNotNullTo(keep) { it.clipId }
        store.prune(keep)
    }

    // ------------------------------------------------------------ top bar

    fun togglePlay() {
        transport(!playing)
    }

    fun toggleEdit() {
        releaseTouches()
        edit = !edit
        liveRec = edit
    }

    /** REC arms live recording, playing or not: hits land in the pattern while it plays. */
    fun recButton() {
        liveRec = !liveRec
        recBeat = -1.0
        recDotVisible = true
        updateRecording()
    }

    fun selectTrack(t: Int) {
        releaseTouches()
        fxPanel = false
        track = t
        bump()
    }

    fun toggleFxPanel() {
        releaseTouches()
        fxPanel = true
    }

    /** The app is no longer on screen: stops playing and gives back the memory of the video. */
    fun leave() {
        releaseTouches()
        transport(false)
        com.moperator.media.FrameMemory.clear()
    }

    fun releaseTouches() {
        closeFxMenu()
        fxFocusStep = -1
        fxAdded.clear()
        if (!fxPanel) heldPads.forEach { engine.release(track, it) }
        heldPads.clear()
        setFx(-1)
        xyRelease()
    }

    fun toggleMode() {
        val tr = selTrack
        if (tr.mode == MODE_SLICE) {
            val clip = tr.clip
            tr.root = if (clip?.playableSlice(padSel[track]) != null) padSel[track] else clip?.firstSlice() ?: 0
            tr.mode = MODE_KEYS
            noteSel[track] = padSel[track] xor 12
        } else {
            tr.mode = MODE_SLICE
            padSel[track] = noteSel[track] xor 12
        }
        // Stored pad positions differ from ascending note order on the melodic keyboard.
        for (p in song.steps) for (st in 0 until 16) {
            val mask = p[track][st]
            var mapped = 0
            for (pad in 0 until 16) if (mask and (1 shl pad) != 0) mapped = mapped or (1 shl (pad xor 12))
            p[track][st] = mapped
        }
        bump()
    }

    // ------------------------------------------------------------ keypad

    /** The step whose effects are open for editing. */
    var fxMenu by mutableStateOf<Int?>(null); private set

    fun openFxMenu(k: Int) {
        fxAdded.clear()
        if (fxMenu == null) holdPattern(true)
        fxMenu = k
    }

    fun closeFxMenu() {
        if (fxMenu != null) holdPattern(false)
        fxMenu = null
    }

    fun pressFxMenu(part: Int) {
        val k = fxMenu ?: return
        when (part) {
            in 0..15 -> song.fxSteps[pattern].let { it[k] = it[k] xor (1 shl part) }
            FX_MENU_CLEAR -> song.fxSteps[pattern][k] = 0
            else -> return closeFxMenu()
        }
        bump()
    }

    /** SLICES in EDIT auditions the sample even though EDIT arms recording. */
    fun padDown(k: Int, audition: Boolean = false) {
        heldPads.add(k)
        val t = track
        when {
            fxPanel -> {
                fxSel = k
                if (liveRec && !playing) transport(true)
                syncHeldFx()
            }
            !melodic && selTrack.clip?.playableSlice(k) == null && (!edit || audition) -> {
                padSel[t] = k
            }
            liveRec && !audition -> {
                if (!playing) transport(true)
                if (melodic) noteSel[t] = k else padSel[t] = k
                engine.record(t, k)
            }
            else -> {
                if (melodic) noteSel[t] = k else padSel[t] = k
                engine.trigger(t, k)
            }
        }
        if ((!edit || audition) && !fxPanel) focusSlice()
        bump()
    }

    /** What EDIT writes: the steps of the FX track or of the selected one. */
    val stepLane: IntArray get() = if (fxPanel) song.fxSteps[pattern] else song.steps[pattern][track]

    /** An empty step is inserted on press; an existing step is removed only by a tap. */
    fun stepDown(k: Int): Int {
        val mask = stepLane[k]
        if (mask == 0) stepLane[k] = 1 shl if (fxPanel) fxSel else if (melodic) noteSel[track] else padSel[track]
        if (fxPanel) focusFx(k, stepVoice(k))
        bump()
        return mask
    }

    /** The sound or effect of step [k] that a slide changes: the first, or the one picked by [turnFx]. */
    fun stepVoice(k: Int): Int {
        val mask = stepLane[k]
        val picked = fxPanel && fxFocusStep == pattern * 16 + k && mask and (1 shl fxFocus) != 0
        return if (picked) fxFocus else mask.countTrailingZeroBits()
    }

    /** The effects added to the step in use by sliding, each with the one picked before it. */
    private val fxAdded = ArrayList<Pair<Int, Int>>()

    private fun focusFx(k: Int, fx: Int) {
        val at = pattern * 16 + k
        if (fxFocusStep != at) fxAdded.clear()
        if (fxFocusStep != at || fxFocus != fx) fxFocusSince = nanoTime()
        fxFocusStep = at
        fxFocus = fx
    }

    /**
     * Picks the [next] effect of step [k] or the one before. Past the last it adds one: the last effect used,
     * or the first free one after the picked, if the step has it already. The way back takes the added one off again.
     */
    fun turnFx(k: Int, next: Boolean): Boolean {
        val (on, free) = (0 until 16).partition { stepLane[k] and (1 shl it) != 0 }
        val voice = stepVoice(k)
        fxAdded.removeAll { it.first !in on }
        val added = fxAdded.lastOrNull()?.takeIf { it.first == voice && on.size > 1 }
        if (!fxPanel || on.isEmpty() || !next && on.size < 2) return false
        if (next && voice == on.last() && free.isNotEmpty()) {
            if (fxSel !in free) fxSel = free.firstOrNull { it > voice } ?: free.first()
            stepLane[k] = stepLane[k] or (1 shl fxSel)
            focusFx(k, fxSel)
            fxAdded += fxSel to voice
        } else if (!next && added != null) {
            fxAdded.removeAt(fxAdded.lastIndex)
            stepLane[k] = stepLane[k] and (1 shl voice).inv()
            focusFx(k, added.second.takeIf { it in on } ?: on.first { it != voice })
        } else focusFx(k, on[(on.indexOf(voice) + if (next) 1 else on.size - 1) % on.size])
        bump()
        return true
    }

    /** How far the picked effect of step [k] is through its beat, from 1 to 0 and back, or null when there is nothing to pick. */
    fun fxBeat(k: Int): Float? {
        if (fxFocusStep != pattern * 16 + k || song.fxSteps[pattern][k].countOneBits() < 2) return null
        return .5f + .5f * kotlin.math.cos((nanoTime() - fxFocusSince) / 1e9 * 2 * kotlin.math.PI / .9).toFloat()
    }

    fun stepDrag(k: Int, initialMask: Int, cellsUp: Float, initialSound: Int = initialMask.countTrailingZeroBits()) {
        if (fxPanel) {
            // The picked effect changes and passes over the others, which stay on the step.
            val others = initialMask and (1 shl initialSound).inv()
            val free = (0 until 16).filter { others and (1 shl it) == 0 }
            fxSel = free[kotlin.math.round(free.indexOf(initialSound) + 2f * cellsUp).toInt().coerceIn(free.indices)]
            stepLane[k] = others or (1 shl fxSel)
            fxAdded.lastOrNull()?.let { if (it.first == fxFocus) fxAdded[fxAdded.lastIndex] = fxSel to it.second }
            focusFx(k, fxSel)
            return bump()
        }
        val ordinal = if (melodic) initialSound xor 12 else initialSound
        val next = kotlin.math.round(ordinal + 2f * cellsUp).toInt().coerceIn(0, 15)
        val sound = if (melodic) next xor 12 else next
        // Preserve additional voices in older projects while replacing the edited voice.
        song.steps[pattern][track][k] = (initialMask and (1 shl initialSound).inv()) or (1 shl sound)
        if (melodic) noteSel[track] = sound else padSel[track] = sound
        bump()
    }

    /** A slide never clears a step, wherever it ends; a tap does, except on several effects, which it opens. */
    fun stepUp(k: Int, initialMask: Int, slid: Boolean) {
        if (initialMask != 0 && !slid) if (fxPanel && initialMask.countOneBits() > 1) openFxMenu(k) else stepLane[k] = 0
        bump()
    }

    fun xyEdit(step: Int, axis: Int, value: Float) {
        val lane = song.xySteps[pattern][xyTrack]
        val old = lane[step].takeIf { it >= 0 } ?: xyPack(.5f, .5f)
        lane[step] = if (axis == 0) xyPack(value, xyY(old)) else xyPack(xyX(old), value)
        bump()
    }

    fun padUp(k: Int) {
        if (!heldPads.remove(k)) return
        if (fxPanel) {
            syncHeldFx()
        } else {
            // The first drum and lowest key can gate a voice on its first use.
            val first = if (melodic) 12 else 0
            if (k == first) engine.release(track, k, firstUseOnly = true)
        }
    }

    /** XY pad: the selected track's pitch (x) and filter (y), both 0..1, y up. */
    fun xyTouch(x: Float, y: Float) {
        if (liveRec && !playing) transport(true)
        val v = xyPack(x, y)
        engine.xyLive[xyTrack] = v
        updateRecording()
    }

    fun xyRelease() {
        engine.xyLive.fill(-1)
        engine.xyRecord = false
    }

    // ------------------------------------------------------------ patterns

    fun releasePattern() {
        copyMode = false
        heldPatterns.clear()
        picks.clear()
    }

    fun patternDown(p: Int) {
        if (copyMode || linkMode) return
        if (heldPatterns.isEmpty()) picks.clear()
        heldPatterns.add(p)
        if (p !in picks) picks.add(p)
    }

    /** [cancelled] when the touch turned into a page swipe: that pattern is dropped from the pick. */
    fun patternUp(p: Int, cancelled: Boolean) {
        if (copyMode) {
            if (cancelled) return
            if (p != copySource && p !in picks) picks.add(p)
            bump()
            return
        }
        if (linkMode) {
            if (cancelled) return
            if (!linkStarted) linkList.clear()
            linkStarted = true
            if (linkList.size >= 128) return
            linkList += p
            applyChain(linkList.toIntArray())
            return
        }
        heldPatterns.remove(p)
        if (cancelled) picks.remove(p)
        if (heldPatterns.isEmpty() && picks.isNotEmpty()) applyChain(picks.toIntArray())
    }

    private fun applyChain(c: IntArray) {
        song.chain = c
        sequenceSuspended = false
        activateChain(c)
    }

    private fun activateChain(c: IntArray) {
        chain = c
        engine.setChain(c)
        if (!playing) pattern = c[0]
        bump()
    }

    fun toggleCopy() {
        if (copyMode) {
            for (target in picks) song.copyPattern(copySource, target)
            releasePattern()
            pattern = engine.currentPattern
        } else {
            // COPY stops LINK at its first entry and leaves the arrangement intact.
            copySource = chain.first()
            picks.clear()
            heldPatterns.clear()
            copyMode = true
            playing = false
            engine.transport(false)
            updateRecording()
            activateChain(chain)
            linkPosition = 0
        }
        bump()
    }

    fun toggleLink() {
        if (copyMode) releasePattern()
        linkMode = !linkMode
        heldPatterns.clear()
        if (!copyMode) picks.clear()
        if (linkMode) {
            linkList.clear()
            linkList.addAll(chain.toList())
            linkStarted = playing
        } else if (!sequenceSuspended) {
            applyChain(intArrayOf(engine.currentPattern))
        }
        bump()
    }

    // ------------------------------------------------------------ mixer / tempo

    fun setVolume(t: Int, v: Float) {
        song.tracks[t].volume = v.coerceIn(0f, 1f)
        bump()
    }

    fun toggleMute(t: Int) {
        song.tracks[t].mute = !song.tracks[t].mute
        bump()
    }

    fun nudgeBpm(d: Float) {
        song.bpm = (song.bpm + d).coerceIn(40f, 200f)
        bump()
    }

    fun nudgeSwing(d: Float) {
        song.swing = (song.swing + .5f + d).coerceIn(0f, 1f) - .5f
        bump()
    }

    fun nudgeFilter(d: Float) {
        song.videoFilter = (song.videoFilter + d).coerceIn(0f, 1f)
    }

    fun swingValue() = ((song.swing + .5f) * 100f).toInt() - 50

    fun beginKeyDrag() { keyDragStart = song.key; keyDrag = 0f }

    /** Accumulate normalized travel from each touch-down, including travel past C/B. */
    fun nudgeKey(d: Float) {
        keyDrag += d
        val key = (keyDragStart + keyDrag * 4f).coerceIn(0f, 11f).toInt()
        if (key == song.key) return
        song.key = key
        bump()
    }

    private var keyDrag = 0f
    private var keyDragStart = 0

    fun keyLabel() = KEY_NAMES[song.key]

    // ------------------------------------------------------------ slice editor

    private val sliceZooms = mutableStateListOf(1f, 1f, 1f, 1f)
    private val sliceCenters = mutableStateListOf(.5f, .5f, .5f, .5f)
    var sliceZoom: Float
        get() = sliceZooms[track]
        set(value) { sliceZooms[track] = value.coerceAtLeast(1f) }
    var sliceCenter: Float
        get() = sliceCenters[track]
        set(value) { sliceCenters[track] = value.coerceIn(0f, 1f) }

    private fun focusSlice() {
        val clip = selTrack.clip ?: return
        sliceCenter = (editSlice()?.start ?: 0).toFloat() / clip.pcm.size.coerceAtLeast(1)
    }

    /** The pad the slice editor works on: the last drum pad, or the melodic source slice. */
    val editPad get() = if (melodic) selTrack.root else padSel[track]

    fun editSlice(): Slice? = selTrack.clip?.slices?.getOrNull(editPad)

    /** Moves one edge of the edited slice; [which] 0 = start, 1 = end. */
    fun moveSliceEdge(which: Int, sample: Int) {
        val clip = selTrack.clip ?: return
        val s = editSlice() ?: return
        if (which == 0) s.start = sample.coerceIn(0, s.end)
        else s.end = sample.coerceIn(s.start, clip.pcm.size)
        refreshSlice(clip, s, commit = false)
        bump()
    }

    private fun refreshSlice(clip: Clip, slice: Slice, commit: Boolean) {
        if (slice.length <= 0) return
        when {
            clip.id == DemoClip.ID -> slice.category = DemoClip.categoryAt(slice)
            clip.analysis != null -> clip.analysis.update(clip.pcm, clip.slices, edited = slice)
            else -> {
                val fresh = Analyzer.classify(clip.pcm, slice.start, slice.end)
                slice.category = fresh.category
                if (slice.sound?.category != fresh.category) slice.sound = null
                // Keep the legacy pitch update on release, independent of the live icon.
                if (commit) slice.midi = fresh.midi
            }
        }
    }

    /** After a trim: re-listen to the slice (pictogram family, pitch) and save the slice table. */
    fun commitSlice(clip: com.moperator.media.Clip? = selTrack.clip, pad: Int = editPad) {
        if (clip == null) return
        val s = clip.slices.getOrNull(pad) ?: return
        refreshSlice(clip, s, commit = true)
        saveSlices(clip)
        bump()
    }

    private fun saveSlices(clip: com.moperator.media.Clip) {
        if (clip.id == DemoClip.ID) return
        scope.launch(Dispatchers.IO) { store.saveMeta(clip) }
    }

    internal var animateImport: ((AutoReveal) -> Job?)? = null
    internal var autoReveal by mutableStateOf<AutoReveal?>(null)
        private set

    /** Slices a recorded or imported video and loads it onto track [t]. */
    fun ingest(file: File, t: Int) {
        track = t
        busy = "LISTENING"
        busyProgress = 0f
        scope.launch {
            var imported: Clip? = null
            var animation: Job? = null
            var generated = false
            try {
                val id = "c${currentTimeMillis()}"
                val mode = autoMode
                val automatic = mode != AutoMode.MAN
                val result = withContext(Dispatchers.Default) {
                    Analyzer.prepareImport(file, id, "CLIP ${t + 1}", automatic) { p, label ->
                        ensureActive()
                        busyProgress = p
                        busy = label
                    }.also { imported = it.clip }
                }
                val clip = result.clip
                withContext(Dispatchers.IO) { store.save(clip) }
                val tr = song.tracks[t]
                // The demo groove belongs to the demo kit: it must not keep playing the new sample.
                if (tr.clipId == DemoClip.ID) for (p in 0 until 16) song.clearTrack(p, t)
                tr.clip = clip
                tr.clipId = id
                padSel[t] = clip.firstSlice()
                val tonal = result.preferKeys
                tr.mode = if (tonal) MODE_KEYS else MODE_SLICE
                tr.root = clip.slices.indexOfFirst { it?.pitched == true && it.length > 0 }.takeIf { it >= 0 } ?: clip.firstSlice()
                tr.tune = 0.5f
                if (automatic) {
                    busyProgress = 0.9f
                    busy = "GENERATING PATTERNS"
                    generatePatterns(t, clip, tonal, mode)
                    generated = true
                    animateImport?.let { play ->
                        val reveal = AutoReveal(t, clip, song.steps[0][t], tonal)
                        animation = play(reveal)
                        if (animation != null) autoReveal = reveal
                    }
                }
                withContext(Dispatchers.IO) { saveProject() }
                fxPanel = false
                // Saving and presentation overlap. Never start playback for a dismissed screen.
                animation?.join()
                if (!generated || (animateImport != null && animation?.isCancelled != true)) openPreview()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Could not read that video (${e::class.simpleName})"
            } finally {
                animation?.cancel()
                autoReveal = null
                (imported?.frames as? com.moperator.media.StoredFrames)?.discardTemporary()
                file.delete()
                busy = null
                bump()
            }
        }
    }

    private val autoPatterns = AutoPatterns()
    private val extendedAutoPatterns = AutoPatterns()

    private fun generatePatterns(t: Int, clip: com.moperator.media.Clip, melodic: Boolean, mode: AutoMode) {
        if (mode == AutoMode.AUTO2) extendedAutoPatterns.generateExtended(song, t, clip, melodic)
        else autoPatterns.generate(song, t, clip, melodic)
        applyChain(intArrayOf(0, 1, 2, 3))
        pattern = 0
    }

    private var exportJob: kotlinx.coroutines.Job? = null

    var toast by mutableStateOf<String?>(null); private set

    fun export(loops: Int = Exporter.defaultLoops(song.bpm, chain.size)) {
        if (exportJob?.isCompleted == false) return
        val firstTrack = videoTrack
        transport(false)
        busy = "EXPORTING"
        busyProgress = 0f
        exportJob = scope.launch {
            var saved: SavedVideo? = null
            var accepted = false
            try {
                val rendered = withContext(Dispatchers.Default) {
                    val offline = engine.prepareExport()
                    saved = Exporter.export(song, chain, loops, offline, videoClock, firstTrack) { busyProgress = it }
                    offline.finishExport()
                    offline
                }
                engine.acceptExport(rendered)
                accepted = true
                toast = "VIDEO CLIP SUCCESSFULLY\nSAVED TO PHOTOS AND FILES!"
                scope.launch { kotlinx.coroutines.delay(3500); toast = null }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Export failed (${e::class.simpleName}: ${e.message})"
            } finally {
                // Cancellation can arrive while withContext hands the finished URI back to the UI.
                if (!accepted) saved?.let { runCatching { Gallery.delete(it) } }
                busy = null
                videoFrameNanos = nanoTime()
                exportJob = null
            }
        }
    }

    /** ABORT on the export screen. */
    fun abortExport() {
        exportJob?.cancel()
    }
}
