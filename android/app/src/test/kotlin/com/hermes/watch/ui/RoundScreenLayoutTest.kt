package com.hermes.watch.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.AppScaffold
import com.hermes.watch.data.AppSettings
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.GatewayCompatibility
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.approval.ApprovalScreen
import com.hermes.watch.ui.approval.ApprovalStaleReason
import com.hermes.watch.ui.approval.ApprovalTags
import com.hermes.watch.ui.common.ConnectionBadge
import com.hermes.watch.ui.conversation.ConversationActions
import com.hermes.watch.ui.conversation.ConversationPhase
import com.hermes.watch.ui.conversation.ConversationScreen
import com.hermes.watch.ui.conversation.ConversationTags
import com.hermes.watch.ui.conversation.ConversationUiState
import com.hermes.watch.ui.conversation.TranscriptScreen
import com.hermes.watch.ui.conversation.TranscriptState
import com.hermes.watch.ui.home.HomeRequestSummary
import com.hermes.watch.ui.home.HomeScreen
import com.hermes.watch.ui.home.HomeTags
import com.hermes.watch.ui.home.HomeUiState
import com.hermes.watch.ui.pairing.PhoneLinkScreen
import com.hermes.watch.ui.pairing.PhoneLinkTags
import com.hermes.watch.ui.settings.SettingsActions
import com.hermes.watch.ui.settings.SettingsScreen
import com.hermes.watch.ui.settings.SettingsTags
import com.hermes.watch.ui.settings.SettingsUiState
import com.hermes.watch.ui.theme.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Layout checks on the two Pixel Watch 5 sizes.
 *
 * Qualifier math: the `xhdpi` bucket is 320 dpi, so 1 dp = 2 px.
 * 41 mm: 408 px / 2 = 204 dp, so `w204dp-h204dp-round-xhdpi`.
 * 45 mm: 456 px / 2 = 228 dp, so `w228dp-h228dp-round-xhdpi`.
 *
 * Each key node must be displayed and lie inside the inscribed circle of the round screen.
 * Buttons and cards are checked as rounded rectangles (their corners are drawn rounded), text is
 * checked line by line using its actual glyph extents. Screenshots go to `app/build/screenshots/`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class RoundScreenLayoutTestBase(
    private val expectedPx: Int,
    private val fontScale: Float = 1.0f,
    private val suffix: String = "",
) {
    @get:Rule
    val rule = createComposeRule()

    private enum class Shape { ROUNDED, TEXT }

    private fun setScreen(content: @Composable () -> Unit) {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = fontScale)) {
                HermesTheme { AppScaffold { content() } }
            }
        }
        rule.waitForIdle()
        val root = rule.onRoot().fetchSemanticsNode().size
        assertEquals("root width", expectedPx, root.width)
        assertEquals("root height", expectedPx, root.height)
    }

    private fun assertInsideCircle(node: SemanticsNode, shape: Shape, label: String) {
        val radius = expectedPx / 2f
        val center = Offset(radius, radius)
        val tolerance = 1.5f
        val rects: List<Pair<Rect, Float>> = when (shape) {
            Shape.ROUNDED -> {
                val b = node.boundsInRoot
                val cornerPx = with(rule.density) { 26.dp.toPx() }
                listOf(b to min(min(b.height, b.width) / 2f, cornerPx))
            }
            Shape.TEXT -> {
                val results = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                val layout = results.firstOrNull() ?: error("$label has no text layout")
                val origin = node.boundsInRoot.topLeft
                (0 until layout.lineCount).map { line ->
                    Rect(
                        left = origin.x + layout.getLineLeft(line),
                        top = origin.y + layout.getLineTop(line),
                        right = origin.x + layout.getLineRight(line),
                        bottom = origin.y + layout.getLineBottom(line),
                    ) to 0f
                }
            }
        }
        for ((rect, corner) in rects) {
            val xs = listOf(rect.left + corner, rect.right - corner)
            val ys = listOf(rect.top + corner, rect.bottom - corner)
            for (x in xs) for (y in ys) {
                val distance = hypot(x - center.x, y - center.y) + corner
                assertTrue(
                    "$label at $rect (corner $corner) pokes outside the ${expectedPx}px circle: ${distance - radius}px",
                    distance <= radius + tolerance,
                )
            }
        }
    }

    private fun assertMinTouchTarget(tag: String) {
        val node = rule.onNodeWithTag(tag).fetchSemanticsNode()
        val minPx = with(rule.density) { 48.dp.toPx() }
        val w = node.size.width.toFloat()
        val h = node.size.height.toFloat()
        assertTrue("$tag width ${w}px < 48dp (${minPx}px)", w + 0.5f >= minPx)
        assertTrue("$tag height ${h}px < 48dp (${minPx}px)", h + 0.5f >= minPx)
    }

    private fun widthOf(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.width

    private fun assertEqualWidths(vararg tags: String, tolerancePx: Float = 2f) {
        val first = tags.first()
        val expected = widthOf(first)
        for (tag in tags.drop(1)) {
            val actual = widthOf(tag)
            assertTrue(
                "Stacked button $tag width (${actual}px) differs from $first (${expected}px)",
                abs(actual - expected) <= tolerancePx,
            )
        }
    }

    private fun assertPairedEqualWidth(leftTag: String, rightTag: String, rowTag: String, tolerancePx: Float = 2f) {
        val left = rule.onNodeWithTag(leftTag).fetchSemanticsNode().boundsInRoot
        val right = rule.onNodeWithTag(rightTag).fetchSemanticsNode().boundsInRoot
        val row = rule.onNodeWithTag(rowTag).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Paired buttons $leftTag (${left.width}px) and $rightTag (${right.width}px) must split width equally",
            abs(left.width - right.width) <= tolerancePx,
        )
        assertTrue(
            "Paired row top bounds misaligned: ${left.top} vs ${right.top}",
            abs(left.top - right.top) <= 2f,
        )
        assertTrue("Paired row wider than root", row.width <= expectedPx + 0.5f)
    }

    private fun checkTag(tag: String, shape: Shape = Shape.ROUNDED) {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = shape == Shape.TEXT)
        node.assertIsDisplayed()
        assertInsideCircle(node.fetchSemanticsNode(), shape, tag)
    }

    private fun checkText(text: String, ignoreCase: Boolean = false) {
        val node = rule.onNodeWithText(text, ignoreCase = ignoreCase, useUnmergedTree = true)
        node.assertIsDisplayed()
        assertInsideCircle(node.fetchSemanticsNode(), Shape.TEXT, "\"$text\"")
    }

    private fun scrollBy(deltaY: Float) {
        val list = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))
            .fetchSemanticsNodes().firstOrNull() ?: return
        rule.runOnUiThread { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, deltaY) }
        rule.waitForIdle()
    }

    private fun scrollToTop(maxSteps: Int = 20) {
        repeat(maxSteps) {
            scrollBy(-120f)
        }
    }

    /** Scrolls [tag] toward the vertical center so TransformingLazyColumn renders it unscaled. */
    private fun scrollToCenter(tag: String, maxSteps: Int = 40) {
        val centerY = expectedPx / 2f
        val tolerance = expectedPx * 0.16f
        for (attempt in 0 until maxSteps) {
            val found = runCatching {
                rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            }.getOrNull()
            if (found != null) {
                val delta = found.center.y - centerY
                if (abs(delta) <= tolerance) return
                scrollBy(delta.coerceIn(-96f, 96f))
            } else {
                // Search downward first, then wrap upward if it was scrolled past.
                scrollBy(if (attempt < maxSteps / 2) 64f else -64f)
            }
        }
    }

    private fun assertTextInsideCircleWhileScrolling(
        label: String,
        mustCheck: List<String>,
        stepPx: Float = 24f,
        maxSteps: Int = 110,
    ) {
        scrollToTop()
        val unseen = mustCheck.toMutableSet()
        val radius = expectedPx / 2f
        val bandTop = expectedPx * EDGE_BAND
        val bandBottom = expectedPx * (1 - EDGE_BAND)
        val tolerance = if (fontScale > 1.0f) 4f else 2f
        var checkedLines = 0
        var previous: List<Offset>? = null
        for (step in 0 until maxSteps) {
            val positions = mutableListOf<Offset>()
            val nodes = rule.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            for (node in nodes) {
                val coordinates = node.layoutInfo.coordinates
                if (!coordinates.isAttached || node.size.width == 0) continue
                val results = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                val layout = results.firstOrNull() ?: continue
                val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
                for (line in 0 until layout.lineCount) {
                    if (layout.getLineRight(line) - layout.getLineLeft(line) < 1f) continue
                    val corners = listOf(
                        Offset(layout.getLineLeft(line), layout.getLineTop(line)),
                        Offset(layout.getLineRight(line), layout.getLineTop(line)),
                        Offset(layout.getLineLeft(line), layout.getLineBottom(line)),
                        Offset(layout.getLineRight(line), layout.getLineBottom(line)),
                    ).map(coordinates::localToRoot)
                    positions += corners.first()
                    if (corners.any { it.y < bandTop || it.y > bandBottom }) continue
                    checkedLines++
                    val worst = corners.maxOf { hypot(it.x - radius, it.y - radius) } - radius
                    val lineText = text.substring(layout.getLineStart(line), layout.getLineEnd(line)).trim()
                    unseen.removeAll { lineText.contains(it, ignoreCase = true) }
                    assertTrue(
                        "$label step $step: \"$lineText\" at ${corners.first()}..${corners.last()} is ${worst}px outside the ${expectedPx}px circle",
                        worst <= tolerance,
                    )
                }
            }
            if (positions == previous) break
            previous = positions
            scrollBy(stepPx)
        }
        assertTrue("$label checked no lines", checkedLines > 0)
        assertTrue("$label never brought these into the reading band: $unseen", unseen.isEmpty())
    }

    private fun screenshot(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name-${expectedPx}px$suffix.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun home_keyNodesInsideCircle() {
        setScreen {
            HomeScreen(
                state = HomeUiState(
                    badge = ConnectionBadge.WebSocket,
                    requestSummary = HomeRequestSummary.Pending(
                        sessionId = "s1",
                        toolName = "calendar",
                        summary = "Move design review to 3:30 PM",
                        actionable = true,
                    ),
                ),
                onNewSession = {},
                onRecentSessions = {},
                onQuickPrompts = {},
                onSettings = {},
                onStatusClick = {},
                onReviewRequest = {},
            )
        }
        scrollToCenter(HomeTags.STATUS_PILL)
        checkTag(HomeTags.STATUS_PILL)
        assertMinTouchTarget(HomeTags.STATUS_PILL)
        scrollToTop()
        checkText("How can I help?")
        screenshot("home")
        scrollToCenter(HomeTags.NEW_SESSION)
        checkText("Speak")
        assertMinTouchTarget(HomeTags.NEW_SESSION)
        if (fontScale <= 1.0f) {
            val speakWidth = widthOf(HomeTags.NEW_SESSION)
            scrollToCenter(HomeTags.PROMPTS)
            val promptsWidth = widthOf(HomeTags.PROMPTS)
            assertTrue("Speak ($speakWidth) and Quick prompts ($promptsWidth) widths must match", abs(speakWidth - promptsWidth) <= 2f)
            assertTextInsideCircleWhileScrolling(
                "home-stack",
                listOf("How can I help?", "Speak", "Quick prompts", "Review request", "Recent sessions", "Settings"),
            )
        }
    }

    @Test
    fun home_resolvedDecisionShowsViewDecision() {
        setScreen {
            HomeScreen(
                state = HomeUiState(
                    badge = ConnectionBadge.WebSocket,
                    requestSummary = HomeRequestSummary.Resolved(
                        sessionId = "s1",
                        outcome = ApprovalOutcome.AllowedWaitingForResult(
                            requestId = "r1",
                            toolName = "calendar",
                            decision = ApprovalDecision.ALLOW_ONCE,
                        ),
                    ),
                ),
                onNewSession = {},
                onRecentSessions = {},
                onQuickPrompts = {},
                onSettings = {},
                onStatusClick = {},
                onReviewRequest = {},
            )
        }
        scrollToCenter(HomeTags.REQUEST_ACTION)
        assertMinTouchTarget(HomeTags.REQUEST_ACTION)
        screenshot("home-decision")
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("home-decision", listOf("Speak", "View decision"))
        }
    }

    @Test
    fun approval_keyNodesInsideCircle() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
                showContinueOnPhone = true,
                onContinueOnPhone = {},
            )
        }
        scrollToTop()
        screenshot("approval")
        scrollToCenter(ApprovalTags.PAIRED_ROW)
        checkTag(ApprovalTags.PAIRED_ROW)
        assertMinTouchTarget(ApprovalTags.DECLINE)
        assertMinTouchTarget(ApprovalTags.ALLOW_ONCE)
        assertPairedEqualWidth(ApprovalTags.DECLINE, ApprovalTags.ALLOW_ONCE, ApprovalTags.PAIRED_ROW)
        val pairedRowWidth = widthOf(ApprovalTags.PAIRED_ROW)
        scrollToCenter(ApprovalTags.ALWAYS)
        assertMinTouchTarget(ApprovalTags.ALWAYS)
        val alwaysWidth = widthOf(ApprovalTags.ALWAYS)
        assertTrue(
            "Paired row ($pairedRowWidth) and Always allow ($alwaysWidth) widths must match",
            abs(pairedRowWidth - alwaysWidth) <= 2f,
        )
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("approval-stack", listOf("Decline", "Allow", "Always allow", "Details"))
        }
    }

    @Test
    fun approval_scheduledJobsAreListedInFull() {
        val jobs = (1..3).joinToString("\n") { "$it. \"Job $it\" every ${it + 1}h: say hello number $it, results go to this chat" }
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true).copy(
                    toolName = "scheduled job",
                    summary = "Schedule these 3 jobs:\n$jobs",
                    decisions = setOf(ApprovalDecision.ALLOW_ONCE, ApprovalDecision.DECLINE),
                ),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
            )
        }
        scrollToTop()
        screenshot("approval-jobs")
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNodeWithTag(ApprovalTags.SUMMARY).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse("The job list must not be cut", layouts.single().hasVisualOverflow)
        scrollToCenter(ApprovalTags.PAIRED_ROW)
        assertPairedEqualWidth(ApprovalTags.DECLINE, ApprovalTags.ALLOW_ONCE, ApprovalTags.PAIRED_ROW)
        rule.onNodeWithTag(ApprovalTags.ALWAYS).assertDoesNotExist()
    }

    @Test
    fun approval_unknownKindOffersOnlyDecline() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true).copy(decisions = setOf(ApprovalDecision.DECLINE)),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
            )
        }
        scrollToCenter(ApprovalTags.DECLINE_ONLY)
        screenshot("approval-decline-only")
        scrollToCenter(ApprovalTags.PAIRED_ROW)
        assertMinTouchTarget(ApprovalTags.DECLINE)
        for (tag in listOf(ApprovalTags.ALLOW_ONCE, ApprovalTags.ALWAYS, ApprovalTags.VOICE)) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test
    fun approval_readOnlyShowsHttpBadge() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = false),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
            )
        }
        scrollToCenter(ApprovalTags.READ_ONLY_BADGE)
        rule.onNodeWithTag(ApprovalTags.READ_ONLY_BADGE).assertIsDisplayed()
        rule.onNodeWithTag(ApprovalTags.ALLOW_ONCE).assertDoesNotExist()
        rule.onNodeWithTag(ApprovalTags.DECLINE).assertDoesNotExist()
        scrollToCenter(ApprovalTags.DISMISS)
        assertMinTouchTarget(ApprovalTags.DISMISS)
        scrollToCenter(ApprovalTags.READ_ONLY_BADGE)
        screenshot("approval-readonly")
    }

    @Test
    fun approval_staleDisconnectedWithholdsActions() = assertStaleApproval(
        ApprovalStaleReason.DISCONNECTED,
        "approval-stale-disconnected",
    )

    @Test
    fun approval_staleWithdrawnWithholdsActions() = assertStaleApproval(
        ApprovalStaleReason.WITHDRAWN,
        "approval-stale-withdrawn",
    )

    @Test
    fun approval_staleAlreadyResolvedWithholdsActions() = assertStaleApproval(
        ApprovalStaleReason.ALREADY_RESOLVED,
        "approval-stale-resolved",
    )

    private fun assertStaleApproval(reason: ApprovalStaleReason, fileName: String) {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = reason.badgeText,
                staleReason = reason,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
            )
        }
        scrollToCenter(ApprovalTags.EXPIRED_BADGE)
        rule.onNodeWithTag(ApprovalTags.EXPIRED_BADGE).assertIsDisplayed()
        rule.onNodeWithTag(ApprovalTags.ALLOW_ONCE).assertDoesNotExist()
        rule.onNodeWithTag(ApprovalTags.DECLINE).assertDoesNotExist()
        rule.onNodeWithTag(ApprovalTags.ALWAYS).assertDoesNotExist()
        rule.onNodeWithTag(ApprovalTags.VOICE).assertDoesNotExist()
        scrollToCenter(ApprovalTags.DISMISS)
        assertMinTouchTarget(ApprovalTags.DISMISS)
        scrollToCenter(ApprovalTags.EXPIRED_BADGE)
        screenshot(fileName)
    }

    @Test
    fun settings_keyNodesInsideCircle() {
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://gateway.example.test"),
                    hasToken = true,
                    health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 42, "1.0.3", "ok"),
                ),
                actions = SettingsActions(),
            )
        }
        checkText("Settings")
        scrollToCenter(SettingsTags.LINK_PHONE)
        checkTag(SettingsTags.LINK_PHONE)
        assertMinTouchTarget(SettingsTags.LINK_PHONE)
        checkText("Link from phone")
        screenshot("settings")
    }

    @Test
    fun settings_showsGatewayVersionWarning() {
        val warning = GatewayCompatibility.Newer("1.0.5").warning
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://gateway.example.test"),
                    hasToken = true,
                    health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 42, "1.0.5", "OK", warning = warning),
                ),
                actions = SettingsActions(),
            )
        }
        assertTextInsideCircleWhileScrolling("settings-version-warning", listOf("Hermes 1.0.5"))
        rule.onNodeWithText(warning, useUnmergedTree = true).assertExists()
        screenshot("settings-version-warning")
    }

    @Test
    fun phoneLink_staysInsideCircle() {
        setScreen {
            PhoneLinkScreen(
                openedOnPhone = null,
                onOpenPhoneApp = {},
                onBack = {},
            )
        }
        scrollToTop()
        checkText("Link phone")
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("phone-link", listOf("Open Hermes", "Open phone app", "Back"))
        }
        screenshot("phone-link")
    }

    @Test
    fun conversation_respondingSummaryInsideCircle() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.RESPONDING,
                    userText = "Find a short walk",
                    responseText = "Leave at 11:15 AM for a 35 minute lake loop.",
                    isSpeaking = true,
                ),
                actions = ConversationActions(),
            )
        }
        scrollToTop()
        checkText("Responding", ignoreCase = true)
        rule.onNodeWithTag(ConversationTags.SUMMARY).assertExists()
        rule.onNodeWithText("Stop").assertExists()
        screenshot("conversation-responding")
    }

    @Test
    fun conversation_listeningShowsWaveformAndCancel() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.LISTENING,
                    partialTranscript = "Find a short walk",
                    levels = listOf(0.2f, 0.6f, 1f, 0.4f),
                ),
                actions = ConversationActions(),
            )
        }
        scrollToTop()
        checkText("Listening", ignoreCase = true)
        checkText("Find a short walk")
        rule.onNodeWithTag(ConversationTags.CANCEL_LISTENING).assertIsDisplayed()
        rule.onNodeWithText("Finish").assertExists()
        screenshot("conversation-listening")
        scrollToCenter(ConversationTags.CANCEL_LISTENING)
        assertMinTouchTarget(ConversationTags.CANCEL_LISTENING)
    }

    @Test
    fun conversation_allowedWaitingForResult() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.THINKING,
                    sessionId = "s1",
                    approvalOutcome = ApprovalOutcome.AllowedWaitingForResult(
                        requestId = "r1",
                        toolName = "calendar",
                        decision = ApprovalDecision.ALLOW_ONCE,
                    ),
                ),
                actions = ConversationActions(),
            )
        }
        scrollToCenter(ApprovalTags.OUTCOME_CARD)
        rule.onNodeWithText("Waiting for result", useUnmergedTree = true).assertIsDisplayed()
        screenshot("conversation-allowed-waiting")
    }

    @Test
    fun conversation_confirmedToolResult() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.DONE,
                    sessionId = "s1",
                    approvalOutcome = ApprovalOutcome.ToolResultReceived(
                        requestId = "r1",
                        toolName = "calendar",
                        decision = ApprovalDecision.ALLOW_ONCE,
                        succeeded = true,
                        summary = "Moved to 3:30 PM. Maya and Eli notified.",
                    ),
                ),
                actions = ConversationActions(onDone = {}),
            )
        }
        scrollToCenter(ApprovalTags.OUTCOME_CARD)
        rule.onNodeWithText("calendar finished", useUnmergedTree = true).assertIsDisplayed()
        screenshot("conversation-confirmed")
    }

    @Test
    fun conversation_toolFailedSeparately() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.DONE,
                    sessionId = "s1",
                    approvalOutcome = ApprovalOutcome.ToolResultReceived(
                        requestId = "r1",
                        toolName = "calendar",
                        decision = ApprovalDecision.ALLOW_ONCE,
                        succeeded = false,
                        summary = "Calendar conflict. No change made.",
                    ),
                ),
                actions = ConversationActions(onDone = {}),
            )
        }
        scrollToCenter(ApprovalTags.OUTCOME_CARD)
        rule.onNodeWithText("Permission granted, tool failed", useUnmergedTree = true).assertIsDisplayed()
        screenshot("conversation-tool-failed")
    }

    @Test
    fun conversation_longReplyStaysInsideCircleWhileScrolling() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.RESPONDING,
                    userText = "Status check",
                    statusLine = "Checking local services",
                    responseText = LONG_REPLY,
                    isSpeaking = true,
                ),
                actions = ConversationActions(),
            )
        }
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("conversation", listOf("Status check", "lake loop", "trail"))
        } else {
            scrollToCenter(ConversationTags.SUMMARY)
        }
        screenshot("conversation-scrolled-end")
    }

    @Test
    fun approval_detailsStayInsideCircleWhileScrolling() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true).copy(
                    summary = "Move design review to 3:30 PM",
                    argumentsJson = DETAILS_JSON,
                ),
                detailsExpanded = true,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
            )
        }
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("approval details", listOf("date", "guests", "Hide details"))
        } else {
            scrollToCenter(ApprovalTags.ARGUMENTS)
        }
        screenshot("approval-details-scrolled-end")
    }

    @Test
    fun settings_staysInsideCircleWhileScrolling() {
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://gateway.example.test"),
                    hasToken = true,
                    message = "Ticket endpoint must be on the gateway origin",
                ),
                actions = SettingsActions(),
            )
        }
        assertTextInsideCircleWhileScrolling("settings", listOf("Gateway URL", "Speed", "Demo mode", "Test connection"))
        screenshot("settings-scrolled-end")
    }

    @Test
    fun conversation_withSessionIdAndHandoffStatusInsideCircle() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.DONE,
                    sessionId = "s1",
                    userText = "Find a short walk",
                    responseText = "Leave at 11:15 AM for a 35 minute lake loop.",
                    handoffStatus = "Opened on phone",
                    handoffSucceeded = true,
                ),
                actions = ConversationActions(onDone = {}),
            )
        }
        scrollToCenter(ConversationTags.CONTINUE_ON_PHONE)
        assertMinTouchTarget(ConversationTags.CONTINUE_ON_PHONE)
        val continueWidth = widthOf(ConversationTags.CONTINUE_ON_PHONE)
        screenshot("conversation-handoff")
        scrollToCenter(ConversationTags.DONE)
        assertMinTouchTarget(ConversationTags.DONE)
        val doneWidth = widthOf(ConversationTags.DONE)
        assertTrue(
            "Continue on phone ($continueWidth) and Done ($doneWidth) widths must match",
            abs(continueWidth - doneWidth) <= 2f,
        )
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling("conversation-handoff", listOf("Continue on", "Opened on phone", "Done"))
        }
    }

    @Test
    fun transcript_withContinueOnPhoneInsideCircle() {
        setScreen {
            TranscriptScreen(
                state = TranscriptState.Loaded(
                    SessionTranscript.Available(
                        listOf(
                            TranscriptMessage(TranscriptMessage.Speaker.USER, "Find a short walk"),
                            TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Leave at 11:15 AM for a 35 minute lake loop."),
                        ),
                    ),
                ),
                statusLine = null,
                canContinueOnPhone = true,
                handoffStatus = "Sent to phone; open Hermes on phone",
                handoffSucceeded = true,
                onTalk = {},
                onContinueOnPhone = {},
            )
        }
        scrollToCenter(ConversationTags.CONTINUE_ON_PHONE)
        checkTag(ConversationTags.CONTINUE_ON_PHONE)
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling(
                "transcript-handoff",
                listOf("Continue on", "Sent to phone", "Find a short walk"),
            )
        }
        screenshot("transcript-handoff")
    }

    @Test
    fun approval_withContinueOnPhoneInsideCircle() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true),
                detailsExpanded = false,
                listeningForAnswer = false,
                statusLine = null,
                onDecision = { _, _ -> },
                onToggleDetails = {},
                onAnswerByVoice = {},
                onDismiss = {},
                showContinueOnPhone = true,
                handoffStatus = "No connected phone found",
                handoffSucceeded = false,
                onContinueOnPhone = {},
            )
        }
        if (fontScale <= 1.0f) {
            assertTextInsideCircleWhileScrolling(
                "approval-handoff",
                listOf("Allow", "Continue on"),
            )
        } else {
            scrollToCenter(ApprovalTags.CONTINUE_ON_PHONE)
        }
        rule.onNodeWithTag(ApprovalTags.CONTINUE_ON_PHONE).assertExists()
        rule.onNodeWithTag(ApprovalTags.HANDOFF_STATUS).assertExists()
        screenshot("approval-handoff")
    }

    private fun sampleApproval(actionable: Boolean) = ApprovalRequest(
        requestId = "r1",
        sessionId = "s1",
        turnId = "t1",
        toolName = "calendar",
        summary = "Move design review to 3:30 PM? Notify Maya and Eli.",
        argumentsJson = "{\n  \"event\": \"Design review\",\n  \"time\": \"3:30 PM\"\n}",
        actionable = actionable,
    )
}

