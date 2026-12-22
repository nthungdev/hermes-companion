package com.hermes.mobile.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.hermesFocusRing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Morning brief presentation block for verified routine outputs.
 * Artwork uses deterministic Canvas shapes derived solely from [roles] (no bundled preview PNGs).
 * A suggestion link only scrolls to or opens a matching verified request; it never authorizes an action.
 */
@Composable
internal fun BriefHeaderSection(
    metadata: BriefMetadata,
    artwork: BriefArtwork,
    roles: HermesRoles,
    hasLinkedRequest: Boolean,
    onReviewLinkedRequest: (RequestKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = roles.spacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("brief-section"),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            metadata.dateLabel?.takeIf { it.isNotBlank() }?.let { date ->
                Text(
                    text = date.uppercase(),
                    style = roles.typography.metadata,
                    color = roles.secondary,
                )
            }
            if (!metadata.greetingName.isNullOrBlank()) {
                val greeting = buildAnnotatedString {
                    append("Good morning, ")
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = roles.secondary)) {
                        append("${metadata.greetingName}.")
                    }
                }
                Text(
                    text = greeting,
                    style = roles.typography.greeting,
                    color = roles.text,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }

        if (artwork != BriefArtwork.NONE) {
            BriefArtworkBanner(
                artwork = artwork,
                roles = roles,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .clip(RoundedCornerShape(roles.radii.panel))
                    .testTag("brief-artwork-${artwork.name.lowercase()}"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            metadata.summaryTitle?.takeIf { it.isNotBlank() }?.let { title ->
                Text(
                    text = title,
                    style = roles.typography.title,
                    color = roles.text,
                    modifier = Modifier.semantics { heading() },
                )
            }
            metadata.summaryLead?.takeIf { it.isNotBlank() }?.let { lead ->
                Text(
                    text = lead,
                    style = roles.typography.reading.forChat(),
                    color = roles.text,
                )
            }
        }

        val linkedKey = metadata.linkedRequestKey
        if (linkedKey != null && hasLinkedRequest) {
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            TextButton(
                onClick = { onReviewLinkedRequest(linkedKey) },
                interactionSource = interaction,
                modifier = Modifier
                    .heightIn(min = roles.controls.target)
                    .hermesFocusRing(
                        focused = focused,
                        color = roles.focusRing,
                        shape = RoundedCornerShape(roles.radii.small),
                    )
                    .testTag("brief-review-link"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CalendarToday,
                    contentDescription = null,
                    tint = roles.secondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(spacing.sm))
                Text(
                    text = metadata.linkedActionLabel,
                    style = roles.typography.label,
                    color = roles.secondary,
                )
                Spacer(Modifier.size(spacing.xs))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = roles.secondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun BriefArtworkBanner(
    artwork: BriefArtwork,
    roles: HermesRoles,
    modifier: Modifier = Modifier,
) {
    val isSunrise = artwork == BriefArtwork.SUNRISE
    val skyTop = if (isSunrise) roles.secondary.copy(alpha = 0.42f) else roles.background
    val skyMid = if (isSunrise) roles.status.needsInput.copy(alpha = 0.55f) else roles.sidebar
    val skyLow = if (isSunrise) roles.status.badge.copy(alpha = 0.48f) else roles.action.copy(alpha = 0.36f)
    val orbColor = if (isSunrise) roles.status.badge else roles.text.copy(alpha = 0.90f)
    val haloColor = if (isSunrise) roles.status.needsInput.copy(alpha = 0.45f) else roles.secondary.copy(alpha = 0.25f)
    val ridgeColors = if (isSunrise) {
        listOf(
            roles.status.needsInput.copy(alpha = 0.40f),
            roles.secondary.copy(alpha = 0.48f),
            roles.action.copy(alpha = 0.55f),
            roles.panel.copy(alpha = 0.92f),
        )
    } else {
        listOf(
            roles.focusRing.copy(alpha = 0.40f),
            roles.action.copy(alpha = 0.48f),
            roles.separator.copy(alpha = 0.85f),
            roles.panel,
        )
    }
    val birdColor = if (isSunrise) roles.text.copy(alpha = 0.55f) else roles.secondary.copy(alpha = 0.65f)
    val waterReflection = if (isSunrise) roles.status.badge.copy(alpha = 0.38f) else roles.secondary.copy(alpha = 0.26f)

    Box(modifier = modifier.background(roles.panel)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val orbCenter = Offset(w * 0.60f, h * 0.36f)
            val orbRadius = minOf(w, h) * 0.14f

            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to skyTop,
                    0.42f to skyMid,
                    0.60f to skyLow,
                    1.0f to roles.panel,
                ),
            )

            // Sun or moon halo.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(haloColor, Color.Transparent),
                    center = orbCenter,
                    radius = orbRadius * 3.1f,
                ),
                radius = orbRadius * 3.1f,
                center = orbCenter,
            )
            drawCircle(
                color = orbColor,
                radius = orbRadius,
                center = orbCenter,
            )

            if (!isSunrise) {
                // Sparse star field derived deterministically for Moonlight.
                val stars = listOf(
                    0.12f to 0.14f, 0.24f to 0.22f, 0.33f to 0.11f, 0.45f to 0.19f,
                    0.76f to 0.13f, 0.84f to 0.24f, 0.91f to 0.16f, 0.18f to 0.34f,
                )
                stars.forEachIndexed { idx, (sx, sy) ->
                    drawCircle(
                        color = roles.text.copy(alpha = 0.45f + (idx % 3) * 0.16f),
                        radius = (1.5f + (idx % 2)).dp.toPx(),
                        center = Offset(w * sx, h * sy),
                    )
                }
            }

            // Layered mountain inlet ridges.
            ridgeColors.forEachIndexed { layer, color ->
                val path = Path()
                val baseOffset = h * (0.44f + layer * 0.085f)
                val amp = h * (0.09f - layer * 0.012f)
                val step = 12f
                path.moveTo(0f, h)
                var x = 0f
                while (x <= w + step) {
                    val norm = x / w
                    val valley = abs(norm - 0.60f) * (0.28f + layer * 0.06f)
                    val wave = sin((norm * (3.2 + layer) + layer * 0.9) * PI).toFloat() * amp * 0.5f +
                        cos((norm * (7.0 + layer * 1.4)) * PI).toFloat() * amp * 0.18f
                    val y = (baseOffset - h * valley * 0.45f + wave).coerceIn(h * 0.28f, h * 0.92f)
                    path.lineTo(x, y)
                    x += step
                }
                path.lineTo(w, h)
                path.close()
                drawPath(path = path, color = color)
            }

            // Soft water reflection shimmer below the sun/moon.
            val flecks = listOf(
                Triple(0.00f, 0.72f, 0.24f),
                Triple(0.03f, 0.76f, 0.16f),
                Triple(-0.04f, 0.80f, 0.30f),
                Triple(0.02f, 0.85f, 0.22f),
                Triple(-0.02f, 0.90f, 0.36f),
                Triple(0.06f, 0.94f, 0.18f),
            )
            flecks.forEachIndexed { i, (shift, normY, widthFactor) ->
                val fy = h * normY
                val centerX = orbCenter.x + w * shift
                val halfSpan = orbRadius * (0.45f + widthFactor * 2.2f)
                drawLine(
                    color = waterReflection.copy(alpha = (0.34f - i * 0.03f).coerceAtLeast(0.12f)),
                    start = Offset(centerX - halfSpan, fy),
                    end = Offset(centerX + halfSpan, fy),
                    strokeWidth = (1.6f + (i % 2) * 0.5f).dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Minimal distant silhouettes for sunrise.
            if (isSunrise) {
                listOf(
                    Triple(0.28f, 0.29f, 8.dp.toPx()),
                    Triple(0.34f, 0.24f, 6.dp.toPx()),
                    Triple(0.40f, 0.27f, 5.dp.toPx()),
                ).forEach { (bx, by, span) ->
                    val cx = w * bx
                    val cy = h * by
                    val bird = Path().apply {
                        moveTo(cx - span, cy - span * 0.25f)
                        quadraticTo(cx - span * 0.35f, cy - span * 0.45f, cx, cy)
                        quadraticTo(cx + span * 0.35f, cy - span * 0.45f, cx + span, cy - span * 0.25f)
                    }
                    drawPath(bird, color = birdColor, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }
}
