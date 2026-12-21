package com.hermes.mobile.ui.adaptive

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass

/** Window width breakpoints from the Material 3 window size classes, in dp. */
object WindowWidths {
    const val MEDIUM = WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND
    const val EXPANDED = WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND

    /**
     * The permanent drawer starts here. A 360dp drawer on an 840dp window (an unfolded Pixel Fold is about
     * 850dp) would leave under 500dp for Sessions and Chat, so expanded windows below this keep the rail.
     */
    const val DRAWER = WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND
}

/** Line length caps, so forms and chat text do not span a tablet or an unfolded Fold edge to edge. */
object ReadableWidth {
    /** Settings forms and lists: about 70 characters of body text. */
    val Form: Dp = 640.dp

    /** Chat messages and the composer. */
    val Chat: Dp = 760.dp
}

/** Where the single Chat/Tasks workspace navigation control renders. */
enum class WorkspaceNavPlacement {
    /** Centered in the workspace top bar (cover, compact phone, or tabletop posture). */
    TOP_BAR,

    /** Below the agent header inside the left history sidebar (unfolded, book, tablet). */
    SIDEBAR,

    /** Hidden while a docked soft keyboard occupies a short window in landscape. */
    HIDDEN,
}

/**
 * Selects the single placement of Chat/Tasks navigation for [info] and soft keyboard visibility.
 * Two-pane layouts (medium width and wider, excluding tabletop) place navigation in the left sidebar.
 * Compact and tabletop layouts place it once in the top bar. Short landscape windows hide it while a
 * docked keyboard is visible so the composer and transcript keep usable height.
 */
fun workspaceNavPlacementFor(
    info: WindowAdaptiveInfo,
    imeVisible: Boolean = false,
): WorkspaceNavPlacement {
    val shortWindow = !info.windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    if (imeVisible && shortWindow) return WorkspaceNavPlacement.HIDDEN
    return if (chatPanesDirective(info).maxHorizontalPartitions > 1) {
        WorkspaceNavPlacement.SIDEBAR
    } else {
        WorkspaceNavPlacement.TOP_BAR
    }
}

/** Test tag identifying the active workspace navigation placement. */
val WorkspaceNavPlacement.tag: String
    get() = when (this) {
        WorkspaceNavPlacement.TOP_BAR -> "workspace-nav-topbar"
        WorkspaceNavPlacement.SIDEBAR -> "workspace-nav-sidebar"
        WorkspaceNavPlacement.HIDDEN -> "workspace-nav-hidden"
    }

/**
 * Legacy Material navigation-suite mapping retained for callers and tests migrating to
 * [workspaceNavPlacementFor].
 */
fun navigationTypeFor(info: WindowAdaptiveInfo): NavigationSuiteType {
    val size = info.windowSizeClass
    return when {
        info.windowPosture.isTabletop -> NavigationSuiteType.NavigationRail
        size.isWidthAtLeastBreakpoint(WindowWidths.DRAWER) -> NavigationSuiteType.NavigationDrawer
        size.isWidthAtLeastBreakpoint(WindowWidths.MEDIUM) -> NavigationSuiteType.NavigationRail
        else -> NavigationSuiteType.NavigationBar
    }
}

/**
 * Legacy keyboard navigation helper retained for callers migrating to [workspaceNavPlacementFor].
 */
fun navigationTypeWhileTyping(type: NavigationSuiteType, info: WindowAdaptiveInfo, imeVisible: Boolean): NavigationSuiteType {
    if (!imeVisible) return type
    val shortWindow = !info.windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    return when {
        type == NavigationSuiteType.NavigationBar -> NavigationSuiteType.None
        type == NavigationSuiteType.NavigationRail && shortWindow -> NavigationSuiteType.None
        else -> type
    }
}

/** A short name for tests and the root test tag. */
val NavigationSuiteType.tag: String
    get() = when (this) {
        NavigationSuiteType.NavigationBar -> "navigation-bar"
        NavigationSuiteType.NavigationRail -> "navigation-rail"
        NavigationSuiteType.NavigationDrawer -> "navigation-drawer"
        else -> "navigation-other"
    }

/**
 * Fills the width up to [max] and centers the content. On a phone this is a plain fillMaxWidth; on a tablet the
 * column stays at a readable line length in the middle of the pane.
 */
fun Modifier.readableWidth(max: Dp = ReadableWidth.Form): Modifier =
    this.fillMaxWidth()
        .wrapContentWidth(Alignment.CenterHorizontally)
        .widthIn(max = max)
        .fillMaxWidth()
