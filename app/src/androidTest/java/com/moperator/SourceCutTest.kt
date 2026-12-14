package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.MODE_SLICE
import com.moperator.audio.Song
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.Slice
import com.moperator.media.VideoAudio
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import org.json.JSONObject

/** At 96 kHz a one-sample error swaps the even and odd sample streams. */
class SourceCutTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    private fun audible(clip: Clip): Boolean {
        val song = Song()
        song.tracks[0].apply { mode = MODE_SLICE; this.clip = clip }
        val engine = Engine(song)
        val block = FloatArray(384)
        repeat(24) { engine.renderOffline(block, 192) }
        engine.trigger(0, 0)
        repeat(4) { engine.renderOffline(block, 192) }
        return block.any { abs(it) > .01f }
    }

    override fun onStart() {
        val root = File(targetContext.cacheDir, "cuts-" + System.nanoTime())
        val result = runCatching {
            val store = ClipStore(root)
            // Phase zero reads tap three. Only an odd start reaches this signal.
            val channels = Array(2) { c ->
                FloatArray(9600) { i -> if (i % 2 == 0) .3f * sin(i * (.03f + c * .01f)) else 0f }
            }
            store.save(Clip("old", "old", FloatArray(4800), emptyList(), 30f,
                listOf(Slice(100, 4000, Category.NOISE, Float.NaN)),
                videoAudio = VideoAudio(96000, channels, 2)))
            fun load(id: String) = checkNotNull(store.load(id))
            check(!audible(load("old")))
            val meta = File(root, "old/meta.json")
            val original = meta.readText()
            fun withBounds(start: Any, rate: Int = 96000): Clip {
                val json = JSONObject(original)
                json.getJSONArray("slices").getJSONArray(0).put(start).put(8001).put(rate).put(9600)
                meta.writeText(json.toString())
                return load("old")
            }
            check(!audible(withBounds(201.5)))
            check(!audible(withBounds(201, 88200)))
            check(!audible(withBounds(9601)))
            val clip = withBounds(201)
            check(audible(clip)) { "Lost odd stereo start" }
            val slice = checkNotNull(clip.slices[0])
            slice.end = 3900
            check(audible(clip))
            slice.start = 101
            check(!audible(clip))
            store.saveMeta(clip)
            store.copy("old", "copy")
            val copy = load("copy")
            check(!audible(copy))
            val restored = checkNotNull(copy.slices[0])
            restored.start = 100
            check(audible(copy))
            restored.end = 100
            check(!audible(copy))
            restored.end = 4000
            check(audible(copy))
        }
        root.deleteRecursively()
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS")
        })
    }
}
