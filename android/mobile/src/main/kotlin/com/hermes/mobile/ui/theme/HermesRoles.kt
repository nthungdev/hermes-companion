package com.hermes.mobile.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Exact phone and status color literals mapped from `design/tokens/hermes.tokens.json`.
 * Verified against the JSON source by `design/check_native_tokens.py`.
 */
internal object HermesTokenColors {
    // phone.* (Midnight dark)
    val PhoneBackground = Color(0xFF060725)
    val PhoneSidebar = Color(0xFF0E1032)
    val PhonePanel = Color(0xFF1C1D43)
    val PhoneSeparator = Color(0xFF2B2D57)
    val PhoneSelection = Color(0xFF252957)
    val PhoneText = Color(0xFFF4F4FF)
    val PhoneSecondary = Color(0xFFB4BCFF)
    val PhoneAction = Color(0xFF3035EE)
    val PhoneOnAction = Color(0xFFFFFFFF)
    val PhoneFocus = Color(0xFF949CFF)

    // light.*
    val LightBackground = Color(0xFFFBFAFF)
    val LightSidebar = Color(0xFFEFEFFA)
    val LightPanel = Color(0xFFFFFFFF)
    val LightSeparator = Color(0xFFE6E5F4)
    val LightSelection = Color(0xFFDEDFFF)
    val LightText = Color(0xFF191932)
    val LightSecondary = Color(0xFF4B4B6E)
    val LightAction = Color(0xFF3F40CC)
    val LightOnAction = Color(0xFFFFFFFF)
    val LightFocus = Color(0xFF3F40CC)

    // status.* (Dark mode, independent of presets and dynamic wallpaper seed)
    val StatusPending = Color(0xFFFFCB9F)
    val StatusWorking = Color(0xFFB4BCFF)
    val StatusReview = Color(0xFF81E1BF)
    val StatusHeld = Color(0xFFC4C4D3)
    val StatusWarning = Color(0xFFFFBD91)
    val StatusBadge = Color(0xFFFFC285)
    val StatusOnBadge = Color(0xFF352009)

    // dayStatus.* (Light mode, independent of presets and dynamic wallpaper seed)
    val DayStatusPending = Color(0xFF804108)
    val DayStatusWorking = Color(0xFF3F40CC)
    val DayStatusReview = Color(0xFF00624B)
    val DayStatusHeld = Color(0xFF4B4B6E)
    val DayStatusWarning = Color(0xFF982E13)
    val DayStatusBadge = Color(0xFFFFC285)
    val DayStatusOnBadge = Color(0xFF352009)
}

/**
 * Semantic task and alert status categories. Always pair each color with [label] (never color alone).
 */
enum class HermesStatusKind(val label: String) {
    NeedsInput("Needs input"),
    Working("Working"),
    ReadyForReview("Ready for review"),
    OnHold("On hold"),
    Error("Error"),
}

/**
 * Fixed status colors mapped from `status.*` (dark) and `dayStatus.*` (light) in
 * `design/tokens/hermes.tokens.json`. Independent of accent presets and dynamic color seeds.
 */
