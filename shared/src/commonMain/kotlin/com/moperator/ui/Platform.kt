package com.moperator.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.moperator.platform.File

/** The display cutouts (camera holes, notches) in pixels. */
@Composable
expect fun cutoutRects(): List<Rect>

/** The display cutout's depth from the top edge in pixels. */
@Composable
expect fun cutoutTopPx(): Int

/** Insets of the system bars, which Android hides in immersive mode; on iOS only the sensor housing at the top. */
expect fun Modifier.barsPadding(): Modifier

/** The main screen's insets: its top bar steps around the cutout itself, so iOS adds none. */
expect fun Modifier.mainPadding(): Modifier

/** Where a new clip comes from: the video library, or the device's camera. */
class VideoSources(val pick: () -> Unit, val record: () -> Unit)

/** [onFile] receives a local copy of the chosen or recorded video. */
@Composable
expect fun rememberVideoSources(onFile: (File) -> Unit, onError: (String) -> Unit): VideoSources

/** Android's sans-serif (Roboto) for plain labels; iOS bundles the same font. */
expect val PlainFont: androidx.compose.ui.text.font.FontFamily
    @Composable get

/**
 * [text] spaced so Compose lays it out glyph for glyph as on Android: [font] names the face ("michroma" or
 * "roboto400"…), [size] and [spacing] are the style's font size and letter spacing, [maxWidth] the width in px
 * it wraps to (Int.MAX_VALUE when it does not matter). Android returns it as is.
 */
expect fun androidSpaced(text: String, font: String, size: androidx.compose.ui.unit.TextUnit, spacing: androidx.compose.ui.unit.TextUnit,
    density: androidx.compose.ui.unit.Density, maxWidth: Int = Int.MAX_VALUE): androidx.compose.ui.text.AnnotatedString

/** What this platform's build includes, for the licenses page. */
class Notices(
    /** Apache 2.0 components as (name, copyright holder). */
    val apache: List<Pair<String, String>>,
    /** Further sections as (heading, asset files shown one after another). */
    val sections: List<Pair<String, List<String>>>,
)

expect val platformNotices: Notices

/** A fold across the window while the device is half open, in pixels from the top of the window. */
data class Fold(val top: Float, val bottom: Float)

/** The horizontal hinge of a half-open foldable; null when flat, folded or not foldable. */
val LocalFold = androidx.compose.runtime.compositionLocalOf<Fold?> { null }
