package com.moperator.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBarsPadding
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.moperator.media.Analyzer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
actual fun cutoutRects(): List<Rect> =
    LocalView.current.rootWindowInsets?.displayCutout?.boundingRects.orEmpty().map {
        Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat())
    }

private object CaptureClip : ActivityResultContracts.CaptureVideo() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).putExtra(MediaStore.EXTRA_DURATION_LIMIT, Analyzer.MAX_SEC)
}

@Composable
actual fun rememberVideoSources(onFile: (File) -> Unit, onError: (String) -> Unit): VideoSources {
    val onFile by rememberUpdatedState(onFile)
    val onError by rememberUpdatedState(onError)
    val ctx = LocalContext.current
    var picked by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked = it }
    LaunchedEffect(picked) {
        val uri = picked ?: return@LaunchedEffect
        val file = File(ctx.cacheDir, "import_${System.currentTimeMillis()}.mp4")
        try {
            withContext(Dispatchers.IO) {
                checkNotNull(ctx.contentResolver.openInputStream(uri)).use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
            }
            onFile(file)
        } catch (e: kotlinx.coroutines.CancellationException) {
            file.delete()
            throw e
        } catch (e: Exception) {
            file.delete()
            picked = null
            onError("Could not read that video (${e.javaClass.simpleName})")
        }
    }
    // RECORD WITH CAMERA: the phone's own camera app films; the clip comes back here
    val shot = remember { File(ctx.cacheDir, "cap.mp4") }
    val camera = rememberLauncherForActivityResult(CaptureClip) { ok ->
        if (ok && shot.length() > 0) {
            val file = File(ctx.cacheDir, "cap_${System.currentTimeMillis()}.mp4")
            if (shot.renameTo(file)) {
                onFile(file)
            } else onError("Could not save that video")
        }
    }
    return remember(picker, camera) {
        VideoSources(
            pick = { picker.launch(arrayOf("video/*")) },
            record = {
                try {
                    if (shot.exists() && !shot.delete()) {
                        onError("Could not prepare the video file")
                    } else {
                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot)
                        camera.launch(uri)
                    }
                } catch (e: android.content.ActivityNotFoundException) {
                    onError("No camera app available")
                } catch (e: SecurityException) {
                    onError("Camera access denied")
                } catch (e: IllegalArgumentException) {
                    onError("Could not prepare the video file")
                }
            },
        )
    }
}

actual val PlainFont: androidx.compose.ui.text.font.FontFamily
    @Composable get() = androidx.compose.ui.text.font.FontFamily.SansSerif

@Composable
actual fun cutoutTopPx(): Int =
    WindowInsets.displayCutout.getTop(androidx.compose.ui.platform.LocalDensity.current)

actual fun androidx.compose.ui.Modifier.barsPadding(): androidx.compose.ui.Modifier = systemBarsPadding()

actual fun androidx.compose.ui.Modifier.mainPadding(): androidx.compose.ui.Modifier = systemBarsPadding()

actual fun androidSpaced(text: String, font: String, size: androidx.compose.ui.unit.TextUnit, spacing: androidx.compose.ui.unit.TextUnit,
    density: androidx.compose.ui.unit.Density, maxWidth: Int) = androidx.compose.ui.text.AnnotatedString(text)

actual val platformNotices = Notices(
    listOf(
        "ANDROIDX CORE, ACTIVITY, LIFECYCLE" to "The Android Open Source Project",
        "JETPACK COMPOSE" to "The Android Open Source Project",
        "YAMNET AND LITERT" to "The TensorFlow Authors",
        "KOTLIN STANDARD LIBRARY" to "JetBrains s.r.o. and Kotlin Programming Language contributors",
    ),
    listOf("FFMPEG AND X264" to listOf("FFMPEG-NOTICE.txt", "FFMPEG-LICENSE.txt", "VIDEO-ENCODER-NOTICE.txt", "VIDEO-ENCODER-LICENSE.txt")),
)
