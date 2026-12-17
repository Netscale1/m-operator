@file:OptIn(ExperimentalForeignApi::class)

package com.moperator.ui

import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.moperator.platform.File
import com.moperator.platform.currentTimeMillis
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerConfigurationAssetRepresentationModeCurrent
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerCameraCaptureMode
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerMediaURL
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** The sensor housing, centred at the top: its top and bottom edges and its width, in points. */
private class Housing(val top: Float, val bottom: Float, val width: Float)

/**
 * Measured from each model's masked screenshot in the simulator. Models sharing a body share a housing:
 * the 393/430 pt Dynamic Island phones (14 Pro to 16 Plus; 1 px wider at 430 pt), the 402/440 pt ones
 * (16 Pro, 17 series), the notch of the iPhone 14 body (13, 14, 16e, 17e) and the 13 mini's, whose 1080 px
 * screen shows 375 pt (2.88 px per point). The older notches (XS to 12 Pro Max) come from the screen masks
 * of Xcode's simulator device types: their depth and their width halfway down.
 */
private val housings: Map<String, Housing> = run {
    val island59 = Housing(11.33f, 48f, 125f)
    val island59Wide = Housing(11.33f, 48f, 125.33f)
    val island62 = Housing(14f, 50.67f, 125.33f)
    val notch = Housing(0f, 33.67f, 159.33f)
    listOf("iPhone15,2", "iPhone15,4", "iPhone16,1", "iPhone17,3").associateWith { island59 } +
        listOf("iPhone15,3", "iPhone15,5", "iPhone16,2", "iPhone17,4").associateWith { island59Wide } +
        listOf("iPhone17,1", "iPhone17,2", "iPhone18,1", "iPhone18,2", "iPhone18,3").associateWith { island62 } +
        ("iPhone18,4" to Housing(20f, 56.67f, 125.33f)) +
        listOf("iPhone14,2", "iPhone14,3", "iPhone14,5", "iPhone14,7", "iPhone14,8", "iPhone17,5", "iPhone18,5").associateWith { notch } +
        ("iPhone14,4" to Housing(0f, 37.5f, 172.22f)) +
        // XS and 11 Pro; XS Max and 11 Pro Max; XR and 11
        listOf("iPhone11,2", "iPhone12,3").associateWith { Housing(0f, 30f, 206.33f) } +
        listOf("iPhone11,4", "iPhone11,6", "iPhone12,5").associateWith { Housing(0f, 30f, 206.67f) } +
        listOf("iPhone11,8", "iPhone12,1").associateWith { Housing(0f, 33f, 227f) } +
        // 12 mini; 12 and 12 Pro; 12 Pro Max
        ("iPhone13,1" to Housing(0f, 34.33f, 224.33f)) +
        listOf("iPhone13,2", "iPhone13,3").associateWith { Housing(0f, 32f, 208f) } +
        ("iPhone13,4" to Housing(0f, 32f, 207.33f))
}

/** The hardware model, such as "iPhone18,1"; the simulator reports the one it simulates. */
@OptIn(ExperimentalForeignApi::class)
private val model: String by lazy {
    platform.Foundation.NSProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] as? String ?: memScoped {
        val name = alloc<platform.posix.utsname>()
        platform.posix.uname(name.ptr)
        name.machine.toKString()
    }
}

/**
 * The housing of this phone. Models not in the table get one from the safe area, which iOS keeps 11.3 pt
 * below a Dynamic Island and 13.3 pt below the notches measured here; older notches are wider.
 */
private fun housing(): Housing? {
    housings[model]?.let { return it }
    val safe = safeTop()
    return when {
        safe < 30f -> null
        safe >= 55f -> Housing(safe - 48f, safe - 11.33f, 125.33f)
        else -> Housing(0f, safe - 13.33f, 209f)
    }
}

/** The Dynamic Island (or notch), as Android reports a display cutout. */
@Composable
actual fun cutoutRects(): List<Rect> {
    val density = LocalDensity.current.density
    val width = LocalWindowInfo.current.containerSize.width.toFloat()
    val h = housing() ?: return emptyList()
    val half = h.width / 2 * density
    return listOf(Rect(width / 2 - half, h.top * density, width / 2 + half, h.bottom * density))
}

/** The sensor housing's safe area, which iOS keeps even with the status bar hidden. */
private fun safeTop(): Float = keyWindow()?.safeAreaInsets?.useContents { top }?.toFloat() ?: 0f

/** Where the housing ends, so the top bar sits just under this model's island or notch. */
@Composable
actual fun cutoutTopPx(): Int = kotlin.math.ceil((housing()?.bottom ?: 0f) * LocalDensity.current.density).toInt()

