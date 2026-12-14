package com.moperator.media

import com.moperator.gfx.Bitmap
import com.moperator.platform.File

/** The platform's video file reading: the soundtrack as float samples, and the frames as images. */
expect object MediaReader {
    fun decodeAudio(file: File): Analyzer.DecodedAudio
    fun extractFrames(file: File, durSec: Float, progress: (Float) -> Unit): List<Bitmap>
}
