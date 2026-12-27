package com.moperator.audio

import com.moperator.media.Clip
import com.moperator.media.Slice
import com.moperator.media.VideoAudio
import com.moperator.video.VideoSource
import com.moperator.platform.IntQueue
import com.moperator.platform.Lock
import com.moperator.platform.withLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

private const val BLOCK = 192

private const val REC_FLAG = 1 shl 8
private const val RELEASE_FLAG = 1 shl 9
private const val FIRST_USE_ONLY = 1 shl 10
private val EMPTY = FloatArray(4)

/** Clip identity and source cursor published together for live and exported video. */
class VideoPlayback(val clip: Clip, val slice: Slice, val hitFrame: Long, position: Double) {
    /** Absolute source sample, or -1 when the voice has finished. */
    @Volatile var position = position
        internal set
}

/** Eight-tap, cosine-windowed sinc; quantized phases keep resampling allocation-free. */
private val SAMPLE_PHASES = Array(128) { phase ->
    FloatArray(8) { tap ->
        val x = (tap - (phase / 128f + 3f)) * 2f * kotlin.math.PI.toFloat() / 8f
        val sinc = if (abs(x) < 1e-10f) 1f else kotlin.math.sin(x * 4f) / (x * 4f)
        sinc * kotlin.math.cos(x * .5f)
    }.also { weights -> val scale = 1f / weights.sum(); for (i in weights.indices) weights[i] *= scale }
}

private class SampleVoice {
    // The initial pad release is gated per voice, including the native stereo tail.
    var hasFinished = false
        private set
    var active = false
    var track = 0
    var pad = 0
    private var data = EMPTY
    private var pos = 0.0
    private var lo = 0
    private var hi = 0
    private var sourceRate = SR
    private var stereo = false
    private var rampLimit = Int.MAX_VALUE
    private var meters: Array<SampleVoice>? = null
    // The native readers may outlive the 48 kHz video cursor by part of a block.
    val busy get() = active || meters?.any { it.active } == true
    private var rate = 1f
    private var gain = 1f
    private var amplitude = 0f
    private var releasing = false
    var video: VideoPlayback? = null

    fun publishVideo() {
        video?.position = if (active && !releasing) pos else -1.0
    }

    fun start(
        pcm: FloatArray, s: Slice, r: Double, maxLen: Int, g: Float, t: Int, p: Int, offset: Double,
        sourceRate: Int = SR, meter: VideoAudio? = null, meterOffsetSeconds: Float = 0f,
    ) {
        this.sourceRate = sourceRate
        rampLimit = Int.MAX_VALUE
        stereo = meter?.sourceChannels == 2 && meter.channels.size == 2
        if (meter != null) {
            // Measure original channels at their own sample rate. Downmixing first loses
            // stereo energy; pre-resampling also changes it during tape stop and reverse.
            // Analyzer floors native boundaries onto the 48 kHz timeline. For an
            // upsampled clip, rounding up here recovers the original sample exactly.
            // Above 48 kHz several source samples map to one frame. Preserve each
            // original edge independently while it still matches the editor position.
            val start = s.start
            val end = s.end
            val bounds = s.sourceBounds?.takeIf {
                stereo && meter.rate > SR && it.rate == meter.rate && start < end &&
                    it.start in 0 until it.end && it.end <= it.frames &&
                    meter.channels.all { channel -> channel.size == it.frames }
            }
            fun nativeIndex(frame: Int, sample: Int?): Int {
                if (sample != null && sample.toLong() * SR / meter.rate == frame.toLong()) return sample
                val bias = if (meter.rate < SR) SR - 1 else 0
                return ((frame.toLong() * meter.rate + bias) / SR).toInt()
            }
            val ms = Slice(nativeIndex(start, bounds?.start), nativeIndex(end, bounds?.end), s.category, s.midi)
            val nativeLength = if ((meter.rate < SR || bounds != null) && r == 1.0 && maxLen == end - start) ms.length
                else (maxLen.toLong() * meter.rate / SR).toInt()
            if (meters == null) meters = Array(2) { SampleVoice() }
            for (ch in 0..1) meters!![ch].start(meter.channels[minOf(ch, meter.channels.lastIndex)], ms, r,
                nativeLength, g, t, p, (meterOffsetSeconds * meter.rate).toDouble(), meter.rate)
        } else meters = null
        data = pcm
        lo = s.start
        hi = minOf(s.end, pcm.size, lo + (maxLen * r).toInt())
        pos = (lo.toFloat() + offset.toFloat()).toDouble()
        rate = r.toFloat()
        gain = g
        track = t
        pad = p
        amplitude = 0f
        releasing = false
        active = true
    }

