package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.gfx.createBitmap
import com.moperator.gfx.recycle
import com.moperator.gfx.writePixels
import com.moperator.media.Analyzer.DecodedAudio
import com.moperator.media.Analyzer.FRAME_W
import com.moperator.media.Analyzer.MAX_SEC
import com.moperator.platform.File
import com.moperator.platform.path
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusFailed
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVLinearPCMIsNonInterleaved
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMAudioFormatDescriptionGetStreamBasicDescription
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.CMSampleBufferGetFormatDescription
import platform.CoreMedia.CMSampleBufferGetImageBuffer
import platform.CoreVideo.CVPixelBufferGetBaseAddressOfPlane
import platform.CoreVideo.CVPixelBufferGetBytesPerRowOfPlane
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.Foundation.NSURL
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The platform decoders for codecs the FFmpeg bridge does not cover (HEVC video, non-AAC audio), as Android
 * falls back to MediaCodec and MediaMetadataRetriever for them.
 */
@OptIn(ExperimentalForeignApi::class)
internal object AvReader {
    private fun track(file: File, type: String?): Pair<AVAssetReader, AVAssetTrack>? {
        val asset = AVURLAsset(NSURL.fileURLWithPath(file.path), null)
        val track = asset.tracksWithMediaType(type!!).firstOrNull() as? AVAssetTrack ?: return null
        val reader = AVAssetReader(asset, null)
        return reader to track
    }

