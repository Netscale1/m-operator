package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.json.JSONArray
import com.moperator.json.JSONObject
import com.moperator.platform.File
import com.moperator.platform.Lock
import com.moperator.platform.copyRecursively
import com.moperator.platform.deleteRecursively
import com.moperator.platform.isDirectory
import com.moperator.platform.name
import com.moperator.platform.readBytes
import com.moperator.platform.readText
import com.moperator.platform.withLock
import com.moperator.platform.writeBytes
import com.moperator.platform.writeText

/** Clips live on disk as raw float PCM, lossless frames and a small JSON with the slices. */
class ClipStore(private val root: File) {
    private val lock = Lock()

    /** Runs [block] while no other store operation can run. */
    fun <T> locked(block: () -> T): T = lock.withLock(block)
    init {
        root.mkdirs()
    }

    fun save(clip: Clip) {
        val d = File(root, clip.id).apply { mkdirs() }
        val waveform = LeWriter(4 + clip.waveform.peaks.size * 4)
        waveform.putInt(clip.waveform.frames)
        clip.waveform.peaks.forEach { waveform.putFloat(it) }
        File(d, "waveform.bin").writeBytes(waveform.array)
        val pcm = LeWriter(clip.pcm.size * 4)
        clip.pcm.forEach { pcm.putFloat(it) }
        File(d, "pcm.bin").writeBytes(pcm.array)
        val meterFile = File(d, "video-audio.bin")
        val meter = clip.videoAudio
        if (meter == null) meterFile.delete() else {
            val n = meter.channels.first().size
            val data = LeWriter(12 + n * meter.channels.size * 4)
            data.putInt(meter.rate).putInt(meter.channels.size).putInt(n)
            for (channel in meter.channels) for (sample in channel) data.putFloat(sample)
            meterFile.writeBytes(data.array)
        }
        val frames = clip.frames
        if (frames is StoredFrames) frames.saveTo(d)
        else frames.forEachIndexed { i, b -> ImageCodec.write(b, File(d, StoredFrames.name(i, "png")), webp = false) }
        saveMeta(clip)
    }

    /** Rewrites only the slice table, after the slice editor changed it. */
    fun saveMeta(clip: Clip) = lock.withLock {
        val d = File(root, clip.id).apply { mkdirs() }
        val meta = JSONObject()
        meta.put("name", clip.name)
        meta.put("fps", clip.fps.toDouble())
        clip.videoAudio?.let { meta.put("sourceChannels", it.sourceChannels) }
        meta.put("frames", clip.frames.size)
        meta.put("playableFrames", clip.playableFrames)
        meta.put("frameFormat", (clip.frames as? StoredFrames)?.format ?: "png")
        meta.put("slices", JSONArray(clip.slices.map {
            if (it == null) JSONObject.NULL
            else JSONArray(listOf(
                it.start, it.end, it.category, if (it.midi.isNaN()) -1.0 else it.midi.toDouble(), it.seed, -1, it.pitched, it.sound?.name,
            )).apply {
                it.sourceBounds?.let { b -> put(b.start).put(b.end).put(b.rate).put(b.frames) }
            }
        }))
        clip.analysis?.let { a ->
            meta.put("analysis", JSONObject().apply {
                put("sounds", JSONArray(a.sounds.map { it.name }))
                put("soundOffset", a.soundOffset.toDouble())
                put("pitchRate", a.pitchRate.toDouble())
                put("notes", JSONArray(a.notes.toList()))
                put("salience", JSONArray(a.salience.toList()))
                put("amplitude", JSONArray(a.amplitude.toList()))
            })
        }
        val target = File(d, "meta.json")
        val pending = File(d, "meta.json.tmp")
        pending.writeText(meta.toString())
        check(pending.renameTo(target)) { "Could not save slice metadata" }
    }

