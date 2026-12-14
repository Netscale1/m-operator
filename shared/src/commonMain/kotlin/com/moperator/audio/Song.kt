package com.moperator.audio

import kotlin.concurrent.Volatile
import com.moperator.media.Clip
import com.moperator.json.JSONArray
import com.moperator.json.JSONObject
import kotlin.math.pow
import kotlin.math.floor
import kotlin.math.roundToInt

const val TRACKS = 4
const val MODE_SLICE = 0
const val MODE_KEYS = 1

/**
 * One octave of the melodic keypad, as two rows of four: a minor scale on LA (the key) with both the
 * natural and the raised seventh (SO and SI). The upper row holds the top half of the octave.
 */
private val SCALE = intArrayOf(7, 8, 10, 11, 0, 2, 3, 5)
private val SOLFEGE = arrayOf("MI", "FA", "SO", "SI", "LA", "TI", "DO", "RE")
val KEY_NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** One of the four sample tracks. [clip] is the loaded media; [clipId] is what gets persisted. */
class Track {
    @Volatile var clip: Clip? = null
    var clipId: String? = null
    @Volatile var mode = MODE_SLICE
    @Volatile var root = 0
    @Volatile var tune = 0.5f
    @Volatile var length = 1f

    @Volatile var volume = 0.49f
    @Volatile var mute = false

    fun tuneSemis() = ((tune - 0.5f) * 24f).roundToInt()
}

/**
 * 16 patterns × 4 tracks × 16 steps, each step a bitmask of the 16 pads, plus one punch-in effect lane
 * per pattern. Shared between the UI (writer) and the audio thread (reader).
 */
class Song {
    val steps = Array(16) { Array(TRACKS) { IntArray(16) } }
    val videoSteps = Array(16) { IntArray(16) { -1 } }
    /** Punch-in effects may overlap on the same step. Zero is bypass. */
    val fxSteps = Array(16) { IntArray(16) }
    /** XY automation: per pattern, track and step, a packed touch or -1. */
    val xySteps = Array(16) { Array(TRACKS + 1) { IntArray(16) { -1 } } }
    val tracks = Array(TRACKS) { Track() }

    // Experimental Android projects use a different fader taper. Keep the saved format
    // with the project so switching songs cannot change the level of a previous mix.
    @Volatile internal var quadraticFaders = false
        private set

    @Volatile var bpm = 110f
    @Volatile var swing = 0f
    @Volatile var volume = 0.85f
    @Volatile var key = 0
    var chain = intArrayOf(0)
    /** Video palette opacity, 0 = original colours, 1 = full dithered palette. */
    @Volatile var videoFilter = 1f

    fun has(p: Int, t: Int, st: Int, pad: Int) = (steps[p][t][st] and (1 shl pad)) != 0

    fun set(p: Int, t: Int, st: Int, pad: Int, on: Boolean) {
        steps[p][t][st] = if (on) steps[p][t][st] or (1 shl pad) else steps[p][t][st] and (1 shl pad).inv()
    }

    fun clearPad(p: Int, t: Int, pad: Int) {
        for (st in 0 until 16) set(p, t, st, pad, false)
    }

    fun clearTrack(p: Int, t: Int) {
        steps[p][t].fill(0)
        xySteps[p][t].fill(-1)
    }

    fun clearPattern(p: Int) {
        for (t in 0 until TRACKS) {
            steps[p][t].fill(0)
            xySteps[p][t].fill(-1)
        }
        xySteps[p][TRACKS].fill(-1)
        fxSteps[p].fill(0)
        videoSteps[p].fill(-1)
    }

    fun copyPattern(from: Int, to: Int) {
        if (from == to) return
        for (t in 0 until TRACKS) {
            steps[from][t].copyInto(steps[to][t])
            xySteps[from][t].copyInto(xySteps[to][t])
        }
        xySteps[from][TRACKS].copyInto(xySteps[to][TRACKS])
        fxSteps[from].copyInto(fxSteps[to])
        videoSteps[from].copyInto(videoSteps[to])
    }

    /**
     * Melodic pads hold two octaves of [SCALE]: the top two rows the upper one, the bottom two rows
     * the lower one.
     */
    fun keysOffset(pad: Int) = SCALE[pad % 8] + if (pad < 8) 0 else -12

    /** Solfège name of a melodic pad (LA is the key). */
    fun solfege(pad: Int) = SOLFEGE[pad % 8]

    fun isUpper(pad: Int) = pad < 8

    /** The keyboard straddles the tonic nearest the clip's weighted pitch centre. */
    fun keysMidi(pitchCenter: Float, pad: Int): Float {
        val ref = if (pitchCenter.isFinite()) pitchCenter else 60f + key
        val base = key + 12 * floor((ref - key) / 12f + .5f)
        return base + keysOffset(pad)
    }

