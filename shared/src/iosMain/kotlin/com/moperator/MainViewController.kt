@file:OptIn(ExperimentalForeignApi::class)

package com.moperator

import androidx.compose.ui.window.ComposeUIViewController
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.platform.File
import com.moperator.platform.Prefs
import com.moperator.ui.App
import com.moperator.ui.AppState
import com.moperator.ui.loadCanvasFont
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.MainScope
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIViewController

/** The iOS counterpart of MainActivity: same stores, engine and screens, with the app's lifecycle. */
fun MainViewController(): UIViewController {
    loadCanvasFont()
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    val files = File(support).apply { mkdirs() }
    val song = Song()
    val engine = Engine(song)
    val state = AppState(engine, song, ClipStore(File(files, "clips")), ProjectStore(File(files, "projects")), MainScope(), Prefs())
    state.boot()
    engine.start()
    UIApplication.sharedApplication.idleTimerDisabled = true

    val center = NSNotificationCenter.defaultCenter
    val main = NSOperationQueue.mainQueue
    center.addObserverForName(UIApplicationWillResignActiveNotification, null, main) { _ ->
        if (state.ready) state.saveProject()
    }
    center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, main) { _ ->
        state.releaseTouches()
        state.transport(false)
        engine.stop()
    }
    center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, main) { _ -> engine.start() }
    // Like losing audio focus on Android: a call or another app's audio stops the transport.
    center.addObserverForName(AVAudioSessionInterruptionNotification, null, main) { _ -> state.transport(false) }

    // 60 Hz like Android; ProMotion would only change animation sampling.
    return ComposeUIViewController(configure = { enforceStrictPlistSanityCheck = false }) { App(state) }
}
