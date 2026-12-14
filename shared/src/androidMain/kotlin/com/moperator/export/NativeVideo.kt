package com.moperator.export

/** Pinned software codecs keep export independent of the phone's hardware encoder. */
internal object NativeVideo {
    init { System.loadLibrary("moperator-video") }
    external fun open(path: String, width: Int, height: Int): Long
    external fun video(handle: Long, pixels: IntArray)
    external fun audio(handle: Long, pcm: FloatArray, frames: Int)
    external fun close(handle: Long, finish: Boolean)
}
