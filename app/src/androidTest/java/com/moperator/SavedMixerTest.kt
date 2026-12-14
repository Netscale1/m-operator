package com.moperator

import android.app.Instrumentation
import android.os.Bundle
import com.moperator.audio.*
import com.moperator.media.Category
import com.moperator.media.Clip
import com.moperator.media.Slice
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sin

/** Song files from the experimental Android mixer keep their own gain curve. */
class SavedMixerTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val log = StringBuilder()
        val result = runCatching {
            val song = Song()
            val legacy = song.toJson()
            val saved = JSONObject(legacy).put("mixerVersion", 2).toString()
            fun amplitude(fader: Float): Float {
                val track = song.tracks[0]
                track.volume = fader
                track.clip = Clip("tone", "tone", FloatArray(SR) { .002f * sin(it * .05f) },
                    emptyList(), 30f, listOf(Slice(0, SR, Category.TONE, 60f)))
                val engine = Engine(song)
                engine.trigger(0, 0)
                val out = FloatArray(384)
                repeat(25) { engine.renderOffline(out, 192) }
                return out.maxOf { abs(it) }
            }
            // A low test level keeps the output limiter effectively linear.
            val unity = amplitude(.49f)
            check(unity > .001f)
            check(song.load(saved))
            for (f in listOf(1f, .25f, .5f, .75f, 0f)) {
                val ratio = amplitude(f) / unity
                log.appendLine("fader $f ratio $ratio")
                check(abs(ratio - 4f * f * f) < .001f)
                val json = song.toJson()
                check(JSONObject(json).getInt("mixerVersion") == 2)
                check(song.load(json) && song.tracks[0].volume == f)
            }
            check(song.load(legacy))
            check(!JSONObject(song.toJson()).has("mixerVersion"))
            check(abs(amplitude(.98f) / unity - 2f) < .001f)
            check(song.load(saved))
            song.reset()
            check(!JSONObject(song.toJson()).has("mixerVersion"))
            check(abs(amplitude(.49f) / unity - 1f) < .001f)
            log.appendLine("PASS both mixer formats, round-trip and reset")
        }
        result.exceptionOrNull()?.let { log.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) -1 else 0, Bundle().apply { putString("stream", log.toString()) })
    }
}
