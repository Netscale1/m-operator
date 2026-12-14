package com.moperator.export

import com.moperator.ffmpeg.mo_export_audio
import com.moperator.ffmpeg.mo_export_close
import com.moperator.ffmpeg.mo_export_open
import com.moperator.ffmpeg.mo_export_video
import com.moperator.platform.File
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSDefaultRunLoopMode
import platform.Foundation.NSRunLoop
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Photos.PHAccessLevelAddOnly
import platform.Photos.PHAsset
import platform.Photos.PHAssetChangeRequest
import platform.Photos.PHAssetCreationRequest
import platform.Photos.PHAuthorizationStatusAuthorized
import platform.Photos.PHAuthorizationStatusLimited
import platform.Photos.PHPhotoLibrary
import platform.QuartzCore.CADisplayLink
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Android's x264/AAC writer (tools/video-encoder), the same pinned build behind a plain C API. */
@OptIn(ExperimentalForeignApi::class)
internal actual class VideoEncoder actual constructor(path: String, width: Int, height: Int) {
    private var handle: COpaquePointer? = mo_export_open(path, width, height) ?: throw IllegalStateException("Cannot open video encoder")
    private val size = width * height

    actual fun video(pixels: IntArray) {
        require(pixels.size == size) { "Invalid video frame" }
        val ok = pixels.usePinned { mo_export_video(handle, it.addressOf(0).reinterpret()) }
        check(ok == 0) { "Cannot encode video frame" }
    }

    actual fun audio(pcm: FloatArray, frames: Int) {
        require(frames in 0..32768 && pcm.size >= frames * 2) { "Invalid export audio" }
        if (frames == 0) return
        val ok = pcm.usePinned { mo_export_audio(handle, it.addressOf(0), frames) }
        check(ok == 0) { "Cannot encode export audio" }
    }

    actual fun close(finish: Boolean) {
        val h = handle ?: return
        handle = null
        check(mo_export_close(h, if (finish) 1 else 0) == 0) { "Cannot finish video export" }
    }
}

/** A Photos library asset. */
actual class SavedVideo(val id: String)

@OptIn(ExperimentalForeignApi::class)
actual object Gallery {
    actual val cacheDir: File get() = File(NSTemporaryDirectory().trimEnd('/'))

    actual suspend fun save(file: File, name: String, started: suspend (SavedVideo) -> Unit): SavedVideo {
        val status = suspendCancellableCoroutine { c ->
            PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { c.resume(it) }
        }
        check(status == PHAuthorizationStatusAuthorized || status == PHAuthorizationStatusLimited) { "No permission to save to Photos" }
        var id: String? = null
        suspendCancellableCoroutine { c: Continuation<Unit> ->
            PHPhotoLibrary.sharedPhotoLibrary().performChanges({
                val request = PHAssetCreationRequest.creationRequestForAssetFromVideoAtFileURL(NSURL.fileURLWithPath(file.pathname))
                id = request?.placeholderForCreatedAsset?.localIdentifier
            }) { ok, error ->
                if (ok) c.resume(Unit) else c.resumeWithException(IllegalStateException(error?.localizedDescription ?: "Could not save to Photos"))
            }
        }
        val saved = SavedVideo(checkNotNull(id) { "Could not save to Photos" })
        started(saved)
        return saved
    }

    actual fun delete(video: SavedVideo) {
        val assets = PHAsset.fetchAssetsWithLocalIdentifiers(listOf(video.id), null)
        if (assets.count.toInt() == 0) return
        PHPhotoLibrary.sharedPhotoLibrary().performChanges({ PHAssetChangeRequest.deleteAssets(assets) }, null)
    }
}

/** One display link for all waiters, paused while nobody waits. */
@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
private class DisplayFrames : NSObject() {
    private val waiters = ArrayList<(Long) -> Unit>()
    private var link: CADisplayLink? = null

    fun wait(resume: (Long) -> Unit) {
        waiters.add(resume)
        val l = link ?: CADisplayLink.displayLinkWithTarget(this, platform.objc.sel_registerName("tick:")).also {
            it.addToRunLoop(NSRunLoop.mainRunLoop, NSDefaultRunLoopMode)
            link = it
        }
        l.paused = false
    }

    fun remove(resume: (Long) -> Unit) { waiters.remove(resume) }

    @ObjCAction
    fun tick(link: CADisplayLink) {
        val time = (link.timestamp * 1e9).toLong()
        val ready = waiters.toList()
        waiters.clear()
        link.paused = true
        for (w in ready) w(time)
    }
}

private val displayFrames by lazy { DisplayFrames() }

@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun nextDisplayFrame(): Long = suspendCancellableCoroutine { c ->
    val resume: (Long) -> Unit = { c.resume(it) }
    dispatch_async(dispatch_get_main_queue()) { displayFrames.wait(resume) }
    c.invokeOnCancellation { dispatch_async(dispatch_get_main_queue()) { displayFrames.remove(resume) } }
}