@Immutable
data class HermesStatusRoles(
    val needsInput: Color,
    val working: Color,
    val readyForReview: Color,
    val onHold: Color,
    val error: Color,
    val badge: Color,
    val onBadge: Color,
) {
    fun colorFor(kind: HermesStatusKind): Color = when (kind) {
        HermesStatusKind.NeedsInput -> needsInput
        HermesStatusKind.Working -> working
        HermesStatusKind.ReadyForReview -> readyForReview
        HermesStatusKind.OnHold -> onHold
        HermesStatusKind.Error -> error
    }

    val all: List<Pair<HermesStatusKind, Color>>
        get() = listOf(
            HermesStatusKind.NeedsInput to needsInput,
            HermesStatusKind.Working to working,
            HermesStatusKind.ReadyForReview to readyForReview,
            HermesStatusKind.OnHold to onHold,
            HermesStatusKind.Error to error,
        )

    companion object {
        val Dark = HermesStatusRoles(
            needsInput = HermesTokenColors.StatusPending,
            working = HermesTokenColors.StatusWorking,
            readyForReview = HermesTokenColors.StatusReview,
            onHold = HermesTokenColors.StatusHeld,
            error = HermesTokenColors.StatusWarning,
            badge = HermesTokenColors.StatusBadge,
            onBadge = HermesTokenColors.StatusOnBadge,
        )
        val Light = HermesStatusRoles(
            needsInput = HermesTokenColors.DayStatusPending,
            working = HermesTokenColors.DayStatusWorking,
            readyForReview = HermesTokenColors.DayStatusReview,
            onHold = HermesTokenColors.DayStatusHeld,
            error = HermesTokenColors.DayStatusWarning,
            badge = HermesTokenColors.DayStatusBadge,
            onBadge = HermesTokenColors.DayStatusOnBadge,
        )

        fun forMode(dark: Boolean): HermesStatusRoles = if (dark) Dark else Light
    }
}

/** Corner radii mapped from `radius.*` in `design/tokens/hermes.tokens.json`. */
@Immutable
data class HermesRoleRadii(
    val small: Dp = 10.dp,
    val row: Dp = 14.dp,
    val panel: Dp = 18.dp,
    val sheet: Dp = 24.dp,
    val dock: Dp = 28.dp,
)

/**
 * Control dimensions mapped from `control.*` in `design/tokens/hermes.tokens.json`.
 * Platform conversion: web preview `control.target` is 44px; Android enforces a 48.dp minimum touch target.
 */
@Immutable
data class HermesRoleControls(
    val target: Dp = 48.dp,
    val primary: Dp = 48.dp,
    val avatar: Dp = 36.dp,
    val profile: Dp = 52.dp,
)

/** Motion durations mapped from `motion.*` in `design/tokens/hermes.tokens.json`. */
@Immutable
data class HermesRoleMotion(
    val feedbackMs: Int = 180,
    val enterMs: Int = 300,
)

/**
 * Typography roles mapped from `family.*` and `size.*` in `design/tokens/hermes.tokens.json`.
 * Platform conversion: `Georgia, serif` maps to [FontFamily.Serif], `system-ui` to [FontFamily.Default],
 * and `ui-monospace, monospace` to [FontFamily.Monospace]. All sizes use `sp` with a 12.sp floor so
 * system font scaling works everywhere.
 */
@Immutable
data class HermesRoleTypography(
    val readingFamily: FontFamily = FontFamily.Serif,
    val systemFamily: FontFamily = FontFamily.Default,
    val codeFamily: FontFamily = FontFamily.Monospace,
    val display: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = readingFamily, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Normal),
    ),
    val greeting: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = readingFamily, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Normal),
    ),
    val title: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = readingFamily, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Normal),
    ),
    val largeReading: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = readingFamily, fontSize = 21.sp, lineHeight = 29.sp, fontWeight = FontWeight.Normal),
    ),
    val reading: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = readingFamily, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Normal),
    ),
    val body: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = systemFamily, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    ),
    val label: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = systemFamily, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    ),
    val metadata: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = codeFamily, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
    ),
    val code: TextStyle = enforceMinTextSize(
        TextStyle(fontFamily = codeFamily, fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    ),
) {
    val all: List<TextStyle>
        get() = listOf(display, greeting, title, largeReading, reading, body, label, metadata, code)

    companion object {
        val Default = HermesRoleTypography()
    }
}

internal fun enforceMinTextSize(style: TextStyle): TextStyle {
    if (!style.fontSize.isSp || style.fontSize.value >= MinTextSize.value) return style
    val factor = MinTextSize.value / style.fontSize.value
    return style.copy(
        fontSize = MinTextSize,
        lineHeight = if (style.lineHeight.isSp) (style.lineHeight.value * factor).sp else style.lineHeight,
    )
}