    fun noteOff() { releasing = true; meters?.forEach { it.noteOff() } }

    fun renderBlock(output: Array<FloatArray>, count: Int, bend: Float, speed: Float, meterOutput: Array<FloatArray>) {
        // Keep the 48 kHz voice as the video cursor. For stereo, the two native-rate
        // readers supply both playback and the video meter, even during release.
        val channels = meters
        renderSamples(count, bend, speed, if (stereo) null else output[0], if (stereo) null else output[1],
            if (channels == null) meterOutput else null, nativeStereo = stereo)
        if (channels != null) for (ch in 0..1) {
            if (channels[ch].active) channels[ch].renderSamples(count, bend, speed, meterOutput[ch],
                if (stereo) output[ch] else null, nativeStereo = stereo)
        }
        if (!hasFinished && !busy) hasFinished = true
    }

    private fun renderSamples(count: Int, bend: Float, speed: Float, first: FloatArray?, second: FloatArray?,
                              monoMeter: Array<FloatArray>? = null, nativeStereo: Boolean = false) {
        val step = ((bend * rate) * sourceRate) * (speed / SR)
        // A transposed high-rate slice can end before a source-sized release even begins.
        // Leave at least a third of its output duration between the two ramps.
        if (nativeStereo && rampLimit == Int.MAX_VALUE && step != 0f) {
            val available = ((if (step > 0f) hi else lo) - pos) / step
            rampLimit = (available / 3).toInt().coerceAtLeast(1)
        }
        val span = minOf(rampLimit, (hi - lo) / 3 + 1).coerceAtLeast(1)
        val attack = minOf(64, span)
        val release = minOf(256, span)
        var done = 0
        while (done < count && active) {
            val divisor = if (step > 0f) step.coerceAtLeast(.00001f) else step.coerceAtMost(-.00001f)
            val remaining = (((if (step > 0f) hi else lo) - pos) / divisor).toInt()
            if (remaining < 1) { active = false; break }
            if (!releasing && remaining < release + count &&
                (!nativeStereo || amplitude > 0f)) releasing = true
            val increment = if (releasing) -1f / release else if (amplitude < 1f) 1f / attack else 0f
            var n = minOf(count - done, remaining)
            if (increment < 0f) n = minOf(n, (1f - amplitude / increment).toInt())
            else if (increment > 0f) n = minOf(n, ((1f - amplitude) / increment + 1f).toInt())
            val audible = if (pos > lo - 64 && pos < hi + 64) 1f else 0f
            var level = gain * amplitude * audible
            val change = increment * gain * audible
            amplitude = minOf(1f, amplitude + n * increment)
            if (first == null && second == null && monoMeter == null) {
                // In stereo this reader only advances the 48 kHz video cursor.
                repeat(n) { pos += step }
            } else repeat(n) { j ->
                val index = pos.toInt()
                val weights = SAMPLE_PHASES[((pos - index) * 128).toInt().coerceIn(0, 127)]
                var sample = 0f
                for (tap in weights.indices) {
                    val at = index + tap
                    if (at in data.indices && (!nativeStereo || (at >= lo && at < hi))) {
                        sample += data[at] * weights[tap]
                    }
                }
                val value = level * sample
                if (first != null) first[done + j] += value
                if (second != null) second[done + j] += value
                if (monoMeter != null) for (ch in 0..1) monoMeter[ch][done + j] += value
                pos += step
                level += change
            }
            done += n
            // An attack can consume just part of the current render block.
            val exhausted = remaining <= (if (nativeStereo) n else count)
            if (exhausted || (releasing && amplitude < .0001f)) active = false
        }
    }
}

/**
 * Four-track sample engine with a 16-step sequencer, per-track pitch/filter (XY) and punch-in
 * master FX. Runs on its own audio thread, or offline (driven by [renderOffline]) when exporting a
 * video. Output is interleaved stereo.
 */
/** The voices' gain before the mixer: the fader's starting position, see [faderGain]. */
private const val BASE_GAIN = 0.8f

class Engine(private val song: Song) {
    private val voices = Array(TRACKS * 2) { t -> SampleVoice().apply { track = t / 2 } }
    private val triggers = IntQueue(256)
    private val lock = Lock()
    private val noteCount = LongArray(TRACKS)
    private val noteClips = arrayOfNulls<Clip>(TRACKS)

