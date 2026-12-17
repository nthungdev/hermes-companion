package com.hermes.watch.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.AppScaffold
import com.hermes.watch.data.AppSettings
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.GatewayCompatibility
import com.hermes.watch.protocol.HealthResult
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.ui.approval.ApprovalScreen
import com.hermes.watch.ui.approval.ApprovalTags
import com.hermes.watch.ui.common.ConnectionBadge
import com.hermes.watch.ui.conversation.ConversationActions
import com.hermes.watch.ui.conversation.ConversationPhase
import com.hermes.watch.ui.conversation.ConversationScreen
import com.hermes.watch.ui.conversation.ConversationTags
import com.hermes.watch.ui.conversation.ConversationUiState
import com.hermes.watch.ui.conversation.TranscriptScreen
import com.hermes.watch.ui.conversation.TranscriptState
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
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
abstract class RoundScreenLayoutTestBase(private val expectedPx: Int) {
    @get:Rule
    val rule = createComposeRule()

    private enum class Shape { ROUNDED, TEXT }

    private fun setScreen(content: @Composable () -> Unit) {
        rule.setContent { HermesTheme { AppScaffold { content() } } }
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
            // A rounded rectangle is inside the circle when every corner arc center sits at least
            // `corner` away from the circle edge.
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

    private fun checkTag(tag: String, shape: Shape = Shape.ROUNDED) {
        // Text inside a clickable is merged into its parent, so read text nodes from the unmerged tree.
        val node = rule.onNodeWithTag(tag, useUnmergedTree = shape == Shape.TEXT)
        node.assertIsDisplayed()
        assertInsideCircle(node.fetchSemanticsNode(), shape, tag)
    }

    private fun checkText(text: String) {
        val node = rule.onNodeWithText(text, useUnmergedTree = true)
        node.assertIsDisplayed()
        assertInsideCircle(node.fetchSemanticsNode(), Shape.TEXT, "\"$text\"")
    }

    /**
     * Scrolls the screen's list from top to bottom in small steps and, at every step, checks each
     * line of every text node against the inscribed circle.
     *
     * How bounds are taken: each line's corners come from the node's [TextLayoutResult] and are
     * mapped with `layoutInfo.coordinates.localToRoot`, which applies the item's graphics layer, so
     * the scale from the list transformation is included. `boundsInRoot` alone would not give
     * per-line extents.
     *
     * Only lines inside the reading band are checked: the screen minus [EDGE_BAND] of its height at
     * the top and at the bottom. In those bands the list transformation shrinks and fades items as
     * they scroll in or out, so a line there is in transit, not being read. The reported bug (letters
     * cut while the line sat in the readable part of the circle) is inside the band.
     */
    private fun assertTextInsideCircleWhileScrolling(
        label: String,
        mustCheck: List<String>,
        stepPx: Float = 24f,
        maxSteps: Int = 80,
    ) {
        val unseen = mustCheck.toMutableSet()
        val radius = expectedPx / 2f
        val bandTop = expectedPx * EDGE_BAND
        val bandBottom = expectedPx * (1 - EDGE_BAND)
        val tolerance = 2f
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
                    unseen.removeAll { lineText.contains(it) }
                    assertTrue(
                        "$label step $step: \"$lineText\" at ${corners.first()}..${corners.last()} is ${worst}px outside the ${expectedPx}px circle",
                        worst <= tolerance,
                    )
                }
            }
            if (positions == previous) break // the list no longer moves: reached the end
            previous = positions
            val list = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes().first()
            rule.runOnUiThread { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, stepPx) }
            rule.waitForIdle()
        }
        assertTrue("$label checked no lines", checkedLines > 0)
        assertTrue("$label never brought these into the reading band: $unseen", unseen.isEmpty())
    }

    private fun screenshot(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name-${expectedPx}px.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun home_keyNodesInsideCircle() {
        setScreen {
            HomeScreen(
                state = HomeUiState(badge = ConnectionBadge.WebSocket),
                onNewSession = {},
                onRecentSessions = {},
                onQuickPrompts = {},
                onSettings = {},
                onStatusClick = {},
            )
        }
        checkTag(HomeTags.STATUS, Shape.TEXT)
        checkTag(HomeTags.STATUS_PILL)
        checkTag(HomeTags.NEW_SESSION)
        checkText("Live via WebSocket")
        checkText("New session")
        checkText("Recent sessions")
        screenshot("home")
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
            )
        }
        checkTag(ApprovalTags.TOOL, Shape.TEXT)
        checkTag(ApprovalTags.SUMMARY, Shape.TEXT)
        checkTag(ApprovalTags.ALLOW_ONCE)
        checkText("Allow once")
        screenshot("approval")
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
        checkTag(ApprovalTags.READ_ONLY_BADGE)
        checkText("Approvals unavailable in HTTP mode")
        rule.onNodeWithTag(ApprovalTags.ALLOW_ONCE).assertDoesNotExist()
        screenshot("approval-readonly")
    }

    @Test
    fun settings_keyNodesInsideCircle() {
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://nas.tail1234.ts.net:8642"),
                    hasToken = true,
                    health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 42, "0.21.5", "ok"),
                ),
                actions = SettingsActions(),
            )
        }
        checkText("Settings")
        checkTag(SettingsTags.LINK_PHONE)
        checkText("Link from phone")
        screenshot("settings")
    }

    @Test
    fun settings_showsGatewayVersionWarning() {
        val warning = GatewayCompatibility.Newer("1.0.5").warning
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://nas.tail1234.ts.net:8642"),
                    hasToken = true,
                    health = HealthResult(true, TransportMode.WEBSOCKET_RPC, 42, "1.0.5", "OK", warning = warning),
                ),
                actions = SettingsActions(),
            )
        }
        // The checker matches one wrapped line at a time, so look for words from the warning's first line.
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
        checkText("Link phone")
        assertTextInsideCircleWhileScrolling("phone-link", listOf("Open Hermes", "Open phone app", "Back"))
        screenshot("phone-link")
    }

    @Test
    fun conversation_respondingSummaryInsideCircle() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.RESPONDING,
                    userText = "Check homelab",
                    responseText = "All six containers are running. Jellyfin restarted two hours ago.",
                    isSpeaking = true,
                ),
                actions = ConversationActions(),
            )
        }
        checkTag(ConversationTags.STATUS, Shape.TEXT)
        checkText("Responding")
        rule.onNodeWithTag(ConversationTags.SUMMARY).assertExists()
        rule.onNodeWithText("Stop").assertExists()
        screenshot("conversation-responding")
    }

    @Test
    fun conversation_listeningShowsWaveformAndPartial() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.LISTENING,
                    partialTranscript = "check the",
                    levels = listOf(0.2f, 0.6f, 1f, 0.4f),
                ),
                actions = ConversationActions(),
            )
        }
        checkText("Listening")
        checkText("check the")
        rule.onNodeWithText("Send").assertExists()
        screenshot("conversation-listening")
    }

    @Test
    fun conversation_longReplyStaysInsideCircleWhileScrolling() {
        setScreen {
            ConversationScreen(
                state = ConversationUiState(
                    phase = ConversationPhase.RESPONDING,
                    userText = "Status check",
                    statusLine = "docker ps --format '{{.Names}}: {{.Status}}'",
                    responseText = LONG_REPLY,
                    isSpeaking = true,
                ),
                actions = ConversationActions(),
            )
        }
        assertTextInsideCircleWhileScrolling("conversation", listOf("Status check", "Jellyfin", "goes over"))
        screenshot("conversation-scrolled-end")
    }

    @Test
    fun approval_detailsStayInsideCircleWhileScrolling() {
        setScreen {
            ApprovalScreen(
                request = sampleApproval(actionable = true).copy(
                    summary = "docker ps --format '{{.Names}}: {{.Status}}'",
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
        assertTextInsideCircleWhileScrolling("approval details", listOf("\"host\"", "DOCKER_HOST", "Hide details"))
        screenshot("approval-details-scrolled-end")
    }

    @Test
    fun settings_staysInsideCircleWhileScrolling() {
        setScreen {
            SettingsScreen(
                state = SettingsUiState(
                    settings = AppSettings(gatewayUrl = "https://nas.tail1234.ts.net:8642"),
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
                    userText = "Check homelab",
                    responseText = "All six containers are running.",
                    handoffStatus = "Opened on phone",
                    handoffSucceeded = true,
                ),
                actions = ConversationActions(),
            )
        }
        assertTextInsideCircleWhileScrolling("conversation-handoff", listOf("Continue on phone", "Opened on phone"))
        screenshot("conversation-handoff")
    }

    @Test
    fun transcript_withContinueOnPhoneInsideCircle() {
        setScreen {
            TranscriptScreen(
                state = TranscriptState.Loaded(
                    SessionTranscript.Available(
                        listOf(
                            TranscriptMessage(TranscriptMessage.Speaker.USER, "Check homelab"),
                            TranscriptMessage(TranscriptMessage.Speaker.HERMES, "All six containers are running."),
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
        checkTag(ConversationTags.CONTINUE_ON_PHONE)
        assertTextInsideCircleWhileScrolling(
            "transcript-handoff",
            listOf("Continue on phone", "Sent to phone", "Check homelab"),
        )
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
        assertTextInsideCircleWhileScrolling(
            "approval-handoff",
            listOf("Allow once", "Continue on phone"),
        )
        rule.onNodeWithTag(ApprovalTags.CONTINUE_ON_PHONE).assertExists()
        rule.onNodeWithTag(ApprovalTags.HANDOFF_STATUS).assertExists()
        screenshot("approval-handoff")
    }

    private fun sampleApproval(actionable: Boolean) = ApprovalRequest(
        requestId = "r1",
        sessionId = "s1",
        turnId = "t1",
        toolName = "terminal",
        summary = "docker ps --format '{{.Names}}'",
        argumentsJson = "{\n  \"command\": \"docker ps\"\n}",
        actionable = actionable,
    )
}

private const val EDGE_BAND = 0.15f

private const val LONG_REPLY = "All six containers are running. Jellyfin restarted two hours ago after an update. " +
    "Disk usage on the media pool is at 71 percent, up two points this week. Backups finished at 03:10 with no " +
    "errors.\n\nNothing needs your attention right now. I will check again tonight and tell you if a container " +
    "stops or the pool goes over 80 percent."

private const val DETAILS_JSON = "{\n  \"command\": \"docker ps --format '{{.Names}}: {{.Status}}'\",\n" +
    "  \"host\": \"nas.local\",\n  \"timeout_s\": 30,\n  \"workdir\": \"/srv/compose\",\n" +
    "  \"env\": {\n    \"DOCKER_HOST\": \"unix:///var/run/docker.sock\"\n  }\n}"

/** Pixel Watch 5, 41 mm: 408 x 408 px. */
@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xhdpi")
class RoundScreen408LayoutTest : RoundScreenLayoutTestBase(408)

/** Pixel Watch 5, 45 mm: 456 x 456 px. */
@Config(sdk = [35], qualifiers = "w228dp-h228dp-round-xhdpi")
class RoundScreen456LayoutTest : RoundScreenLayoutTestBase(456)
