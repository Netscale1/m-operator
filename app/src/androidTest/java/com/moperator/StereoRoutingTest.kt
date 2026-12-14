package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.Engine
import com.moperator.audio.MODE_SLICE
import com.moperator.audio.Song
import com.moperator.media.Analyzer
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.ClipStore
import com.moperator.media.Slice
import java.io.File
import kotlin.math.abs
import kotlin.math.sin
import org.json.JSONObject

class StereoRoutingTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    private fun play(clip: Clip): Pair<Float, Float> {
        val song = Song()
        song.tracks[0].apply { mode = MODE_SLICE; this.clip = clip }
        val engine = Engine(song)
        val block = FloatArray(384)
        repeat(24) { engine.renderOffline(block, 192) }
        engine.trigger(0, 0)
        repeat(4) { engine.renderOffline(block, 192) }
        fun peak(channel: Int) = (0 until 192).maxOf { abs(block[it * 2 + channel]) }
        return peak(0) to peak(1)
    }

    override fun onStart() {
        val root = File(targetContext.cacheDir, "routing-" + System.nanoTime())
        val result = runCatching {
            val store = ClipStore(root)
            for (channels in listOf(2, 1, 4)) for (side in 0 until channels) {
                val input = FloatArray(4800 * channels) { i ->
                    if (i % channels == side) .4f * sin((i / channels) * .06f) else 0f
                }
                val decoded = Analyzer.DecodedAudio(input, 48000, channels = channels)
                val id = "clip-$channels-$side"
                val clip = Clip(id, id, decoded.mono(), emptyList(), 30f,
                    listOf(Slice(0, 4800, Category.NOISE, Float.NaN)), videoAudio = decoded.videoAudio())
                store.save(clip)
                fun verify(c: Clip, stereo: Boolean) {
                    val (l, r) = play(c)
                    val ok = if (stereo && side == 0) l > .01f && r < .0001f
                        else if (stereo) r > .01f && l < .0001f
                        else l > .01f && abs(l-r) < .0001f
                    check(ok) { "channels=$channels side=$side stereo=$stereo L=$l R=$r" }
                }
                verify(clip, channels == 2)
                verify(checkNotNull(store.load(id)), channels == 2)
                val meta = File(root, "$id/meta.json")
                val legacy = JSONObject(meta.readText()).apply { remove("sourceChannels") }
                meta.writeText(legacy.toString())
                verify(checkNotNull(store.load(id)), false)
            }
        }
        root.deleteRecursively()
        finish(if (result.isSuccess) -1 else 0, Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "PASS L/R, mono, surround, persisted and legacy")
        })
    }
}
