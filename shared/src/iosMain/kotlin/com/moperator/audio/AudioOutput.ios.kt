@file:OptIn(ExperimentalForeignApi::class)

package com.moperator.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSError
import platform.Foundation.NSLog
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSourceNode
import platform.AVFAudio.setActive
import platform.AVFAudio.setPreferredIOBufferDuration
import platform.AVFAudio.setPreferredSampleRate

actual class AudioOutput actual constructor(private val block: Int, private val render: (FloatArray, Int) -> Unit) {
    private var engine: AVAudioEngine? = null
    // Rendered in fixed blocks like the Android thread; the device asks for whatever size it likes.
    private val buf = FloatArray(block * 2)
    private var used = block
    private var logged = false

    actual fun start() {
        if (engine != null) return
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, null)
        session.setPreferredSampleRate(SR.toDouble(), null)
        session.setPreferredIOBufferDuration(block.toDouble() / SR, null)
        session.setActive(true, null)

        val format = AVAudioFormat(standardFormatWithSampleRate = SR.toDouble(), channels = 2u)
        val node = AVAudioSourceNode(format) { _, _, frames, list ->
            val buffers = list!!.pointed.mBuffers
            val left = buffers[0].mData!!.reinterpret<FloatVar>()
            val right = buffers[1].mData!!.reinterpret<FloatVar>()
            for (i in 0 until frames.toInt()) {
                if (used == block) {
                    render(buf, block)
                    used = 0
                }
                left[i] = buf[used * 2]
                right[i] = buf[used * 2 + 1]
                used++
            }
            if (!logged) { logged = true; NSLog("M-Operator audio: rendering %d frames per callback", frames.toInt()) }
            0
        }
        val e = AVAudioEngine()
        e.attachNode(node)
        e.connect(node, e.mainMixerNode, format)
        e.prepare()
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            if (!e.startAndReturnError(error.ptr)) NSLog("M-Operator audio: engine did not start: %@", error.value?.localizedDescription ?: "")
        }
        engine = e
    }

    actual fun stop() {
        engine?.stop()
        engine = null
    }
}
