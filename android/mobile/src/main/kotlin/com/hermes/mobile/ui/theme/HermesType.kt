package com.hermes.mobile.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One sans family for UI and titles (the system font) and one monospace face for code, commands and tool names. */
object HermesFonts {
    val Sans: FontFamily = FontFamily.Default
    val Mono: FontFamily = FontFamily.Monospace
}

/** The smallest text size anywhere in the app, mono metadata included. */
val MinTextSize: TextUnit = 12.sp

/** The M3 scale in sp, with the 11sp label raised to the 12sp floor. */
val HermesTypography: Typography = Typography().let { base ->
    base.copy(
        labelSmall = base.labelSmall.copy(fontSize = MinTextSize, lineHeight = 16.sp),
    )
}

/** Small 8dp (chips, code blocks), medium 12dp (buttons), large 16dp (cards), extra large 28dp (composer, sheets). */
val HermesShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Spacing tokens. Touch targets never shrink below [touchTarget]. */
@Immutable
data class HermesSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val rowMinHeight: Dp = 72.dp,
    val rowPaddingHorizontal: Dp = 16.dp,
    val rowPaddingVertical: Dp = 12.dp,
    val cardGap: Dp = 12.dp,
    val touchTarget: Dp = 48.dp,
)

val LocalHermesSpacing = staticCompositionLocalOf { HermesSpacing() }

/** Multiplier for chat message text, from [ChatTextSize]. */
val LocalChatTextScale = staticCompositionLocalOf { 1f }

/** Theme accessors that M3 does not cover. */
object HermesTheme {
    val roles: HermesRoles
        @Composable @ReadOnlyComposable get() = LocalHermesRoles.current

    val spacing: HermesSpacing
        @Composable @ReadOnlyComposable get() = LocalHermesSpacing.current

    val statusColors: HermesStatusColors
        @Composable @ReadOnlyComposable get() = LocalHermesStatusColors.current

    /** A selected list row: its fill and the colors of its text. */
    val selectedItem: SelectedItemColors
        @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.selectedItemColors()

    /** Monospace style for code blocks, commands and tool names. Never below [MinTextSize]. */
    val code: TextStyle
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography.bodySmall.copy(fontFamily = HermesFonts.Mono)
}

/** Scales a chat message style by the Appearance chat text size. */
@Composable
@ReadOnlyComposable
fun TextStyle.forChat(): TextStyle = scaledBy(LocalChatTextScale.current)

internal fun TextStyle.scaledBy(scale: Float): TextStyle {
    if (scale == 1f || !fontSize.isSp) return this
    // Small text never goes under the 12sp floor; its line height keeps the same ratio to the size.
    val size = (fontSize.value * scale).coerceAtLeast(MinTextSize.value)
    val factor = size / fontSize.value
    return copy(
        fontSize = size.sp,
        lineHeight = if (lineHeight.isSp) (lineHeight.value * factor).sp else lineHeight,
    )
}
