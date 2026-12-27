package com.moperator

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.moperator.ui.Fold
import com.moperator.ui.LocalFold
import com.moperator.audio.Engine
import com.moperator.audio.Song
import com.moperator.media.ClipStore
import com.moperator.media.ProjectStore
import com.moperator.ui.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private companion object {
        // Accessed only from the main thread. A recreated Activity can have a new process.
        var firstLaunch = true
    }

    private val song = Song()
    private lateinit var engine: Engine
    private lateinit var state: AppState
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val audioFocus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { if (it < 0) state.transport(false) }
            .build()
    }

    private val fold = mutableStateOf<Fold?>(null)

    /** Phones and the outer screen of a foldable stay upright; tablets and open foldables turn freely. */
    private fun applyOrientation(config: Configuration) {
        val wanted = if (config.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        if (requestedOrientation != wanted) requestedOrientation = wanted
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyOrientation(resources.configuration)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                    // Only a horizontal hinge bent part way, as on a table, changes the layout.
                    fold.value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull {
                        it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL
                    }?.let { Fold(it.bounds.top.toFloat(), it.bounds.bottom.toFloat()) }
                }
            }
        }
        com.moperator.platform.Assets.manager = assets
        com.moperator.export.Gallery.context = applicationContext
        com.moperator.ui.loadCanvasFont()
        enableEdgeToEdge()

        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // Card swipes start at the screen edges. With the bars hidden, Android honours an
        // exclusion of the whole window except the home gesture area, so an edge swipe stays
        // in the app instead of turning into Back once the transient bars have appeared.
        window.decorView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            ViewCompat.setSystemGestureExclusionRects(view, listOf(Rect(0, 0, view.width, view.height)))
        }
        val store = ClipStore(File(filesDir, "clips"))
        audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it > 0 }
            ?.let { com.moperator.audio.AudioHardware.burst = it }
        engine = Engine(song)
        state = AppState(engine, song, store, ProjectStore(File(filesDir, "projects")), lifecycleScope, com.moperator.platform.Prefs(applicationContext))
        volumeControlStream = AudioManager.STREAM_MUSIC

        state.boot(startOnFirstPattern = firstLaunch || savedInstanceState?.getBoolean("suspendedLink") == true)

        setContent {
            // Keep the current screen and transport unchanged on system Back.
            BackHandler {}
            CompositionLocalProvider(LocalFold provides fold.value) { com.moperator.ui.App(state) }
        }
    }

    override fun onStart() {
        super.onStart()
        engine.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (state.ready && state.busy != "LOADING") {
            outState.putBoolean("suspendedLink", state.sequenceSuspended && state.linkMode)
        }
    }

    override fun onPause() {
        super.onPause()
        if (state.ready) {
            firstLaunch = false
            state.saveProject()
        }
    }

    override fun onResume() {
        super.onResume()
        audioManager.requestAudioFocus(audioFocus)
    }

    override fun onStop() {
        super.onStop()
        state.releaseTouches()
        state.transport(false)
        engine.stop()
    }

    override fun onDestroy() {
        audioManager.abandonAudioFocusRequest(audioFocus)
        super.onDestroy()
    }
}