// Android hides its status and navigation bars, so only the sensor housing is kept clear; the home
// indicator is hidden and overlays the content.
actual fun Modifier.barsPadding(): Modifier = padding(top = safeTop().dp)

actual fun Modifier.mainPadding(): Modifier = this

internal fun keyWindow(): UIWindow? =
    UIApplication.sharedApplication.windows.firstOrNull { (it as UIWindow).isKeyWindow() } as? UIWindow

private fun topController(): UIViewController? {
    var c = keyWindow()?.rootViewController
    while (c?.presentedViewController != null) c = c.presentedViewController
    return c
}

/** Copies a picked or recorded movie into the temporary directory, which Analyzer reads from. */
private fun copyMovie(url: NSURL, prefix: String): File? {
    val target = File(NSTemporaryDirectory().trimEnd('/') + "/${prefix}_${currentTimeMillis()}." + (url.pathExtension ?: "mov").lowercase())
    val ok = platform.Foundation.NSFileManager.defaultManager.copyItemAtURL(url, NSURL.fileURLWithPath(target.pathname), null)
    return if (ok) target else null
}

private class PickerDelegate(val onFile: (File) -> Unit, val onError: (String) -> Unit) : NSObject(), PHPickerViewControllerDelegateProtocol {
    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        picker.dismissViewControllerAnimated(true, null)
        val result = didFinishPicking.firstOrNull() as? PHPickerResult ?: return
        result.itemProvider.loadFileRepresentationForTypeIdentifier("public.movie") { url, error ->
            // The provider deletes its file when this block returns, so copy it first.
            val file = url?.let { copyMovie(it, "import") }
            dispatch_async(dispatch_get_main_queue()) {
                if (file != null) onFile(file) else onError("Could not read that video (${error?.localizedDescription ?: "no file"})")
            }
        }
    }
}

private class CameraDelegate(val onFile: (File) -> Unit, val onError: (String) -> Unit) :
    NSObject(), UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        picker.dismissViewControllerAnimated(true, null)
        val url = didFinishPickingMediaWithInfo[UIImagePickerControllerMediaURL] as? NSURL
        val file = url?.let { copyMovie(it, "cap") }
        if (file != null) onFile(file) else onError("Could not save that video")
    }

    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        picker.dismissViewControllerAnimated(true, null)
    }
}

@Composable
actual fun rememberVideoSources(onFile: (File) -> Unit, onError: (String) -> Unit): VideoSources {
    val file by rememberUpdatedState(onFile)
    val error by rememberUpdatedState(onError)
    return remember {
        val picker = PickerDelegate({ file(it) }, { error(it) })
        val camera = CameraDelegate({ file(it) }, { error(it) })
        VideoSources(
            pick = {
                val config = PHPickerConfiguration().apply {
                    filter = PHPickerFilter.videosFilter
                    selectionLimit = 1
                    // The original file, as Android imports it, rather than a transcoded copy.
                    preferredAssetRepresentationMode = PHPickerConfigurationAssetRepresentationModeCurrent
                }
                val controller = PHPickerViewController(config)
                controller.delegate = picker
                topController()?.presentViewController(controller, true, null)
            },
            record = {
                val source = UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera
                if (!UIImagePickerController.isSourceTypeAvailable(source)) error("No camera available")
                else {
                    val controller = UIImagePickerController()
                    controller.sourceType = source
                    controller.mediaTypes = listOf("public.movie")
                    controller.cameraCaptureMode = UIImagePickerControllerCameraCaptureMode.UIImagePickerControllerCameraCaptureModeVideo
                    controller.delegate = camera
                    topController()?.presentViewController(controller, true, null)
                }
            },
        )
    }
}

/** Roboto at every weight Android's fonts.xml maps, as variations of the bundled variable font. */
private val roboto by lazy {
    val bytes = com.moperator.platform.Assets.read("Roboto-Regular.ttf")
    androidx.compose.ui.text.font.FontFamily((100..900 step 100).map { w ->
        androidx.compose.ui.text.platform.Font("Roboto-$w", bytes, androidx.compose.ui.text.font.FontWeight(w),
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)))
    })
}

actual val PlainFont: androidx.compose.ui.text.font.FontFamily
    @Composable get() = roboto

/**
 * Per-char letter spacing that turns SkParagraph's advances (unhinted at the exact size, kerned everywhere)
 * into Minikin's: whole pixels at the floored size, kerned inside words, the spacing scaled by that size
 * and half of it taken off each end. A span per char is slow for long text, which instead gets Android's
 * line breaks for [maxWidth] and one spacing per line that ends each line where Android does.
 */