    @Volatile var playing = false; private set
    private val fxContacts = FxContacts()
    val fxHeldMask get() = fxContacts.held
    var fx: Int
        get() = fxHeldMask.let { if (it == 0) -1 else it.countTrailingZeroBits() }
        set(value) = setLiveFx(if (value < 0) 0 else 1 shl value, false)

    internal fun setLiveFx(mask: Int, recording: Boolean) = fxContacts.publish(mask, recording)

    @Volatile var uiStep = -1; private set
    /** Frame count when the current step began, for the UI's playhead pulse. */
    @Volatile var stepStartFrame = 0L; private set
    @Volatile var uiStepLen = 6000.0; private set
    @Volatile var currentPattern = 0; private set
    @Volatile var framesRendered = 0L; private set
    @Volatile var videoTrack = -1; private set
    @Volatile var videoStepPosition = 0.0; private set
    @Volatile var videoEnvelope = 0f; private set
    @Volatile var videoDelayStart = 0L; private set
    @Volatile var effectiveFx = -1; private set
    @Volatile var effectiveFxMask = 0; private set
    @Volatile var stepSamples = 6000.0; private set

    /** Live XY touch per track (packed, see [xyPack]) and whether to write it into the pattern. */
    val xyLive = IntArray(TRACKS + 1) { -1 }
    @Volatile var xyRecord = false
    /** What each track's XY effect is doing right now, live or automated, for the UI. */
    val xyNow = IntArray(TRACKS + 1) { -1 }
    private val trackFx = Array(TRACKS) { Array(2) { TrackFx() } }
    private val meterFx = Array(TRACKS) { Array(2) { TrackFx() } }
    private val meterBlock = Array(TRACKS) { Array(2) { FloatArray(32) } }
    private val trackBlock = Array(TRACKS) { Array(2) { FloatArray(32) } }
    private val blockPower = FloatArray(TRACKS)
    private val videoPower = FloatArray(TRACKS)
    private val bend = DoubleArray(TRACKS) { 1.0 }

    val videoPlayback = VideoPlaybacks()
    internal val videoSources = Array(TRACKS) { VideoSource() }
    // What each track last played, for the pad lights.
    val hitFrame = LongArray(TRACKS) { -SR * 100L }
    val padHitFrame = Array(TRACKS) { LongArray(16) { -SR * 100L } }

    @Volatile private var startReq = false
    @Volatile private var stopReq = false
    private var requestedSteps = Int.MAX_VALUE
    private var remainingSteps = Int.MAX_VALUE
    @Volatile private var chain = intArrayOf(0)
    @Volatile private var chainVersion = 0

    private val output = AudioOutput(BLOCK) { buf, n -> render(buf, n) }

    // Sequencer (audio thread only)
    private var step = -1
    private var samplesToNext = 0.0
    private var curStepLen = 6000.0
    // Repeated patterns need a position independent of their pattern number.
    @Volatile internal var chainPos = 0; private set
    private var seenChain = 0
    private var curFrame = 0L
    private val skipMask = IntArray(TRACKS)
    private var freePos = 0.0
    @Volatile internal var musicalPos = 0f; private set
    private var playbackPos = 0f
    private var playbackStepIndex = -1
    private var playbackRate = 1f
    private var tapeRate = 1f
    private var loopStep = -1
    private var manualTrack = -1
    private var manualAge = Float.POSITIVE_INFINITY

    // Mix (audio thread only)
    private val masterFx = MasterFx()
    private val limiter = OutputLimiter()
    private val trackGain = FloatArray(TRACKS)
    private val mixLeft = FloatArray(32)
    private val mixRight = FloatArray(32)
    private val mixPositions = DoubleArray(32)
    private val fxBlock = FloatArray(64)
    private var activeFx = -1

    fun trigger(track: Int, pad: Int) {
        triggers.offer(track or (pad shl 2))
    }

    fun release(track: Int, pad: Int, firstUseOnly: Boolean = false) {
        val flags = if (firstUseOnly) RELEASE_FLAG or FIRST_USE_ONLY else RELEASE_FLAG
        triggers.offer(track or (pad shl 2) or flags)
    }

    /** Live recording: plays the pad now and quantises it into the pattern. */
    fun record(track: Int, pad: Int) {
        triggers.offer(track or (pad shl 2) or REC_FLAG)
    }