    fun toJson(): String {
        val o = JSONObject()
        if (quadraticFaders) o.put("mixerVersion", 2)
        o.put("bpm", bpm.toDouble())
        o.put("swing", swing.toDouble())
        o.put("volume", volume.toDouble())
        o.put("key", key)
        o.put("chain", JSONArray(chain.toList()))
        o.put("vf", videoFilter.toDouble())
        o.put("steps", JSONArray(steps.flatMap { p -> p.flatMap { it.toList() } }))
        o.put("videoSteps", JSONArray(videoSteps.flatMap { it.toList() }))
        o.put("fx", JSONArray(fxSteps.flatMap { p -> p.map { if (it == 0) -1 else it.countTrailingZeroBits() } }))
        o.put("fxMasks", JSONArray(fxSteps.flatMap { it.toList() }))
        o.put("xy", JSONArray(xySteps.flatMap { p -> p.take(TRACKS).flatMap { it.toList() } }))
        o.put("masterXy", JSONArray(xySteps.flatMap { it[TRACKS].toList() }))
        o.put("tracks", JSONArray(tracks.map {
            JSONObject().apply {
                put("clip", it.clipId ?: "")
                put("mode", it.mode)
                put("root", it.root)
                put("tune", it.tune.toDouble())
                put("length", it.length.toDouble())
                put("volume", it.volume.toDouble())
                put("mute", it.mute)
            }
        }))
        return o.toString()
    }

    /** Back to an empty song with no samples. */
    fun reset() {
        quadraticFaders = false
        for (p in 0 until 16) clearPattern(p)
        for (t in tracks) {
            t.clip = null
            t.clipId = null
            t.mode = MODE_SLICE
            t.root = 0
            t.tune = 0.5f
            t.length = 1f
            t.volume = 0.49f
            t.mute = false
        }
        bpm = 110f
        swing = 0f
        volume = 0.85f
        key = 0
        chain = intArrayOf(0)
        videoFilter = 1f
    }

    fun load(json: String): Boolean = runCatching {
        val o = JSONObject(json)
        reset()
        quadraticFaders = o.optInt("mixerVersion") == 2
        val st = o.getJSONArray("steps")
        for (i in 0 until 16 * TRACKS * 16) steps[i / (TRACKS * 16)][(i / 16) % TRACKS][i % 16] = st.getInt(i)
        val fx = o.getJSONArray("fx")
        val masks = o.optJSONArray("fxMasks")
        for (i in 0 until 256) {
            fxSteps[i / 16][i % 16] = masks?.getInt(i)?.and(0xFFFF)
                ?: fx.getInt(i).let { if (it in 0..15) 1 shl it else 0 }
        }
        o.optJSONArray("xy")?.let { xy ->
            for (i in 0 until 16 * TRACKS * 16) xySteps[i / (TRACKS * 16)][(i / 16) % TRACKS][i % 16] = xy.getInt(i)
        }
        o.optJSONArray("masterXy")?.let { xy ->
            for (i in 0 until 256) xySteps[i / 16][TRACKS][i % 16] = xy.getInt(i)
        }
        o.optJSONArray("videoSteps")?.let { video ->
            for (i in 0 until 256) videoSteps[i / 16][i % 16] = video.getInt(i).coerceIn(-1, TRACKS - 1)
        }
        val tr = o.getJSONArray("tracks")
        for (i in 0 until TRACKS) {
            val t = tr.getJSONObject(i)
            tracks[i].clipId = t.getString("clip").ifEmpty { null }
            tracks[i].mode = t.getInt("mode")
            tracks[i].root = t.getInt("root")
            tracks[i].tune = t.getDouble("tune").toFloat()
            tracks[i].length = t.getDouble("length").toFloat()
            tracks[i].volume = t.getDouble("volume").toFloat()
            tracks[i].mute = t.optBoolean("mute")
        }
        bpm = o.getDouble("bpm").toFloat()
        swing = o.getDouble("swing").toFloat()
        volume = o.getDouble("volume").toFloat()
        key = o.getInt("key")
        o.optJSONArray("chain")?.let { saved ->
            chain = (0 until minOf(saved.length(), 128)).map { saved.optInt(it, -1) }
                .filter { it in 0..15 }.ifEmpty { listOf(0) }.toIntArray()
        }
        videoFilter = o.optDouble("vf", 1.0).toFloat()
    }.isSuccess

    /** Demo groove on the built-in kit: drums on track 1, a bassline on 2, bells on 3. */
    fun loadDemo(demoId: String) {
        fun put(p: Int, t: Int, pad: Int, vararg at: Int) = at.forEach { set(p, t, it, pad, true) }
        for (i in 0..2) tracks[i].clipId = demoId
        tracks[1].mode = MODE_KEYS
        tracks[1].root = 8
        tracks[2].mode = MODE_KEYS
        tracks[2].root = 13
        for (p in 0..1) {
            put(p, 0, 0, 0, 4, 8, 12)
            put(p, 0, 1, 4, 12)
            put(p, 0, 2, 0, 2, 4, 6, 8, 10, 12)
            put(p, 0, 3, 14)
            listOf(0 to 0, 3 to 0, 6 to 3, 8 to 2, 11 to 5, 14 to 7).forEach { (st, pad) -> put(p, 1, pad, st) }
        }
        put(0, 0, 7, 15)
        put(1, 0, 4, 12)
        put(1, 0, 0, 10)
        listOf(0 to 12, 6 to 15, 10 to 7, 13 to 10).forEach { (st, pad) -> put(1, 2, pad, st) }
    }
}

fun faderGain(f: Float): Float {
    val r = f / 0.49f
    return 0.8f * if (r >= 1f) r else r.toDouble().pow(1.7).toFloat()
}
