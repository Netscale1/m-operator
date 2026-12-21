package com.moperator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.unit.sp

/** The whole app: a cream splash until the project is loaded, then the main screen. */
@Composable
fun App(state: AppState) {
    when {
        !state.ready -> Box(Modifier.fillMaxSize().background(CREAM), contentAlignment = Alignment.Center) {
            Label("M-OPERATOR", 18.sp)
        }
        else -> CompositionLocalProvider(LocalPace provides state.pace) {
            Box(Modifier.fillMaxSize().wakes(state.pace).then(if (state.pace.resting) Modifier else Modifier.keepScreenOn())) {
                MainScreen(state)
            }
        }
    }
}