    // Serialize transport transitions with render, never individual FX touches.
    // STOP commits pending FX changes before the UI can save or begin a new take.
    fun transport(on: Boolean, steps: Int = Int.MAX_VALUE) = lock.withLock {
        if (on && !playing) {
            require(steps > 0)
            filterGeneration++
            requestedSteps = steps
            startReq = true
        } else if (!on) {
            if (playing) recordFxPresses()
            fxContacts.stopRecording()
            startReq = false
            // Cancel pending attacks before STOP. A tap after STOP must still play.
            while (triggers.poll() != null) { /* drain under the render lock */ }
            stopReq = true
        }
        playing = on
    }

    fun setChain(c: IntArray) {
        require(c.isNotEmpty() && c.all { it in 0..15 })
        val previous = chain
        val appended = c.size > previous.size && previous.indices.all { previous[it] == c[it] }
        chain = c
        if (!appended) chainVersion++
        if (!playing) currentPattern = c[0]
    }

    fun start() = output.start()

    fun stop() = output.stop()

    /** Renders [n] stereo frames into [buf] (interleaved, so 2n floats). */
    fun renderOffline(buf: FloatArray, n: Int) = render(buf, n)

    internal val sequenceProgress: Float get() = (chainPos + musicalPos / 16f) * .999f / chain.size

    private var filterGeneration = 0L
    private var initialFilterGeneration: Long? = null
    private val filterMask = (1 shl Fx.LOWPASS) or (1 shl Fx.ENVELOPE)
    private val filtersIdle get() = !playing && fxContacts.held and filterMask == 0
    private val exportSettled get() = masterFx.filtersSettled

    /** STOP is asynchronous. Let the audio thread finish its ~21 ms fades
     * before taking the snapshot. Bound the wait if audio callbacks are suspended. */
    internal suspend fun prepareExport(): Engine {
        repeat(16) {
            if (lock.withLock { exportSettled }) return forkForExport()
            kotlinx.coroutines.delay(4)
        }
        return forkForExport()
    }

    /** Preserve filters, video history, but start with empty delay lines. */
    internal fun forkForExport() = lock.withLock { Engine(song).also { copy ->
        for (t in 0 until TRACKS) {
            for (ch in 0..1) trackFx[t][ch].copyTo(copy.trackFx[t][ch])
            for (ch in 0..1) meterFx[t][ch].copyTo(copy.meterFx[t][ch])
            copy.videoSources[t] = videoSources[t].copy()
        }
        if (filtersIdle) {
            copy.initialFilterGeneration = filterGeneration
            copy.masterFx.restoreFilters(masterFx.filterMemory())
        }
        videoPower.copyInto(copy.videoPower)
        copy.videoEnvelope = videoEnvelope
        copy.playbackPos = playbackPos; copy.playbackStepIndex = playbackStepIndex
        copy.tapeRate = tapeRate; copy.loopStep = loopStep
    } }

    /** Finish releases on the private export engine. Filter state
     * survive STOP, but these extra samples must never reach the encoder. */
    internal fun finishExport() = lock.withLock {
        transport(false)
        if (!exportSettled) {
            val discard = FloatArray(64)
            while (!exportSettled) renderLocked(discard, 32)
        }
    }

    /** Called once the offline engine has stopped and the gallery save has been accepted. */
    internal fun acceptExport(rendered: Engine) = lock.withLock {
        if (playing || rendered.song !== song) return@withLock
        // Discard the result if the live filters have changed since the fork.
        if (filtersIdle && rendered.initialFilterGeneration == filterGeneration &&
            rendered.masterFx.filtersSettled) {
            masterFx.restoreFilters(rendered.masterFx.filterMemory())
            filterGeneration++
        }
        loopStep = -1
    }

    private fun render(buf: FloatArray, n: Int) = lock.withLock { renderLocked(buf, n) }