actual fun androidSpaced(text: String, font: String, size: TextUnit, spacing: TextUnit, density: Density, maxWidth: Int): AnnotatedString {
    val metrics = com.moperator.gfx.AndroidMetrics.of(font)
    if (metrics == null || !size.isSp || !(spacing.isSp || spacing.value == 0f)) return AnnotatedString(text)
    val scale = density.density * density.fontScale
    val px = size.value * scale
    val ppem = metrics.ppem(px)
    val skia = metrics.linear(text, px)
    val android = metrics.advances(text, ppem).also { a -> for (i in a.indices) if (a[i].isNaN() || skia[i].isNaN()) a[i] = skia[i] }
    val letter = spacing.value / size.value * ppem
    if (text.length > LONG_TEXT && maxWidth != Int.MAX_VALUE) return wrapped(text, android, skia, letter, scale, maxWidth)
    return buildAnnotatedString {
        append(text)
        var start = 0
        var current = Float.NaN
        for (i in 0..text.length) {
            val extra = if (i == text.length) Float.NaN else {
                val fix = if (android[i].isNaN()) 0f else android[i] - skia[i]
                (fix + letter - (if (i == 0) letter / 2 else 0f) - (if (i == text.length - 1) letter / 2 else 0f)) / scale
            }
            if (i == text.length || extra != current) {
                if (i > start) addStyle(SpanStyle(letterSpacing = TextUnit(current, TextUnitType.Sp)), start, i)
                start = i
                current = extra
            }
        }
    }
}

private const val LONG_TEXT = 500

/** Greedy breaks after spaces and after hyphens before letters, as Android's simple strategy makes them. */
private fun wrapped(text: String, android: FloatArray, skia: FloatArray, letter: Float, scale: Float, maxWidth: Int) = buildAnnotatedString {
    fun advance(i: Int) = (if (android[i].isNaN()) 0f else android[i]) + letter
    fun breakAfter(i: Int) = text[i] == ' ' || (text[i] == '-' && i + 1 < text.length && text[i + 1].isLetter())
    // Each line as [start, end) with its visible end before trailing spaces.
    val lines = ArrayList<IntArray>()
    var start = 0
    while (start <= text.length) {
        var end = start
        var lastBreak = -1
        while (end < text.length && text[end] != '\n') {
            var visible = end
            while (visible >= start && text[visible] == ' ') visible--
            val inked = (start..visible).sumOf { advance(it).toDouble() }.toFloat() - letter / 2
            if (inked > maxWidth && end > start) {
                end = if (lastBreak >= start) lastBreak + 1 else end
                break
            }
            if (breakAfter(end)) lastBreak = end
            end++
        }
        var visible = end - 1
        while (visible >= start && text[visible] == ' ') visible--
        lines.add(intArrayOf(start, end, visible + 1))
        start = if (end < text.length && text[end] == '\n') end + 1 else end
        if (end == text.length) break
    }
    for ((n, line) in lines.withIndex()) {
        val (from, to, inkEnd) = line
        val lineStart = length
        append(text, from, to)
        val count = inkEnd - from
        // Spacing that lands the line's last glyph where Android puts it.
        val target = (from until inkEnd - 1).sumOf { advance(it).toDouble() } - letter / 2
        val own = (from until inkEnd - 1).sumOf { (if (skia[it].isNaN()) 0f else skia[it]).toDouble() }
        val each = if (count > 1) ((target - own) / (count - 1)).toFloat() else letter
        if (length > lineStart) addStyle(SpanStyle(letterSpacing = TextUnit(each / scale, TextUnitType.Sp)), lineStart, length)
        if (n < lines.size - 1) append('\n')
    }
}

/** FFmpeg is linked statically here, export uses Apple's encoders, and Skia and Android's fonts ship inside the app. */
actual val platformNotices = Notices(
    listOf(
        "COMPOSE MULTIPLATFORM AND SKIKO" to "JetBrains s.r.o. and the Android Open Source Project",
        "ROBOTO AND DROID SANS MONO" to "Google Inc.",
        "YAMNET" to "The TensorFlow Authors",
        "KOTLIN STANDARD LIBRARY" to "JetBrains s.r.o. and Kotlin Programming Language contributors",
    ),
    listOf("FFMPEG AND X264" to listOf("FFMPEG-NOTICE-IOS.txt", "FFMPEG-LICENSE.txt", "VIDEO-ENCODER-NOTICE-IOS.txt", "VIDEO-ENCODER-LICENSE.txt"),
        "SKIA" to listOf("SKIA-LICENSE.txt")),
)
