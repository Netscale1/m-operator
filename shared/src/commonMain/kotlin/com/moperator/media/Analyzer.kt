package com.moperator.media

import com.moperator.audio.SR
import com.moperator.platform.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns a video file into a [Clip]: decodes the soundtrack, finds 16 onsets, classifies and pitch-tracks
 * each slice, and prepares the video frames.
 */
object Analyzer {
    const val FPS = 30f
    const val FRAME_W = 360
    const val MAX_SEC = 12

    fun analyze(file: File, id: String, name: String, progress: (Float, String) -> Unit): Clip =
        prepareImport(file, id, name, false, progress).clip

    internal class Import(val clip: Clip, val preferKeys: Boolean)

    internal fun prepareImport(
        file: File,
        id: String,
        name: String,
        automatic: Boolean,
        progress: (Float, String) -> Unit,
    ): Import {
        progress(0f, "DECODING AUDIO")
        val decoded = MediaReader.decodeAudio(file)
        val pcm = playbackPcm(decoded)
        progress(0.2f, "FINDING SLICES")
        val source = decoded.analysisPcm()
        val skipped = decoded.analysisStart
        val starts = Onsets.cuts(source, decoded.rate).map {
            // A sound already playing in the first analysis step keeps its attack.
            val sample = if (it.first < Onsets.windowSize(decoded.rate) / 2) 0 else it.first + skipped
            sample to (sample.toLong() * SR / decoded.rate).toInt().coerceAtMost(pcm.lastIndex)
        }.distinctBy { it.second }
        progress(0.28f, "LISTENING")
        val analysis = PitchTrack.analyze(source, decoded.rate)
        val slices = starts.mapIndexed { i, (sample, frame) ->
            val next = starts.getOrNull(i + 1)
            val bounds = if (decoded.channels == 2 && decoded.rate > SR)
                Slice.SourceBounds(sample, next?.first ?: source.size, decoded.rate, source.size)
            else null
            Slice(frame, next?.second ?: pcm.size, Category.NOISE, Float.NaN, sourceBounds = bounds)
        }.toTypedArray<Slice?>()
        val events = EventTimeline.analyze(source, decoded.rate, automatic)
        analysis.sounds = events.sounds
        analysis.soundOffset = skipped.toFloat() / decoded.rate
        analysis.update(pcm, slices)
        progress(0.35f, "EXTRACTING FRAMES")
        val frames = MediaReader.extractFrames(file, pcm.size.toFloat() / SR) { progress(0.35f + 0.65f * it, "EXTRACTING FRAMES") }
        val clip = Clip(id, name, pcm, frames, (frames as? FrameStore)?.fps ?: FPS, slices.toList(), analysis, Waveform.fromPcm(decoded.pcm, decoded.frames, decoded.channels, decoded.lead, decoded.gain), videoAudio = decoded.videoAudio())
        return Import(clip, automatic && events.preferKeys(clip))
    }

    // ---------------------------------------------------------------- audio

    fun decodeAudio(file: File): FloatArray = playbackPcm(MediaReader.decodeAudio(file))

    /**
     * Interleaved channels: analysis uses the first, the fallback PCM mixes all channels.
     * [analysisStart] is the media frame where analysis begins; playback keeps the sound before it.
     */
    class DecodedAudio(
        val pcm: FloatArray, val rate: Int, val lead: Int = 0, val channels: Int = 1,
        val frames: Int = (pcm.size / channels - lead).coerceAtLeast(0),
        val analysisStart: Int = 0,
    ) {
        fun videoAudio() = VideoAudio(rate, Array(minOf(channels, 2)) { channel ->
            FloatArray(frames) { frame -> pcm.getOrElse((frame + lead) * channels + channel) { 0f } * gain }
        }, sourceChannels = channels)

        fun mono() = FloatArray(frames) { frame ->
            var sum = 0f
            for (ch in 0 until channels) sum += pcm.getOrElse((frame + lead) * channels + ch) { 0f }
            sum / channels
        }

        val gain: Float by lazy { gain(0) }
        private val analysisGain by lazy { if (analysisStart == 0) gain else gain(analysisStart) }

        private fun gain(start: Int): Float {
            var peak = 0f
            var energy = 0f
            for (frame in 0 until frames) for (ch in 0 until channels) {
                val sample = pcm.getOrElse((frame + lead + start) * channels + ch) { 0f }
                peak = max(peak, abs(sample))
                energy += sample * sample
            }
            return if (peak == 0f) 1f else {
                val rms = sqrt(energy / (frames * channels + .1f))
                maxOf(1f, minOf(1000f, .99f / peak, maxOf(.5f / peak, .01f / rms)))
            }
        }

        fun analysisPcm() = FloatArray(frames) { frame ->
            pcm.getOrElse((frame + lead + analysisStart) * channels) { 0f } * analysisGain
        }

    }

