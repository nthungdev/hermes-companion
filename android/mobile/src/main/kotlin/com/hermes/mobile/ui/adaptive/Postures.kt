package com.hermes.mobile.ui.adaptive

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.HingePolicy
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp

/**
 * Foldable postures, read from [WindowAdaptiveInfo.windowPosture]. Compose Material 3 adaptive fills that from
 * Jetpack WindowManager's `WindowInfoTracker` folding features.
 */
object Postures {
    /**
     * The hinge of a half-opened device lying flat on a table (tabletop): a horizontal hinge. Chat puts its
     * messages above it and the composer below. Window coordinates, in pixels.
     */
    fun tabletopHinge(info: WindowAdaptiveInfo): Rect? {
        if (!info.windowPosture.isTabletop) return null
        return info.windowPosture.hingeList.firstOrNull { !it.isVertical }?.bounds
    }

    /** The hinge of a half-opened device held like a book: a vertical hinge that separates the screen. */
    fun bookHinge(info: WindowAdaptiveInfo): Rect? =
        info.windowPosture.hingeList.firstOrNull { it.isVertical && it.isSeparating }?.bounds
}

/**
 * The pane directive for Sessions plus Chat: two panes from medium width (600dp), one pane on phones. Panes
 * avoid a separating hinge, so in book posture the list and the chat sit on either side of it. In tabletop
 * the chat takes the whole window, so its messages fill the upright half and the composer the flat half.
 *
 * The scaffold's own auto-focus is off. It focuses the chat pane whenever the scaffold enters the tree, and in
 * touch mode that lands on the composer and opens the keyboard without a tap. Do not call `copy()` on the result:
 * in adaptive-layout 1.3.0 it turns auto-focus back on.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
fun chatPanesDirective(info: WindowAdaptiveInfo): PaneScaffoldDirective {
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(info, HingePolicy.AvoidSeparating)
    return PaneScaffoldDirective(
        maxHorizontalPartitions = if (Postures.tabletopHinge(info) != null) 1 else directive.maxHorizontalPartitions,
        horizontalPartitionSpacerSize = 0.dp,
        maxVerticalPartitions = directive.maxVerticalPartitions,
        verticalPartitionSpacerSize = directive.verticalPartitionSpacerSize,
        defaultPanePreferredWidth = directive.defaultPanePreferredWidth,
        defaultPanePreferredHeight = directive.defaultPanePreferredHeight,
        excludedBounds = directive.excludedBounds,
        shouldAutoFocusCurrentDestination = false,
    )
}