/**
 * Stable design role contract exposed through [LocalHermesRoles] and `HermesTheme.roles`.
 * Downstream screens read semantic roles here instead of raw color literals or preview CSS.
 */
@Immutable
data class HermesRoles(
    val dark: Boolean,
    val background: Color,
    val sidebar: Color,
    val panel: Color,
    val separator: Color,
    /** Filled background for selected list rows and navigation items. Never add a leading border stripe. */
    val selectedFill: Color,
    val onSelectedFill: Color,
    val selectedSupporting: Color,
    val text: Color,
    val secondary: Color,
    val action: Color,
    val onAction: Color,
    val focusRing: Color,
    val status: HermesStatusRoles,
    val spacing: HermesSpacing = HermesSpacing(),
    val radii: HermesRoleRadii = HermesRoleRadii(),
    val controls: HermesRoleControls = HermesRoleControls(),
    val motion: HermesRoleMotion = HermesRoleMotion(),
    val typography: HermesRoleTypography = HermesRoleTypography.Default,
) {
    companion object {
        val Midnight = HermesRoles(
            dark = true,
            background = HermesTokenColors.PhoneBackground,
            sidebar = HermesTokenColors.PhoneSidebar,
            panel = HermesTokenColors.PhonePanel,
            separator = HermesTokenColors.PhoneSeparator,
            selectedFill = HermesTokenColors.PhoneSelection,
            onSelectedFill = HermesTokenColors.PhoneText,
            selectedSupporting = HermesTokenColors.PhoneSecondary,
            text = HermesTokenColors.PhoneText,
            secondary = HermesTokenColors.PhoneSecondary,
            action = HermesTokenColors.PhoneAction,
            onAction = HermesTokenColors.PhoneOnAction,
            focusRing = HermesTokenColors.PhoneFocus,
            status = HermesStatusRoles.Dark,
        )

        val Light = HermesRoles(
            dark = false,
            background = HermesTokenColors.LightBackground,
            sidebar = HermesTokenColors.LightSidebar,
            panel = HermesTokenColors.LightPanel,
            separator = HermesTokenColors.LightSeparator,
            selectedFill = HermesTokenColors.LightSelection,
            onSelectedFill = HermesTokenColors.LightText,
            selectedSupporting = HermesTokenColors.LightSecondary,
            text = HermesTokenColors.LightText,
            secondary = HermesTokenColors.LightSecondary,
            action = HermesTokenColors.LightAction,
            onAction = HermesTokenColors.LightOnAction,
            focusRing = HermesTokenColors.LightFocus,
            status = HermesStatusRoles.Light,
        )

        val PureBlack = Midnight.copy(
            background = HermesPalette.Black,
            sidebar = HermesPalette.BlackContainerLow,
            panel = HermesPalette.BlackContainer,
            separator = HermesPalette.BlackContainerHigh,
        )

        /** The token palette of the default Hermes preset. Pure black applies in dark mode only. */
        fun forMode(dark: Boolean, pureBlack: Boolean): HermesRoles = when {
            dark && pureBlack -> PureBlack
            dark -> Midnight
            else -> Light
        }
    }
}

val LocalHermesRoles = staticCompositionLocalOf { HermesRoles.Midnight }

/**
 * Maps [AppearanceSettings] and the resolved Material 3 [scheme] onto [HermesRoles].
 * The default Hermes preset uses the exact JSON token palettes; other presets and dynamic color
 * follow [scheme] for surfaces, selection, action, and focus while keeping [HermesStatusRoles] fixed.
 */