    fun load(id: String): Clip? = runCatching {
        val d = File(root, id)
        val meta = JSONObject(File(d, "meta.json").readText())
        val bb = LeReader(File(d, "pcm.bin").readBytes())
        val pcm = FloatArray(bb.remaining / 4) { bb.float }
        val frames = StoredFrames.load(d, meta.getInt("frames"), meta.optString("frameFormat", "jpg"))
        val sl = meta.getJSONArray("slices")
        val slices = (0 until sl.length()).map {
            if (sl.isNull(it)) return@map null
            val a = sl.getJSONArray(it)
            val midi = a.getDouble(3).toFloat()
            val bounds = if ((8..11).all { k -> a.opt(k) is Int })
                Slice.SourceBounds(a.getInt(8), a.getInt(9), a.getInt(10), a.getInt(11))
            else null
            Slice(a.getInt(0), a.getInt(1), a.getInt(2), if (midi < 0) Float.NaN else midi,
                a.optInt(4, a.getInt(0)), bounds).apply {
                sound = a.optString(7).takeIf { it.isNotEmpty() && it != "null" }?.let { value -> SoundKind.entries.firstOrNull { it.name == value } }
                pitched = a.optBoolean(6, !this.midi.isNaN())
            }
        }
        val analysis = meta.optJSONObject("analysis")?.let { a ->
            fun floats(key: String): FloatArray {
                val array = a.getJSONArray(key)
                return FloatArray(array.length()) { array.getDouble(it).toFloat() }
            }
            AudioFeatures(a.getDouble("pitchRate").toFloat(), floats("notes"), floats("salience"),
                floats("amplitude")).apply {
                val labels = a.optJSONArray("sounds")
                sounds = Array(labels?.length() ?: 0) { i -> SoundKind.entries.firstOrNull { it.name == labels!!.getString(i) } ?: SoundKind.UNKNOWN }
                soundOffset = a.optDouble("soundOffset", 0.0).toFloat()
            }
        }
        val waveformFile = File(d, "waveform.bin")
        val waveform = if (waveformFile.exists()) runCatching {
            val data = LeReader(waveformFile.readBytes())
            val count = data.int
            require(count > 0 && data.remaining == (count / 32 + 1) * 4)
            val peaks = FloatArray(data.remaining / 4) { data.float }
            require(peaks.all { it.isFinite() && it >= 0f })
            Waveform(count, peaks)
        }.getOrNull() else null
        val meterFile = File(d, "video-audio.bin")
        val videoAudio = if (meterFile.exists()) runCatching {
            val data = LeReader(meterFile.readBytes())
            val rate = data.int; val channels = data.int; val n = data.int
            require(rate in 8000..192000 && channels in 1..2 && n > 0 &&
                data.remaining.toLong() == n.toLong() * channels * 4)
            VideoAudio(rate, Array(channels) { FloatArray(n) { data.float } }, meta.optInt("sourceChannels", 0))
        }.getOrNull() else null
        Clip(id, meta.optString("name", id), pcm, frames, meta.getDouble("fps").toFloat(), slices, analysis, waveform ?: Waveform.fromPcm(pcm),
            meta.optInt("playableFrames", frames.size).coerceIn(0, frames.size), videoAudio)
    }.getOrNull()

    /** One small frame of a clip, for the file screen, without loading its audio. */
    fun thumb(id: String): Bitmap? = runCatching {
        val d = File(root, id)
        val meta = JSONObject(File(d, "meta.json").readText())
        val frames = meta.getInt("frames")
        val format = meta.optString("frameFormat", "jpg")
        require(format in listOf("png", "jpg", "webp"))
        ImageCodec.read(StoredFrames.frameFile(d, frames / 3, format), sampleSize = 2)
    }.getOrNull()

    fun exists(id: String) = File(root, "$id/meta.json").exists()

    fun copy(id: String, destination: String) = lock.withLock {
        val target = File(root, destination)
        check(!target.exists()) { "Clip already exists" }
        try {
            check(exists(id)) { "Missing clip" }
            check(File(root, id).copyRecursively(target)) { "Could not copy clip" }
        } catch (e: Exception) {
            target.deleteRecursively()
            throw e
        }
    }

    fun delete(id: String) { File(root, id).deleteRecursively() }

    /** Deletes clips nothing points at any more. */
    fun prune(keep: Set<String>) {
        root.listFiles()?.filter { it.isDirectory && it.name !in keep }?.forEach { it.deleteRecursively() }
    }
}
