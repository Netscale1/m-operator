package com.moperator.export

import com.moperator.platform.File

/** The software H.264/AAC writer: RGBA frames at 30 fps and 48 kHz stereo float audio. */
internal expect class VideoEncoder(path: String, width: Int, height: Int) {
    fun video(pixels: IntArray)
    fun audio(pcm: FloatArray, frames: Int)
    fun close(finish: Boolean)
}

/** A video saved where the user keeps photos and videos. */
expect class SavedVideo

expect object Gallery {
    /** Scratch space for files that are thrown away afterwards. */
    val cacheDir: File
    /** Copies [file] into the gallery; [started] sees the entry before the copy, so a failure can remove it. */
    suspend fun save(file: File, name: String, started: suspend (SavedVideo) -> Unit): SavedVideo
    fun delete(video: SavedVideo)
}

/** Waits for the next display refresh and returns its time in nanoseconds. */
internal expect suspend fun nextDisplayFrame(): Long