    /** Float PCM at the track's own rate; AVFoundation already trims the priming the edit list describes. */
    fun decodeAudio(file: File, durationUs: Long?): DecodedAudio? {
        val (reader, track) = track(file, AVMediaTypeAudio) ?: return null
        val output = AVAssetReaderTrackOutput(track, mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatLinearPCM, AVLinearPCMBitDepthKey to 32, AVLinearPCMIsFloatKey to true,
            AVLinearPCMIsNonInterleaved to false, AVLinearPCMIsBigEndianKey to false))
        reader.addOutput(output)
        check(reader.startReading()) { "Could not read the audio track" }
        val out = FloatBuf()
        var rate = 0
        var channels = 0
        while (true) {
            val sample = output.copyNextSampleBuffer() ?: break
            try {
                if (rate == 0) CMAudioFormatDescriptionGetStreamBasicDescription(CMSampleBufferGetFormatDescription(sample))?.pointed?.let {
                    rate = it.mSampleRate.roundToInt(); channels = it.mChannelsPerFrame.toInt()
                }
                val block = CMSampleBufferGetDataBuffer(sample) ?: continue
                val bytes = CMBlockBufferGetDataLength(block).toInt()
                val samples = FloatArray(bytes / 4)
                samples.usePinned { CMBlockBufferCopyDataBytes(block, 0u, (samples.size * 4).toULong(), it.addressOf(0)) }
                out.add(samples, 0)
            } finally {
                CFRelease(sample)
            }
            if (channels > 0 && out.size / channels > rate * MAX_SEC) break
        }
        check(reader.status != AVAssetReaderStatusFailed) { "Audio decoding failed: ${reader.error?.localizedDescription}" }
        reader.cancelReading()
        return FfmpegMedia.decodedAudio(out.toArray(), rate, channels, durationUs, 0)
    }

    /** The first [wanted] frames in presentation order, scaled and rotated. */
    fun extractFrames(file: File, rotation: Int, wanted: Int, frames: StoredFrames, progress: (Float) -> Unit) {
        val (reader, track) = track(file, AVMediaTypeVideo) ?: return
        // The decoder's own YUV, converted below.
        val output = AVAssetReaderTrackOutput(track, mapOf<Any?, Any?>("PixelFormatType" to kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange))
        output.alwaysCopiesSampleData = false
        reader.addOutput(output)
        check(reader.startReading()) { "Could not read the video track" }
        try {
            while (frames.size < wanted) {
                val sample = output.copyNextSampleBuffer() ?: break
                try {
                    val image = CMSampleBufferGetImageBuffer(sample) ?: continue
                    CVPixelBufferLockBaseAddress(image, kCVPixelBufferLock_ReadOnly)
                    val raw = try {
                        val w = CVPixelBufferGetWidth(image).toInt()
                        val h = CVPixelBufferGetHeight(image).toInt()
                        val luma = CVPixelBufferGetBaseAddressOfPlane(image, 0u)!!.reinterpret<UByteVar>()
                        val lumaStride = CVPixelBufferGetBytesPerRowOfPlane(image, 0u).toInt()
                        val chroma = CVPixelBufferGetBaseAddressOfPlane(image, 1u)!!.reinterpret<UByteVar>()
                        val chromaStride = CVPixelBufferGetBytesPerRowOfPlane(image, 1u).toInt()
                        val pixels = IntArray(w * h)
                        for (y in 0 until h) for (x in 0 until w) {
                            val c = (y / 2) * chromaStride + (x / 2) * 2
                            pixels[y * w + x] = argb(luma[y * lumaStride + x].toInt(), chroma[c].toInt(), chroma[c + 1].toInt())
                        }
                        prepare(pixels, w, h, rotation)
                    } finally {
                        CVPixelBufferUnlockBaseAddress(image, kCVPixelBufferLock_ReadOnly)
                    }
                    try { frames.append(raw) } finally { raw.recycle() }
                    progress(frames.size.toFloat() / wanted)
                } finally {
                    CFRelease(sample)
                }
            }
            check(reader.status != AVAssetReaderStatusFailed) { "Video decoding failed: ${reader.error?.localizedDescription}" }
        } finally {
            reader.cancelReading()
        }
        if (frames.size in 1 until wanted) {
            val last = frames[frames.size - 1]
            while (frames.size < wanted) frames.append(last)
        }
    }

    /**
     * libyuv's BT.601 limited-range YUV to RGB with nearest chroma, which Android's frame retriever applies
     * whatever matrix the stream declares (measured on BT.709-tagged HEVC as well).
     */
    private fun argb(y: Int, u: Int, v: Int): Int {
        val y1 = (y * 0x0101 * 18997) ushr 16
        val b = ((y1 + u * 129 - 129 * 128 - 1160) shr 6).coerceIn(0, 255)
        val g = ((y1 - (u * 25 + v * 52) + 25 * 128 + 52 * 128 - 1160) shr 6).coerceIn(0, 255)
        val r = ((y1 + v * 102 - 102 * 128 - 1160) shr 6).coerceIn(0, 255)
        return (255 shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Scales the short side to [FRAME_W] with Skia's legacy bilinear filter (4-bit subpixel weights, truncated),
     * which Android's Bitmap.createBitmap uses for this, then applies a quarter turn for portrait recordings.
     */
    private fun prepare(src: IntArray, sw: Int, sh: Int, rotation: Int): Bitmap {
        val scale = FRAME_W.toFloat() / min(sw, sh)
        val w = (sw * scale).roundToInt()
        val h = (sh * scale).roundToInt()
        fun taps(size: Int, srcSize: Int) = Array(size) { i ->
            val f = floor((i + 0.5) * srcSize / size * 65536).toLong() - 0x8000
            val i0 = (f shr 16).toInt()
            intArrayOf(i0.coerceIn(0, srcSize - 1), (i0 + 1).coerceIn(0, srcSize - 1), ((f shr 12) and 15).toInt())
        }
        val xs = taps(w, sw)
        val ys = taps(h, sh)
        val scaled = IntArray(w * h)
        for (y in 0 until h) {
            val (r0, r1, sy) = ys[y]
            for (x in 0 until w) {
                val (c0, c1, sx) = xs[x]
                val a00 = src[r0 * sw + c0]; val a01 = src[r0 * sw + c1]
                val a10 = src[r1 * sw + c0]; val a11 = src[r1 * sw + c1]
                val w11 = sx * sy; val w01 = 16 * sx - w11; val w10 = 16 * sy - w11; val w00 = 256 - 16 * sx - 16 * sy + w11
                var out = 0
                for (shift in intArrayOf(0, 8, 16, 24)) {
                    val c = ((a00 ushr shift and 255) * w00 + (a01 ushr shift and 255) * w01 +
                        (a10 ushr shift and 255) * w10 + (a11 ushr shift and 255) * w11) shr 8
                    out = out or (c shl shift)
                }
                scaled[y * w + x] = out
            }
        }
        if ((rotation != 90 && rotation != 270) || w == h) return createBitmap(w, h).also { it.writePixels(scaled) }
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (rotation == 90) out[x * h + (h - 1 - y)] = scaled[y * w + x]
            else out[(w - 1 - x) * h + y] = scaled[y * w + x]
        }
        return createBitmap(h, w).also { it.writePixels(out) }
    }
}
