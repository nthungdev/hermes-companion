package com.hermes.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Colors for a selected list row, such as the session open next to the chat. Every text on the row, the
 * title and its supporting lines, uses [label] or [supporting], never the ground's onSurfaceVariant, so the
 * row keeps 4.5:1 on its fill in every preset and mode.
 */
@Immutable
data class SelectedItemColors(val container: Color, val label: Color, val supporting: Color)

fun ColorScheme.selectedItemColors(): SelectedItemColors =
    SelectedItemColors(container = secondaryContainer, label = onSecondaryContainer, supporting = onSecondaryContainer)