internal fun resolveHermesRoles(
    scheme: ColorScheme,
    settings: AppearanceSettings,
    dark: Boolean,
    dynamicActive: Boolean = settings.colors is ColorSource.Dynamic && supportsDynamicColor,
): HermesRoles {
    val usesHermesDefault = !dynamicActive && settings.presetOrDefault == AccentPreset.HERMES
    if (usesHermesDefault) return HermesRoles.forMode(dark, settings.pureBlack)
    val status = HermesStatusRoles.forMode(dark)
    return HermesRoles(
        dark = dark,
        background = scheme.background,
        sidebar = scheme.surfaceContainerLow,
        panel = scheme.surfaceContainer,
        separator = scheme.outlineVariant,
        selectedFill = scheme.secondaryContainer,
        onSelectedFill = scheme.onSecondaryContainer,
        selectedSupporting = scheme.onSecondaryContainer,
        text = scheme.onSurface,
        secondary = scheme.onSurfaceVariant,
        action = scheme.primary,
        onAction = scheme.onPrimary,
        focusRing = scheme.primary,
        status = status,
    )
}

/**
 * Highlights a selected row or navigation item with a filled background only, without a left stripe.
 */
fun Modifier.hermesSelectedFill(
    selected: Boolean,
    fill: Color,
    shape: Shape = RoundedCornerShape(14.dp),
): Modifier = if (selected) this.background(fill, shape) else this

/**
 * Draws a visible keyboard/D-pad focus ring outside the element bounds without shifting layout.
 * [offset] is the transparent gap between the element edge and the inner edge of the stroke
 * (matching CSS `outline-offset`), so the centered [Stroke] path sits at `offset + width / 2`.
 */
fun Modifier.hermesFocusRing(
    focused: Boolean,
    color: Color,
    shape: Shape = RoundedCornerShape(14.dp),
    width: Dp = 2.dp,
    offset: Dp = 2.dp,
): Modifier = if (!focused) {
    this
} else {
    drawWithContent {
        drawContent()
        val strokePx = width.toPx()
        val offsetPx = offset.toPx()
        val centerOutsetPx = offsetPx + strokePx / 2f
        when (val base = shape.createOutline(size, layoutDirection, this)) {
            is Outline.Rounded -> {
                val r = base.roundRect
                val expanded = RoundRect(
                    left = r.left - centerOutsetPx,
                    top = r.top - centerOutsetPx,
                    right = r.right + centerOutsetPx,
                    bottom = r.bottom + centerOutsetPx,
                    topLeftCornerRadius = expandCorner(r.topLeftCornerRadius, centerOutsetPx),
                    topRightCornerRadius = expandCorner(r.topRightCornerRadius, centerOutsetPx),
                    bottomRightCornerRadius = expandCorner(r.bottomRightCornerRadius, centerOutsetPx),
                    bottomLeftCornerRadius = expandCorner(r.bottomLeftCornerRadius, centerOutsetPx),
                )
                drawOutline(
                    outline = Outline.Rounded(expanded),
                    color = color,
                    style = Stroke(width = strokePx),
                )
            }
            else -> {
                val outset = Size(size.width + centerOutsetPx * 2f, size.height + centerOutsetPx * 2f)
                val outline = shape.createOutline(outset, layoutDirection, this)
                translate(left = -centerOutsetPx, top = -centerOutsetPx) {
                    drawOutline(
                        outline = outline,
                        color = color,
                        style = Stroke(width = strokePx),
                    )
                }
            }
        }
    }
}

private fun expandCorner(radius: CornerRadius, deltaPx: Float): CornerRadius =
    if (radius.x > 0f || radius.y > 0f) {
        CornerRadius((radius.x + deltaPx).coerceAtLeast(0f), (radius.y + deltaPx).coerceAtLeast(0f))
    } else {
        radius
    }

/**
 * Renders a status role with a dot indicator and mandatory text label so color is never the sole cue.
 */
@Composable
fun HermesStatusLabel(
    status: HermesStatusKind,
    modifier: Modifier = Modifier,
    text: String = status.label,
    roles: HermesRoles = LocalHermesRoles.current,
) {
    val color = roles.status.colorFor(status)
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape),
        )
        Text(
            text = text.uppercase(),
            style = roles.typography.metadata,
            color = color,
        )
    }
}

/**
 * Deterministic placeholder companion portrait for new chats and onboarding.
 * Never bundles the preview PNG asset. When [faded] is true, edges dissolve softly into the ground.
 */