    private fun renderLocked(buf: FloatArray, n: Int) {
        if (stopReq) {
            stopReq = false
            voices.forEach { it.noteOff() }
            // Restart the rotation of equally suitable samples before the next trigger.
            noteCount.fill(0L)
            step = -1
            musicalPos = 0f
            chainPos = 0
            currentPattern = chain[0]
        }
        while (true) {
            val code = triggers.poll() ?: break
            val t = code and 3
            val pad = (code shr 2) and 15
            if (code and RELEASE_FLAG != 0) {
                val firstUseOnly = code and FIRST_USE_ONLY != 0
                for (v in voices) {
                    if (v.busy && v.track == t && v.pad == pad && (!firstUseOnly || !v.hasFinished)) v.noteOff()
                }
                continue
            }
            curFrame = framesRendered
            startVoice(t, pad)
            manualTrack = t
            manualAge = 0f
            if ((code and REC_FLAG) != 0 && playing) recordHit(t, pad)
        }
        if (startReq) {
            startReq = false
            remainingSteps = requestedSteps
            videoTrack = -1
            step = -1
            samplesToNext = 0.0
            chainPos = 0
            seenChain = chainVersion
            currentPattern = chain[0]
            musicalPos = 0f
            playbackRate = 1f
        }
        stepSamples = SR * 60.0 / song.bpm / 4.0
        updateFx()
        val vol = song.volume
        val tracks = song.tracks
        var offset = 0
        while (offset < n) {
            val count = minOf(32, n - offset)
            curFrame = framesRendered + offset
            val seconds = count / SR.toFloat()
            manualAge += seconds
            val stepsPerSecond = song.bpm * 4f / 60f
            val distance = if (playing) stepsPerSecond * seconds else 0f
            var advanced = false
            if (playing) {
                musicalPos = wrapPosition(musicalPos + distance)
                val nextStep = playbackStep(musicalPos)
                if (nextStep != step) {
                    if (remainingSteps == 0) {
                        playing = false
                        voices.forEach { it.noteOff() }
                    }
                    else {
                        advance(nextStep)
                        if (remainingSteps != Int.MAX_VALUE) remainingSteps--
                        advanced = true
                    }
                }
                val start = step + if (step % 2 == 1) song.swing else 0f
                samplesToNext = curStepLen - (musicalPos - start) * stepSamples
            }
            updateFx()
            updatePlayback(advanced, seconds, if (playing) distance else 0f, stepsPerSecond)
            for (t in 0 until TRACKS) {
                val filter = xyFilter(xyNow[t])
                for (ch in 0..1) {
                    trackBlock[t][ch].fill(0f)
                    trackFx[t][ch].beginBlock(count, filter)
                    meterBlock[t][ch].fill(0f)
                    meterFx[t][ch].beginBlock(count, filter)
                }
            }
            for (v in voices) if (v.busy) v.renderBlock(trackBlock[v.track], count, bend[v.track].toFloat(), playbackRate, meterBlock[v.track])
            blockPower.fill(0f)
            for (t in 0 until TRACKS) {
                val fader = tracks[t].volume
                trackGain[t] = if (song.quadraticFaders) {
                    val f = fader.coerceIn(0f, 1f)
                    4f * f * f * BASE_GAIN
                } else faderGain(fader)
            }
            for (sample in 0 until count) {
                curFrame = framesRendered + offset + sample
                var left = 0f
                var right = 0f
                for (t in 0 until TRACKS) {
                    for (ch in 0..1) {
                        val meter = meterFx[t][ch].process(meterBlock[t][ch][sample])
                        blockPower[t] += meter * meter
                    }
                    val gain = trackGain[t]
                    left += trackFx[t][0].process(trackBlock[t][0][sample]) * gain / BASE_GAIN
                    right += trackFx[t][1].process(trackBlock[t][1][sample]) * gain / BASE_GAIN
                }
                mixLeft[sample] = left * vol / .85f
                mixRight[sample] = right * vol / .85f
                mixPositions[sample] = stepPos()
            }
            for (t in 0 until TRACKS) {
                val rms = sqrt(blockPower[t] / (count * 2f + 1e-30f))
                val decay = if (videoPower[t] > rms) .15f else 0f
                videoPower[t] += (seconds / (seconds + decay + .01f)) * (rms - videoPower[t])
            }
            masterFx.processBlock(mixLeft, mixPositions, count, fxBlock, stepSamples, song.swing, mixRight)
            for (sample in 0 until count) {
                limiter.process(fxBlock[2 * sample], fxBlock[2 * sample + 1])
                buf[2 * (offset + sample)] = limiter.left
                buf[2 * (offset + sample) + 1] = limiter.right
            }
            offset += count
        }
        for (v in voices) v.publishVideo()
        videoStepPosition = playbackPos.toDouble()
        videoEnvelope = sqrt(videoPower.maxOrNull() ?: 0f)
        framesRendered += n
    }

