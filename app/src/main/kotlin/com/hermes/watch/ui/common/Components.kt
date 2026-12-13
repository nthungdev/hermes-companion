package com.hermes.watch.ui.common

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import android.app.Activity
import android.app.RemoteInput
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScrollProgress
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.lazy.ResponsiveTransformationSpec
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.input.RemoteInputIntentHelper
import kotlin.math.roundToInt

/**
 * Standard scrolling screen: [ScreenScaffold] around a rotary-aware [TransformingLazyColumn].
 * Items receive the shared [TransformationSpec] so they shrink and fade at the round edges.
 */
@Composable
fun ScreenList(
    modifier: Modifier = Modifier,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: TransformingLazyColumnScope.(TransformationSpec) -> Unit,
) {
    val listState = rememberTransformingLazyColumnState()
    val defaultSpec = rememberTransformationSpec()
    // Wear Material uses its own no-op spec when Reduce motion is enabled.
    val spec = if (defaultSpec is ResponsiveTransformationSpec) {
        remember(defaultSpec) { ScreenListTransformationSpec(defaultSpec) }
    } else {
        defaultSpec
    }
    if (edgeButton != null) {
        ScreenScaffold(scrollState = listState, modifier = modifier, edgeButton = edgeButton) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
                content(spec)
            }
        }
    } else {
        ScreenScaffold(scrollState = listState, modifier = modifier) { padding ->
            TransformingLazyColumn(state = listState, contentPadding = padding, modifier = Modifier.fillMaxSize()) {
                content(spec)
            }
        }
    }
}

@Immutable
internal class ScreenListTransformationSpec(
    private val delegate: TransformationSpec,
) : TransformationSpec by delegate {
    override fun GraphicsLayerScope.applyContainerTransformation(
        scrollProgress: TransformingLazyColumnItemScrollProgress,
    ) {
        with(delegate) { applyContainerTransformation(scrollProgress) }
        skipOpaqueOffscreenBuffer()
    }

    override fun GraphicsLayerScope.applyContentTransformation(
        scrollProgress: TransformingLazyColumnItemScrollProgress,
    ) {
        with(delegate) { applyContentTransformation(scrollProgress) }
        skipOpaqueOffscreenBuffer()
    }

    private fun GraphicsLayerScope.skipOpaqueOffscreenBuffer() {
        if (alpha == 1f && compositingStrategy == CompositingStrategy.Offscreen) {
            // Offscreen also clips to the layer bounds. Keep that clip when drawing directly.
            clip = true
            compositingStrategy = CompositingStrategy.Auto
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is ScreenListTransformationSpec && delegate == other.delegate)

    override fun hashCode(): Int = delegate.hashCode()
}

/** Caches [SurfaceTransformation] for this item scope and [spec] across recompositions. */
@Composable
fun TransformingLazyColumnItemScope.rememberSurfaceTransformation(spec: TransformationSpec): SurfaceTransformation =
    remember(this, spec) { SurfaceTransformation(spec) }

/** Share of the list width kept clear on each side of plain text, so line ends stay off the bezel. */
const val ROUND_SAFE_INSET_FRACTION = 0.11f

/**
 * Horizontal inset of [ROUND_SAFE_INSET_FRACTION] of the available width on each side. Computed
 * from the constraints, so it follows the screen size without reading the configuration.
 */
fun Modifier.roundSafeHorizontalPadding(): Modifier = layout { measurable, constraints ->
    val inset = (constraints.maxWidth * ROUND_SAFE_INSET_FRACTION).roundToInt()
    val placeable = measurable.measure(constraints.offset(horizontal = -2 * inset))
    layout(constraints.constrainWidth(placeable.width + 2 * inset), placeable.height) {
        placeable.place(inset, 0)
    }
}

/**
 * For items in a [TransformingLazyColumn] that are not Material surfaces (plain text, rows of icon
 * buttons). Applies the list's transformation, so the item shrinks and fades near the top and bottom
 * of the round screen like the buttons and cards around it, and keeps a round-safe side inset.
 */
fun Modifier.roundSafeItem(scope: TransformingLazyColumnItemScope, spec: TransformationSpec): Modifier =
    this
        .fillMaxWidth()
        .transformedHeight(scope, spec)
        .graphicsLayer {
            with(scope) {
                val progress = scrollProgress
                with(spec) {
                    applyContainerTransformation(progress)
                    applyContentTransformation(progress)
                }
            }
        }
        .roundSafeHorizontalPadding()

/**
 * Adds [extra] to the start and end of a component's default content padding. Full-width buttons
 * and cards use it so their text keeps clear of the bezel when they sit low or high on the screen.
 */
@Composable
fun PaddingValues.widened(extra: Dp): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction) + extra,
        top = calculateTopPadding(),
        end = calculateEndPadding(direction) + extra,
        bottom = calculateBottomPadding(),
    )
}

/** Live microphone level bars, newest on the right. */
@Composable
fun Waveform(levels: List<Float>, color: Color, modifier: Modifier = Modifier, bars: Int = 24) {
    Canvas(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .semantics { contentDescription = "Microphone level" },
    ) {
        val visibleCount = levels.size.coerceAtMost(bars)
        val leadingEmpty = bars - visibleCount
        val startIndex = levels.size - visibleCount
        val slot = size.width / bars
        val barWidth = slot * 0.6f
        for (i in 0 until bars) {
            val level = if (i < leadingEmpty) 0f else levels[startIndex + (i - leadingEmpty)]
            val h = (size.height * (0.12f + 0.88f * level)).coerceAtMost(size.height)
            drawRoundRect(
                color = color.copy(alpha = 0.45f + 0.55f * level),
                topLeft = Offset(i * slot + (slot - barWidth) / 2, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2, barWidth / 2),
            )
        }
    }
}

/**
 * Launches the Wear text input activity (voice dictation, keyboard, or handwriting) and
 * returns a function that opens it with the given label.
 */
@Composable
fun rememberTextInput(onResult: (String) -> Unit): (label: String) -> Unit {
    val callback = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        val text = RemoteInput.getResultsFromIntent(data)?.getCharSequence(TEXT_INPUT_KEY)?.toString()
        if (!text.isNullOrBlank()) callback.value(text.trim())
    }
    return { label ->
        val intent: Intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(
            intent,
            listOf(RemoteInput.Builder(TEXT_INPUT_KEY).setLabel(label).build()),
        )
        runCatching { launcher.launch(intent) }
    }
}

private const val TEXT_INPUT_KEY = "hermes_text"
