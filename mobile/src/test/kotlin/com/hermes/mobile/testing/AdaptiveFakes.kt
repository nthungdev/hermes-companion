package com.hermes.mobile.testing

import androidx.compose.material3.adaptive.HingeInfo
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.geometry.Rect
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass

/** A window of [widthDp] by [heightDp] with an optional posture, as `currentWindowAdaptiveInfoV2` reports it. */
fun adaptiveInfo(widthDp: Int, heightDp: Int, posture: Posture = Posture()): WindowAdaptiveInfo =
    WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V2.computeWindowSizeClass(widthDp, heightDp), posture)

/** A half-opened foldable lying flat: a horizontal, separating hinge. Bounds in window pixels. */
fun tabletop(hinge: Rect): Posture = Posture(
    isTabletop = true,
    hingeList = listOf(HingeInfo(hinge, isFlat = false, isVertical = false, isSeparating = true, isOccluding = false)),
)

/** A half-opened foldable held like a book: a vertical, separating hinge. Bounds in window pixels. */
fun book(hinge: Rect): Posture = Posture(
    isTabletop = false,
    hingeList = listOf(HingeInfo(hinge, isFlat = false, isVertical = true, isSeparating = true, isOccluding = false)),
)