@Composable
fun HermesPortrait(
    modifier: Modifier = Modifier,
    faded: Boolean = true,
    contentDescription: String? = null,
    roles: HermesRoles = LocalHermesRoles.current,
) {
    val a11y = if (contentDescription != null) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            this.role = Role.Image
        }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(a11y)
            .then(
                if (faded) {
                    Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                } else {
                    Modifier
                },
            ),
    ) {
        PlaceholderArtworkCanvas(
            roles = roles,
            modifier = Modifier.fillMaxSize(),
            faded = faded,
        )
    }
}

/**
 * Circular placeholder avatar crop for top bar and settings triggers.
 * Requires a non-null [contentDescription] for screen reader clarity even when artwork is stylized.
 */
@Composable
fun HermesAvatarCrop(
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = LocalHermesRoles.current.controls.avatar,
    borderColor: Color = LocalHermesRoles.current.separator,
    borderWidth: Dp = 1.dp,
    roles: HermesRoles = LocalHermesRoles.current,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(roles.panel, CircleShape)
            .border(borderWidth, borderColor, CircleShape)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                this.role = Role.Image
            },
    ) {
        PlaceholderArtworkCanvas(
            roles = roles,
            modifier = Modifier.fillMaxSize(),
            faded = false,
            zoomedForAvatar = true,
        )
    }
}

@Composable
private fun PlaceholderArtworkCanvas(
    roles: HermesRoles,
    modifier: Modifier,
    faded: Boolean,
    zoomedForAvatar: Boolean = false,
) {
    val backdrop = roles.panel
    val glow = roles.action
    val highlight = roles.secondary
    val accent = roles.focusRing
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = if (zoomedForAvatar) h * 0.44f else h * 0.46f
        val minDim = minOf(w, h)

        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glow.copy(alpha = 0.65f), backdrop),
                center = Offset(cx, cy),
                radius = minDim * 0.62f,
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(highlight.copy(alpha = 0.55f), Color.Transparent),
                center = Offset(cx - minDim * 0.14f, cy - minDim * 0.16f),
                radius = minDim * 0.36f,
            ),
            radius = minDim * 0.36f,
            center = Offset(cx - minDim * 0.14f, cy - minDim * 0.16f),
        )

        // Abstract geometric companion crest (head arc + shoulder curve, placeholder only).
        val headRadius = minDim * if (zoomedForAvatar) 0.22f else 0.16f
        val headCenter = Offset(cx, cy - minDim * 0.08f)
        val shoulders = Path().apply {
            val baseY = h * 0.96f
            val neckY = headCenter.y + headRadius * 0.85f
            val spread = minDim * if (zoomedForAvatar) 0.48f else 0.38f
            moveTo(cx - spread, baseY)
            cubicTo(
                cx - spread * 0.82f,
                neckY + minDim * 0.06f,
                cx - headRadius * 0.6f,
                neckY,
                cx,
                neckY,
            )
            cubicTo(
                cx + headRadius * 0.6f,
                neckY,
                cx + spread * 0.82f,
                neckY + minDim * 0.06f,
                cx + spread,
                baseY,
            )
            close()
        }
        drawPath(path = shoulders, color = glow.copy(alpha = 0.82f))
        drawCircle(color = highlight.copy(alpha = 0.92f), radius = headRadius, center = headCenter)
        drawCircle(
            color = accent.copy(alpha = 0.55f),
            radius = headRadius * 1.48f,
            center = headCenter,
            style = Stroke(width = (minDim * 0.018f).coerceAtLeast(1.5f)),
        )

        if (faded) {
            drawRect(
                brush = Brush.radialGradient(
                    0.0f to Color.Black,
                    0.42f to Color.Black.copy(alpha = 0.92f),
                    0.72f to Color.Black.copy(alpha = 0.42f),
                    0.96f to Color.Transparent,
                    center = Offset(cx, h * 0.48f),
                    radius = minDim * 0.52f,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}
