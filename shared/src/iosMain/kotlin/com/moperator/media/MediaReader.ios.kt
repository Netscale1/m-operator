package com.moperator.media

import com.moperator.audio.SR
import com.moperator.gfx.Bitmap
import com.moperator.media.Analyzer.DecodedAudio
import com.moperator.media.Analyzer.FPS
import com.moperator.platform.File
import com.moperator.platform.parentFile
import com.moperator.platform.readBytes
import kotlin.math.min

/**
 * Reads a video file's soundtrack and frames on iOS with the same demuxing rules and FFmpeg decoders as
 * the Android build.
 */
actual object MediaReader {
    actual fun decodeAudio(file: File): DecodedAudio {
        val mp4 = Mp4(file.readBytes())
        val track = mp4.audio
        if (track?.format == "mp4a" && track.audioConfig != null) return FfmpegMedia.decodeAac(track.audioConfig!!, Mp4Packets(mp4, track, annexB = false),
            track.sampleRate, track.channels, track.durationUs, if (track.hasEdit) track.encoderDelay else 0)
        return AvReader.decodeAudio(file, track?.durationUs) ?: DecodedAudio(FloatArray(SR * 2), SR)
    }

    actual fun extractFrames(file: File, durSec: Float, progress: (Float) -> Unit): List<Bitmap> {
        val mp4 = Mp4(file.readBytes())
        val video = mp4.video ?: return emptyList()
        val count = video.count
        val durationUs = video.durationUs.takeIf { it > 0 } ?: (mp4.durationMs * 1000)
        val fps = (if (count > 0 && durationUs > 0) (count * 1_000_000.0 / durationUs).toFloat() else null)
            ?.takeIf { it.isFinite() && it > 0 } ?: FPS
        val seconds = min(durSec, durationUs / 1_000_000f)
        val wanted = (seconds * fps).toInt().coerceAtLeast(1)
        val frames = StoredFrames.temporary(file.parentFile!!, fps,
            VideoTail.playableFrames(video.mime, video.csd0, count, fps) ?: Int.MAX_VALUE)
        try {
            // H.264 uses consistent colour conversion through FFmpeg; other codecs use the platform decoder, as on Android.
            if (video.mime == "video/avc") FfmpegMedia.extractAvc((video.csd0 ?: ByteArray(0)) + (video.csd1 ?: ByteArray(0)), video.width, video.height,
                video.rotation, Mp4Packets(mp4, video, annexB = true), wanted, count <= 0, frames, progress)
            else AvReader.extractFrames(file, video.rotation, wanted, frames, progress)
            return frames
        } catch (e: Throwable) {
            frames.discardTemporary()
            throw e
        }
    }
}