    private fun startVoice(t: Int, pad: Int, offsetSeconds: Float = 0f) {
        val offset = (offsetSeconds * SR).toDouble()
        val tr = song.tracks[t]
        if (tr.mute) return
        val clip = tr.clip ?: return
        if (noteClips[t] !== clip) { noteClips[t] = clip; noteCount[t] = 0 }
        val target = song.keysMidi(clip.pitchCenter, pad)
        var sliceIdx = if (tr.mode == MODE_KEYS) tr.root else pad
        if (tr.mode == MODE_KEYS) {
            var nearest = Float.POSITIVE_INFINITY
            for (s in clip.slices) if (s != null && s.length > 0 && s.pitched && s.midi.isFinite()) {
                nearest = minOf(nearest, abs(target - s.midi))
            }
            var count = 0
            for (s in clip.slices) if (s != null && s.length > 0 && s.pitched && abs(target - s.midi) < nearest + .9f) count++
            if (count > 0) {
                var pick = (noteCount[t] % count).toInt()
                for ((i, s) in clip.slices.withIndex()) if (s != null && s.length > 0 && s.pitched && abs(target - s.midi) < nearest + .9f) {
                    if (pick-- == 0) { sliceIdx = i; break }
                }
            } else if (clip.playableSlice(sliceIdx) == null) sliceIdx = clip.firstSlice()
        }
        val slice = clip.playableSlice(sliceIdx) ?: return
        var semis = tr.tuneSemis().toFloat()
        if (tr.mode == MODE_KEYS) {
            val ref = if (slice.midi.isNaN()) 60f + song.key else slice.midi
            semis += target - ref
        }
        val rate = 2.0.pow(semis / 12.0)
        val maxLen = (slice.length / rate * lerp(0.05f, 1f, tr.length)).toInt().coerceAtLeast(256)

        var v: SampleVoice? = null
        for (c in voices) {
            if (c.track != t) continue
            if (!c.busy) {
                if (v == null) v = c
            } else {
                c.noteOff()
            }
        }
        if (v == null) v = voices[t * 2]
        v.start(clip.pcm, slice, rate, maxLen, 100f / 127f, t, pad, offset, meter = clip.videoAudio, meterOffsetSeconds = offsetSeconds)
        noteCount[t] = (noteCount[t] + 1) % 0xffffffffL
        val video = VideoPlayback(clip, slice, curFrame, (slice.start.toFloat() + offset.toFloat()).toDouble())
        v.video = video
        videoPlayback.set(t, video)
        hitFrame[t] = curFrame
        padHitFrame[t][pad] = curFrame
    }

    /**
     * Leave the first 60% of a step on the current beat, matching the live recorder's timing window.
     * A hit assigned to the next step must not be replayed when the sequencer reaches it.
     */
    private fun recordHit(t: Int, pad: Int) {
        val p = currentPattern
        val late = step < 0 || ((curStepLen - samplesToNext) / curStepLen).toFloat() + .4f >= 1f
        val target = if (late) (step + 1) % 16 else step
        song.steps[p][t][target] = 1 shl pad
        if (late) skipMask[t] = skipMask[t] or (1 shl pad)
    }

    private fun advance(nextStep: Int) {
        val wrapped = nextStep == 0 && step > 0
        step = nextStep
        if (wrapped) {
            val c = chain
            if (seenChain != chainVersion) {
                seenChain = chainVersion
                chainPos = 0
            } else {
                chainPos = (chainPos + 1) % c.size
            }
            currentPattern = c[min(chainPos, c.size - 1)]
        }
        val p = currentPattern
        // A picture belongs to its own step only; an unwritten step returns to the selected track.
        videoTrack = song.videoSteps[p][step]
        val held = fxContacts.recordingMask
        if (held != 0) song.fxSteps[p][step] = song.fxSteps[p][step] or held
        if (xyRecord) for (t in 0..TRACKS) if (xyLive[t] >= 0) song.xySteps[p][t][step] = xyLive[t]
        val sw = song.swing
        curStepLen = stepSamples * (if (step % 2 == 0) 1.0 + sw else 1.0 - sw)
        uiStep = step
        stepStartFrame = curFrame
        uiStepLen = curStepLen
    }

