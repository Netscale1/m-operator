package com.moperator.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.view.Choreographer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

internal actual class VideoEncoder actual constructor(path: String, width: Int, height: Int) {
    private var handle = NativeVideo.open(path, width, height)
    actual fun video(pixels: IntArray) = NativeVideo.video(handle, pixels)
    actual fun audio(pcm: FloatArray, frames: Int) = NativeVideo.audio(handle, pcm, frames)
    actual fun close(finish: Boolean) {
        val h = handle
        handle = 0
        NativeVideo.close(h, finish)
    }
}

actual class SavedVideo(val uri: Uri)

actual object Gallery {
    /** Set by the activity before anything is exported. */
    lateinit var context: Context

    actual val cacheDir: File get() = context.cacheDir

    actual suspend fun save(file: File, name: String, started: suspend (SavedVideo) -> Unit): SavedVideo {
        val job = currentCoroutineContext()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/M-Operator")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val result = checkNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values))
        started(SavedVideo(result))
        checkNotNull(resolver.openOutputStream(result)).use { output ->
            file.inputStream().use { input ->
                val bytes = ByteArray(64 * 1024)
                while (true) {
                    job.ensureActive()
                    val n = input.read(bytes)
                    if (n < 0) break
                    output.write(bytes, 0, n)
                }
            }
        }
        job.ensureActive()
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        check(resolver.update(result, values, null, null) == 1)
        return SavedVideo(result)
    }

    actual fun delete(video: SavedVideo) {
        context.contentResolver.delete(video.uri, null, null)
    }
}

internal actual suspend fun nextDisplayFrame(): Long = withContext(Dispatchers.Main.immediate) {
    suspendCancellableCoroutine { continuation ->
        val choreographer = Choreographer.getInstance()
        val callback = Choreographer.FrameCallback { continuation.resume(it) }
        choreographer.postFrameCallback(callback)
        continuation.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
    }
}
