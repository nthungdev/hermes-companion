package com.hermes.mobile.ui.theme

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The label color of an outlined button on [container]. Material 3 draws it in `onSurfaceVariant`, which is
 * tuned for plain surfaces and falls to about 2:1 on an accent or error container. There it takes the
 * container's own on-color instead.
 */
fun ColorScheme.outlinedButtonLabelOn(container: Color): Color = when (container) {
    primaryContainer -> onPrimaryContainer
    secondaryContainer -> onSecondaryContainer
    tertiaryContainer -> onTertiaryContainer
    errorContainer -> onErrorContainer
    else -> onSurfaceVariant
}

/** Outlined button colors for a button placed on [container], such as a tinted card. */
@Composable
fun outlinedButtonColorsOn(container: Color): ButtonColors =
    ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.outlinedButtonLabelOn(container))

/** The main action of a screen, such as Send or New chat: the action fill of [HermesRoles]. */
@Composable
fun actionButtonColors(): ButtonColors = with(HermesTheme.roles) {
    ButtonDefaults.buttonColors(containerColor = action, contentColor = onAction)
}
