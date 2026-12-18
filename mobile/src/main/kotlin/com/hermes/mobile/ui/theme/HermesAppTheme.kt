package com.hermes.mobile.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Implemented by the application so every activity reads the same live Appearance settings. */
interface AppearanceHost {
    /** Null until the store has been read once. */
    val appearanceSettings: StateFlow<AppearanceSettings?>
}

private val DefaultAppearance = MutableStateFlow<AppearanceSettings?>(AppearanceSettings())

/**
 * Activity-level theme: collects the stored Appearance settings, applies [HermesTheme], and makes the
 * status and navigation bar icons follow the resolved light or dark mode.
 */
@Composable
fun HermesAppTheme(host: AppearanceHost?, content: @Composable () -> Unit) {
    val settings by (host?.appearanceSettings ?: DefaultAppearance).collectAsStateWithLifecycle()
    HermesTheme(settings = settings ?: AppearanceSettings()) {
        SystemBarsFollowTheme()
        content()
    }
}

/** Transparent edge-to-edge bars whose icons are dark on a light theme and light on a dark theme. */
@Composable
fun SystemBarsFollowTheme() {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val dark = LocalHermesDarkTheme.current
    DisposableEffect(activity, dark) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
        )
        onDispose {}
    }
}