    /** The musical clock keeps recording/chain changes steady while the playback clock bends. */
    private fun updatePlayback(advanced: Boolean, seconds: Float, distance: Float, stepsPerSecond: Float) {
        tapeRate = if (activeFx and 1 != 0) tapeRate * exp(-1.5f * seconds) else 1f
        val target = (if (activeFx and 2 != 0) -1f else 1f) * (if (activeFx and 4 != 0) .5f else 1f)
        playbackRate += (target * tapeRate - playbackRate) * .01f
        if (!playing || step < 0) {
            playbackPos = musicalPos
            playbackStepIndex = step
            return
        }
        val previous = playbackStepIndex
        playbackPos = wrapPosition(playbackPos + distance * playbackRate)
        playbackStepIndex = playbackStep(playbackPos)
        var trigger = playbackStepIndex != previous
        val looping = activeFx and 8 != 0
        if (looping) trigger = advanced
        if (activeFx and 15 == 0) {
            playbackPos = musicalPos
            playbackStepIndex = step
            trigger = advanced
        }
        if (!trigger) return
        var playStep = playbackStepIndex
        if (looping) {
            if (loopStep < 0) loopStep = soundingStep(playStep, stepsPerSecond)
            playStep = loopStep
            // Backwards, the same fragment is read from its end.
            playbackPos = loopStep + if (activeFx and 2 != 0) abs(target * tapeRate) else 0f
        } else loopStep = -1
        for (t in 0 until TRACKS) {
            if (t == manualTrack && manualAge <= .1f) continue
            var noteStep = playStep
            if (playbackRate < 0 || looping) {
                for (back in 0 until 16) {
                    val candidate = (playStep - back + 16) % 16
                    if (song.steps[currentPattern][t][candidate] != 0) { noteStep = candidate; break }
                }
            }
            val mask = song.steps[currentPattern][t][noteStep] and skipMask[t].inv()
            skipMask[t] = 0
            if (looping && song.steps[currentPattern][t][noteStep] == 0) {
                for (v in voices) if (v.track == t) v.noteOff()
            }
            val notePos = noteStep + if (noteStep % 2 == 1) song.swing else 0f
            val delta = playbackPos - notePos
            val offset = if (abs(delta) <= .1f) 0f else
                (delta + if (playbackPos < notePos - .1f) 16f else 0f) / stepsPerSecond
            for (pad in 0 until 16) if (mask and (1 shl pad) != 0) startVoice(t, pad, offset)
        }
    }

    /**
     * The step LOOP repeats: the current one or, in a rest, the closest earlier one that can be heard.
     * Repeating a rest would silence every other effect for as long as LOOP is held.
     */
    private fun soundingStep(from: Int, stepsPerSecond: Float): Int {
        for (back in 0 until 16) {
            val step = (from - back + 16) % 16
            if ((0 until TRACKS).any { sounds(it, step, stepsPerSecond) }) return step
        }
        return from
    }

    /** Whether [track]'s latest note is still audible somewhere inside [step]. */
    private fun sounds(track: Int, step: Int, stepsPerSecond: Float): Boolean {
        val tr = song.tracks[track]
        val clip = tr.clip ?: return false
        if (tr.mute || tr.volume <= 0f) return false
        for (back in 0 until 16) {
            val mask = song.steps[currentPattern][track][(step - back + 16) % 16]
            if (mask == 0) continue
            for (pad in 0 until 16) if (mask and (1 shl pad) != 0) {
                // Keys choose their sample when they play; any usable one has the same kind of length.
                val slice = clip.playableSlice(if (tr.mode == MODE_KEYS) tr.root else pad)
                    ?: clip.playableSlice(clip.firstSlice()) ?: continue
                val rate = 2.0.pow((tr.tuneSemis() + if (tr.mode == MODE_KEYS && slice.midi.isFinite())
                    song.keysMidi(clip.pitchCenter, pad) - slice.midi else 0f) / 12.0)
                val length = (slice.length * lerp(0.05f, 1f, tr.length)).toInt()
                val stepLength = SR / stepsPerSecond * rate
                val from = (back * stepLength).toInt()
                val to = minOf(length, ((back + 1) * stepLength).toInt())
                for (i in from until to step 16) {
                    if (abs(clip.pcm.getOrElse(slice.start + i) { 0f }) > .01f) return true
                }
            }
            return false
        }
        return false
    }

    private fun wrapPosition(pos: Float) = pos - floor(pos / 16f) * 16f

    private fun playbackStep(pos: Float): Int {
        val pair = floor(pos / 2f).toInt() * 2
        return (pair + if (pos > pair + (1f + song.swing)) 1 else 0) % 16
    }

