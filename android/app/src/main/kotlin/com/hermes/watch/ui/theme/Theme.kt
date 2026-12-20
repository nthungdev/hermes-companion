package com.hermes.watch.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

/** High contrast dark palette: pure black background, white text, bright accents. */
val HermesColorScheme = ColorScheme(
    primary = Color(0xFFA8C7FF),
    primaryDim = Color(0xFF8AB0F5),
    primaryContainer = Color(0xFF1F3A66),
    onPrimary = Color(0xFF00172F),
    onPrimaryContainer = Color(0xFFE3ECFF),
    secondary = Color(0xFFFFD07A),
    secondaryDim = Color(0xFFE8B65E),
    secondaryContainer = Color(0xFF4A3608),
    onSecondary = Color(0xFF221600),
    onSecondaryContainer = Color(0xFFFFEFD2),
    tertiary = Color(0xFF8FE3B0),
    tertiaryDim = Color(0xFF74C996),
    tertiaryContainer = Color(0xFF0F4529),
    onTertiary = Color(0xFF00210F),
    onTertiaryContainer = Color(0xFFD5FBE2),
    surfaceContainerLow = Color(0xFF141414),
    surfaceContainer = Color(0xFF1E1E1E),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFE0E0E0),
    outline = Color(0xFF9E9E9E),
    outlineVariant = Color(0xFF5E5E5E),
    background = Color.Black,
    onBackground = Color.White,
    error = Color(0xFFFF9C8F),
    errorDim = Color(0xFFE8857A),
    errorContainer = Color(0xFF5C1A12),
    onError = Color(0xFF2D0500),
    onErrorContainer = Color(0xFFFFDAD4),
)

@Composable
fun HermesTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = HermesColorScheme, content = content)
}
