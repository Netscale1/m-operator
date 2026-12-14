package com.moperator.media

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.AudioFormat
import com.moperator.audio.SR
import com.moperator.media.Analyzer.DecodedAudio
import com.moperator.media.Analyzer.FPS
import com.moperator.media.Analyzer.FRAME_W
import com.moperator.media.Analyzer.MAX_SEC
import java.io.File
import java.nio.ByteOrder
import kotlin.math.min

/** Reads a video file's soundtrack and frames with the Android media stack. */
actual object MediaReader {
    private fun MediaFormat.durationUs(): Long? = if (containsKey(MediaFormat.KEY_DURATION)) getLong(MediaFormat.KEY_DURATION) else null

    actual fun decodeAudio(file: File): DecodedAudio {
        val ex = MediaExtractor()
        ex.setDataSource(file.path)
        val ti = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        if (ti == null) {
            ex.release()
            return DecodedAudio(FloatArray(SR * 2), SR)
        }
        ex.selectTrack(ti)
        val fmt = ex.getTrackFormat(ti)
        if (fmt.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm") {
            try {
                val config = requireNotNull(fmt.getByteBuffer("csd-0")) { "Missing AAC configuration" }
                val lead = if (fmt.containsKey(MediaFormat.KEY_ENCODER_DELAY)) fmt.getInteger(MediaFormat.KEY_ENCODER_DELAY).coerceAtLeast(0) else 0
                return FfmpegMedia.decodeAac(ByteArray(config.remaining()).also { config.get(it) }, ExtractorPackets(ex),
                    fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE), fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT), fmt.durationUs(), lead)
            } finally {
                ex.release()
            }
        }
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var enc = AudioFormat.ENCODING_PCM_16BIT
        val out = FloatBuf()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        try {
            while (true) {
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) enc = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                } else if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                    // Discard codec priming before media time zero (AAC commonly starts at -1024 samples).
                    val bytesPerFrame = ch * if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                    val skipFrames = if (info.presentationTimeUs < 0)
                        ((-info.presentationTimeUs * srcRate + 999_999) / 1_000_000).toInt() else 0
                    ob.position(info.offset + minOf(info.size, skipFrames * bytesPerFrame))
                    ob.limit(info.offset + info.size)
                    if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                        val fb = ob.asFloatBuffer()
                        while (fb.hasRemaining()) out.add(fb.get())
                    } else {
                        val sb = ob.asShortBuffer()
                        while (sb.hasRemaining()) out.add(sb.get() / 32768f)
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    if (out.size / ch > srcRate * MAX_SEC) break
                }
            }
        } finally {
            codec.stop()
            codec.release()
            ex.release()
        }
        return FfmpegMedia.decodedAudio(out.toArray(), srcRate, ch, fmt.durationUs(), 0)
    }

    actual fun extractFrames(file: File, durSec: Float, progress: (Float) -> Unit): List<Bitmap> {
        val r = MediaMetadataRetriever()
        var extracted: StoredFrames? = null
        try {
            r.setDataSource(file.path)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return emptyList()
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return emptyList()
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val rawW = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val count = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
            // Container duration can include audio beyond the last video frame.
            val extractor = MediaExtractor()
            val videoFormat = try {
                extractor.setDataSource(file.path)
                (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                    .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            } finally { extractor.release() }
            val videoUs = videoFormat?.let { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) else null }
            val durationUs = videoUs?.takeIf { it > 0 } ?: durMs * 1000
            val fps = (if (count != null && durationUs > 0) (count * 1_000_000.0 / durationUs).toFloat() else
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull())
                ?.takeIf { it.isFinite() && it > 0 } ?: FPS
            val seconds = min(durSec, durationUs / 1_000_000f)
            val wanted = (seconds * fps).toInt().coerceAtLeast(1)
            val frames = StoredFrames.temporary(file.absoluteFile.parentFile!!, fps,
                VideoTail.playableFrames(videoFormat?.getString(MediaFormat.KEY_MIME),
                    videoFormat?.getByteBuffer("csd-0")?.duplicate()?.let { b -> ByteArray(b.remaining()).also { b.get(it) } }, count, fps) ?: Int.MAX_VALUE).also { extracted = it }

            // shortcut: H.264 uses consistent colour conversion; extend when another codec shows a mismatch.
            if (videoFormat?.getString(MediaFormat.KEY_MIME) == "video/avc") {
                val config = (0..1).flatMap { i ->
                    videoFormat.getByteBuffer("csd-$i")?.duplicate()?.let { b -> ByteArray(b.remaining()).also { b.get(it) }.asList() } ?: emptyList()
                }.toByteArray()
                val ex = MediaExtractor()
                try {
                    ex.setDataSource(file.path)
                    ex.selectTrack((0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/avc" })
                    FfmpegMedia.extractAvc(config, videoFormat.getInteger(MediaFormat.KEY_WIDTH), videoFormat.getInteger(MediaFormat.KEY_HEIGHT),
                        rot, ExtractorPackets(ex), wanted, count == null || count <= 0, frames, progress)
                } finally {
                    ex.release()
                }
                return frames
            }

            fun prep(b: Bitmap): Bitmap {
                val portraitRaw = rawH >= rawW
                val needsRotate = (rot == 90 || rot == 270) && (b.height >= b.width) == portraitRaw && rawW != rawH
                val oriented = (rot == 90 || rot == 270) && !needsRotate
                val width = (if (oriented) rawH else rawW).takeIf { it > 0 } ?: b.width
                val height = (if (oriented) rawW else rawH).takeIf { it > 0 } ?: b.height
                val scale = FRAME_W.toFloat() / min(width, height)
                val m = Matrix().apply {
                    postScale(width * scale / b.width, height * scale / b.height)
                    if (needsRotate) postRotate(rot.toFloat())
                }
                val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
                if (out !== b) b.recycle()
                if (out.config == Bitmap.Config.ARGB_8888) return out
                return out.copy(Bitmap.Config.ARGB_8888, false).also { out.recycle() }
            }

            if (count != null && count > 0) {
                val needed = (0 until wanted).map { it.coerceAtMost(count - 1) }
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                val batchSize = (24 * 1024 * 1024L / (rawW.toLong() * rawH * 4).coerceAtLeast(1)).toInt().coerceIn(1, 6)
                var k = 0
                var idx = needed.first()
                while (k < needed.size && idx < count) {
                    val batch = min(batchSize, count - idx)
                    val bmps = runCatching { r.getFramesAtIndex(idx, batch, params) }.getOrNull() ?: break
                    try {
                        for ((j, b) in bmps.withIndex()) {
                            val at = idx + j
                            var prepared: Bitmap? = null
                            try {
                                while (k < needed.size && needed[k] == at) {
                                    val image = prepared ?: prep(b).also { prepared = it }
                                    frames.append(image)
                                    k++
                                }
                            } finally {
                                prepared?.recycle()
                            }
                        }
                    } finally {
                        bmps.forEach { if (!it.isRecycled) it.recycle() }
                    }
                    idx += batch
                    if (k < needed.size && needed[k] > idx) idx = needed[k]
                    progress(k.toFloat() / needed.size)
                }
            }
            if (frames.size < wanted) {
                for (i in frames.size until wanted) {
                    val b = r.getFrameAtTime((i / fps * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST) ?: break
                    val image = prep(b)
                    try { frames.append(image) } finally { image.recycle() }
                    progress(i.toFloat() / wanted)
                }
            }
            return frames
        } catch (e: Exception) {
            extracted?.discardTemporary()
            throw e
        } finally {
            r.release()
        }
    }
}