    /** FX's XY lane selects video only. Its neutral centre leaves the fallback track visible. */
    fun videoTrackFor(fallback: Int = 0): Int {
        val xy = xyLive[TRACKS].takeIf { it >= 0 } ?: xyNow[TRACKS]
        if (xy >= 0) {
            val x = xyX(xy) - .5f
            val y = xyY(xy) - .5f
            if (x * x + y * y > .0001f) return if (x > 0f) {
                if (y > 0f) 0 else 1
            } else {
                if (y >= 0f) 3 else 2
            }
        }
        val wanted = if (playing && videoTrack in 0 until TRACKS) videoTrack else fallback.coerceIn(0, TRACKS - 1)
        if (song.tracks[wanted].clip != null) return wanted
        // Never leave the screen empty while another track has a picture.
        return song.tracks.indexOfFirst { it.clip != null }.takeIf { it >= 0 } ?: wanted
    }

    /** Live input wins; otherwise what's written into the pattern for this step. */
    /** Android can save on pause while the transport continues until onStop. */
    internal fun flushRecordedFx() = lock.withLock {
        if (playing) recordFxPresses()
    }

    private fun recordFxPresses() {
        val presses = fxContacts.takePresses()
        if (presses == 0) return
        // Late presses go to the following cell of the current pattern.
        // advance() records holds separately at actual step boundaries.
        val starting = startReq || step < 0
        val lane = song.fxSteps[if (starting) chain[0] else currentPattern]
        val target = if (starting) 0 else (musicalPos + .4f).toInt() % 16
        lane[target] = lane[target] or presses
    }

    private fun updateFx() {
        val auto = playing && step >= 0
        for (t in 0..TRACKS) {
            val live = xyLive[t]
            if (auto && xyRecord && live >= 0) song.xySteps[currentPattern][t][step] = live
            xyNow[t] = when {
                live >= 0 -> live
                auto -> song.xySteps[currentPattern][t][step]
                else -> -1
            }
        }
        for (t in 0 until TRACKS) bend[t] = 2.0.pow(xyPitch(xyNow[t]) / 12.0)
        val live = fxContacts.held
        if (auto) recordFxPresses()
        val want = if (auto) live or song.fxSteps[currentPattern][step] else 0
        if (want != activeFx) {
            val delay = 1 shl Fx.DELAY
            if (want and delay != 0 && (activeFx < 0 || activeFx and delay == 0)) videoDelayStart = curFrame
            if (want and filterMask != 0) filterGeneration++
            activeFx = want
            masterFx.engageMask(want, stepSamples)
        }
        effectiveFxMask = want
        effectiveFx = if (want == 0) -1 else want.countTrailingZeroBits()
    }

    /** The playhead in steps: the step index plus the position inside it. Free-running when stopped. */
    private fun stepPos(): Double = if (playing && step >= 0 && curStepLen > 0) {
        step + 1.0 - samplesToNext / curStepLen
    } else {
        freePos += 1.0 / stepSamples
        if (freePos >= 16.0) freePos -= 16.0
        freePos
    }
}

/** The clip position each track's video follows, written by the audio thread and read by the renderer. */
@OptIn(ExperimentalAtomicApi::class)
class VideoPlaybacks {
    private val slots = AtomicArray<VideoPlayback?>(arrayOfNulls(TRACKS))
    fun get(track: Int): VideoPlayback? = slots.loadAt(track)
    fun set(track: Int, value: VideoPlayback?) = slots.storeAt(track, value)
}

/** One UI writer and one audio reader. Pending presses (bits 32–47) are
 * independent of the held pads (bits 0–15) so short taps survive release. */
@OptIn(ExperimentalAtomicApi::class)
private class FxContacts {
    private val state = AtomicLong(0L)
    private val pads = 0xffffL
    private val armed = 1L shl 16
    private val pending = pads shl 32

    val held get() = (state.load() and pads).toInt()
    val recordingMask: Int get() {
        val s = state.load()
        return if (s and armed == 0L) 0 else (s and pads).toInt()
    }

    fun publish(mask: Int, recording: Boolean) {
        val held = mask.toLong() and pads
        do {
            val old = state.load()
            val presses = if (recording) held and old.inv() else 0L
            val flags = if (recording) armed else 0L
            val next = held or flags or (old and pending) or (presses shl 32)
        } while (!state.compareAndSet(old, next))
    }

    fun stopRecording() {
        state.store(state.load() and pads)
    }

    // The audio thread never waits for the UI. A concurrent update preserves
    // pending presses for the next render slice.
    fun takePresses(): Int {
        val s = state.load()
        if (s and pending == 0L || !state.compareAndSet(s, s and pending.inv())) return 0
        return (s ushr 32).toInt()
    }
}