private const val EDGE_BAND = 0.15f

private const val LONG_REPLY = "Leave at 11:15 AM for a 35 minute lake loop. " +
    "The paved east trail is dry today with mild wind. Turn right at the boathouse to keep the loop short.\n\n" +
    "You will be back by 11:50 AM before lunch."

private const val DETAILS_JSON = "{\n  \"event\": \"Design review\",\n" +
    "  \"date\": \"Monday, June 8\",\n  \"time\": \"2 PM to 3:30 PM\",\n  \"duration\": \"30 minutes\",\n" +
    "  \"guests\": 2\n}"

/** Pixel Watch 5, 41 mm: 408 x 408 px. */
@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xhdpi")
class RoundScreen408LayoutTest : RoundScreenLayoutTestBase(408)

/** Pixel Watch 5, 45 mm: 456 x 456 px. */
@Config(sdk = [35], qualifiers = "w228dp-h228dp-round-xhdpi")
class RoundScreen456LayoutTest : RoundScreenLayoutTestBase(456)

/** Pixel Watch 5, 41 mm with enlarged system font scaling (1.4x). */
@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xhdpi")
class RoundScreen408LargeTextTest : RoundScreenLayoutTestBase(408, fontScale = 1.4f, suffix = "-font14")

/** Pixel Watch 5, 45 mm with enlarged system font scaling (1.4x). */
@Config(sdk = [35], qualifiers = "w228dp-h228dp-round-xhdpi")
class RoundScreen456LargeTextTest : RoundScreenLayoutTestBase(456, fontScale = 1.4f, suffix = "-font14")