    internal fun playbackPcm(decoded: DecodedAudio): FloatArray {
        val src = decoded.mono()
        val srcRate = decoded.rate
        val n = min((src.size.toLong() * SR / srcRate).toInt(), SR * MAX_SEC)
        val pcm = FloatArray(n)
        val ratio = srcRate.toDouble() / SR
        val gain = decoded.gain
        for (i in 0 until n) {
            val p = i * ratio
            val i0 = p.toInt().coerceAtMost(src.size - 1)
            val i1 = min(i0 + 1, src.size - 1)
            val v = src[i0] + (src[i1] - src[i0]) * (p - i0).toFloat()
            pcm[i] = v * gain
        }
        return pcm
    }

    // shortcut: six acoustic families from heuristics; use an independently trained model if finer labels are needed.
    fun classify(pcm: FloatArray, start: Int, end: Int): Slice {
        val len = end - start
        val w = min(len, SR / 4)
        var e = 1e-9f
        var d = 0f
        for (i in start until start + w) {
            val x = pcm[i]
            e += x * x
            if (i > 0) {
                val dx = x - pcm[i - 1]
                d += dx * dx
            }
        }
        val centroid = sqrt(d / e) * SR / (2 * PI.toFloat())
        val early = energy(pcm, start, min(end, start + SR / 25))
        val late = energy(pcm, start + SR * 12 / 100, min(end, start + SR * 24 / 100))
        val percussive = len < SR * 15 / 100 || early > late * 6f

        val (freq, clarity) = pitch(pcm, start + min(SR * 3 / 100, len / 4), end)
        val tonal = clarity > 0.85f && freq in 60f..1000f
        val voice = !tonal && !percussive && clarity > 0.55f && len > SR / 5 && centroid in 250f..3500f
        val cat = when {
            tonal && !(percussive && centroid < 300f) -> Category.TONE
            voice -> Category.VOICE
            centroid < 350f -> Category.LOW
            centroid > 3000f -> Category.HIGH
            percussive -> Category.HIT
            else -> Category.NOISE
        }
        val midi = if (cat == Category.TONE) 69f + 12f * log2(freq / 440f) else Float.NaN
        return Slice(start, end, cat, midi)
    }

    private fun energy(pcm: FloatArray, from: Int, to: Int): Float {
        if (to <= from) return 0f
        var e = 0f
        for (i in from until min(to, pcm.size)) e += pcm[i] * pcm[i]
        return e / (to - from)
    }

    /** YIN pitch estimate. Returns (Hz, clarity 0..1). */
    private fun pitch(pcm: FloatArray, from: Int, to: Int): Pair<Float, Float> {
        val win = 1024
        val minT = SR / 1000
        val maxT = SR / 60
        if (from + win + maxT > min(to + maxT, pcm.size)) return 0f to 0f
        val df = FloatArray(maxT + 1)
        for (t in 1..maxT) {
            var s = 0f
            for (i in from until from + win) {
                val dd = pcm[i] - pcm[i + t]
                s += dd * dd
            }
            df[t] = s
        }
        var run = 0f
        val cm = FloatArray(maxT + 1) { 1f }
        for (t in 1..maxT) {
            run += df[t]
            cm[t] = if (run > 0) df[t] * t / run else 1f
        }
        var best = minT
        for (t in minT until maxT) {
            if (cm[t] < cm[best]) best = t
            if (cm[t] < 0.15f) {
                var tt = t
                while (tt + 1 < maxT && cm[tt + 1] < cm[tt]) tt++
                val a = cm[tt - 1]
                val b = cm[tt]
                val c = cm[tt + 1]
                val den = a - 2 * b + c
                val shift = if (abs(den) > 1e-6f) 0.5f * (a - c) / den else 0f
                return SR / (tt + shift) to (1f - b)
            }
        }
        // No confident period: report how close we got, which still separates voices from noise.
        return SR.toFloat() / best to (1f - cm[best]).coerceIn(0f, 0.85f)
    }

}
