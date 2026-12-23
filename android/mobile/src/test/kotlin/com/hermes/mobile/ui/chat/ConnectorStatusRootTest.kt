package com.hermes.mobile.ui.chat

import android.os.Looper
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.testing.FakeConnectorClient
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.mixedConnectors
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.TransportMode
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Connector status inside the whole phone app: gating, the dialog's states and what it never does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class ConnectorStatusRootTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeConnectorClient()
    private lateinit var harness: RootHarness

    @After
    fun tearDown() = scope.cancel()

    private fun launch(
        mode: ThemeMode = ThemeMode.DARK,
        width: Float = 390f,
        height: Float = 844f,
        session: String? = "session-1",
    ) {
        harness = RootHarness(scope, initialDemoMode = false, profiles = routineProfiles, realClient = client)
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = mode)) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = WindowAdaptiveInfo(WindowSizeClass.compute(width, height), Posture()),
                )
            }
        }
        scope.launch { harness.gateway.ensureConnected() }
        settle()
        session?.let { openSession(it) }
        rule.onNodeWithTag("composer").assertIsDisplayed()
    }

    private fun openSession(id: String) {
        harness.chat.openSessionById(id, "Planning")
        settle()
    }

    private fun settle() {
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun openConnectors() {
        click("composer-add-button")
        click("add-option-connector-status")
    }

    private fun dialogShot(name: String) =
        saveScreenshot("connectors-screenshots", name, rule.onNode(isDialog()).captureToImage().asAndroidBitmap())

    private fun menuShot(name: String) = saveScreenshot(
        "connectors-screenshots",
        name,
        rule.onNodeWithTag("add-to-chat-menu").captureToImage().asAndroidBitmap(),
    )

    /** The dialog has its close button, and a retry after a failure. Nothing connects an account. */
    private fun assertOnlyClickable(vararg tags: String) {
        val inDialog = hasClickAction() and hasAnyAncestor(hasTestTag("connector-status"))
        val found = rule.onAllNodes(inDialog).fetchSemanticsNodes()
            .map { it.config.getOrElse(SemanticsProperties.TestTag) { "untagged" } }
        assertEquals(tags.toList(), found)
    }

    private fun assertNoConnectorControl() {
        // With no quick prompts or verified tools the Add button itself is disabled.
        click("composer-add-button")
        assertEquals(0, count("add-option-connector-status"))
        assertEquals(0, count("connector-status"))
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun absentCapabilityShowsNoControl() {
        client.capabilities = setOf("event-replay-v1", "connectors.connect")
        launch()
        assertNoConnectorControl()
    }

    @Test
    fun httpOnlyShowsNoControl() {
        client.mode = TransportMode.HTTP_SSE
        launch()
        assertNoConnectorControl()
    }

    @Test
    fun aNewChatShowsNoControlAndNoSessionIsCreatedForIt() {
        launch(session = null)
        assertNoConnectorControl()
        assertTrue(client.writes.isEmpty())
    }

    @Test
    fun entryAndMixedStatesDark() = entryAndList(ThemeMode.DARK, "dark")

    @Test
    fun entryAndMixedStatesLight() = entryAndList(ThemeMode.LIGHT, "light")

    private fun entryAndList(mode: ThemeMode, suffix: String) {
        launch(mode)
        click("composer-add-button")
        rule.onNodeWithTag("add-option-connector-status").assertIsDisplayed()
        rule.onNodeWithText("Read only, for this chat").assertIsDisplayed()
        assertTrue("Nothing is read before the list is opened", client.calls.isEmpty())
        menuShot("entry-$suffix")

        click("add-option-connector-status")
        rule.onNodeWithText("Status for this chat. To connect or change an account, use Hermes.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close connector status").assertIsDisplayed()
        listOf(
            "gmail, Connected",
            "slack, Pending",
            "google-calendar, Expired",
            "github, Failed",
            "notion, Not connected",
            "linear, Turned off",
            "dropbox, Unknown",
        ).forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
        val row = rule.onNodeWithTag("connector-row-gmail").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(200.dp)
        assertTrue(SemanticsActions.OnClick !in row.fetchSemanticsNode().config)
        assertOnlyClickable("connector-status-close")
        dialogShot("list-$suffix")
        assertEquals(listOf("https://studio.example.com" to "session-1"), client.calls.toList())
        assertTrue(client.writes.isEmpty())
    }

    @Test
    fun loadingThenEmptyDark() = loadingThenEmpty(ThemeMode.DARK, "dark")

    @Test
    fun loadingThenEmptyLight() = loadingThenEmpty(ThemeMode.LIGHT, "light")

    private fun loadingThenEmpty(mode: ThemeMode, suffix: String) {
        client.connectors = emptyList()
        val gate = CompletableDeferred<Unit>()
        client.hold = gate
        launch(mode)
        openConnectors()
        rule.onNodeWithTag("connectors-loading").assertIsDisplayed()
        gate.complete(Unit)
        settle()
        rule.onNodeWithTag("connectors-empty").assertIsDisplayed()
        assertOnlyClickable("connector-status-close")
        dialogShot("empty-$suffix")
        click("connector-status-close")
        assertEquals(0, count("connector-status"))
    }

    @Test
    fun errorAndRetryDark() = errorAndRetry(ThemeMode.DARK, "dark")

    @Test
    fun errorAndRetryLight() = errorAndRetry(ThemeMode.LIGHT, "light")

    private fun errorAndRetry(mode: ThemeMode, suffix: String) {
        client.answer = GatewayOpResult.Failed("timed out")
        launch(mode)
        openConnectors()
        rule.onNodeWithTag("connectors-error").assertIsDisplayed()
        rule.onNodeWithTag("connectors-retry").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertOnlyClickable("connector-status-close", "connectors-retry")
        dialogShot("error-$suffix")
        client.answer = null
        click("connectors-retry")
        rule.onNodeWithTag("connector-row-gmail").assertIsDisplayed()
    }

    @Test
    fun hiddenNamesAreCountedAboveTheRows() {
        client.answer = GatewayOpResult.Ok(
            SessionConnectorStatus(true, listOf(GatewayConnector("gmail", ConnectorStatus.CONNECTED)), hidden = 1),
        )
        launch()
        openConnectors()
        rule.onNodeWithText("1 connector isn't shown because its name has an unexpected format.").assertIsDisplayed()
        rule.onNodeWithTag("connector-row-gmail").assertIsDisplayed()
    }

    @Test
    fun onlyHiddenNamesNeverReadAsAnEmptyList() {
        client.answer = GatewayOpResult.Ok(SessionConnectorStatus(true, emptyList(), hidden = 2))
        launch()
        openConnectors()
        rule.onNodeWithText("2 connectors aren't shown because their names have an unexpected format.").assertIsDisplayed()
        assertEquals(0, count("connectors-empty"))
    }

    @Test
    fun aChatWithoutConnectorToolsSaysSo() {
        client.answer = GatewayOpResult.Ok(SessionConnectorStatus(false, emptyList()))
        launch()
        openConnectors()
        rule.onNodeWithTag("connectors-off").assertIsDisplayed()
    }

    @Test
    fun deniedSaysSoAndRemovesTheControl() {
        client.answer = GatewayOpResult.Denied
        launch()
        openConnectors()
        rule.onNodeWithTag("connectors-denied").assertIsDisplayed()
        assertEquals(0, count("connectors-retry"))
        click("connector-status-close")
        click("composer-add-button")
        assertEquals(0, count("add-option-connector-status"))
    }

    @Test
    fun switchingChatsDropsTheListAndAsksForTheNewSession() {
        client.answer = GatewayOpResult.Failed("timed out")
        launch()
        openConnectors()
        openSession("session-2")
        assertEquals(0, count("connector-status"))
        assertTrue(harness.chat.connectors.state.value.connectors.isEmpty())
        client.answer = null
        openConnectors()
        assertEquals(0, count("connectors-error"))
        assertEquals("session-2", client.calls.last().second)
    }

    @Test
    fun aNewChatClosesTheListAndHidesTheControl() {
        launch()
        openConnectors()
        scope.launch { harness.chat.newChat() }
        settle()
        assertEquals(0, count("connector-status"))
        click("composer-add-button")
        assertEquals(0, count("add-option-connector-status"))
    }

    @Test
    fun disconnectingClosesTheListAndHidesTheControl() {
        launch()
        openConnectors()
        client.emit(ConnectionState.Reconnecting(1, null))
        settle()
        assertEquals(0, count("connector-status"))
        click("composer-add-button")
        assertEquals(0, count("add-option-connector-status"))
    }

    @Test
    fun switchingProfilesNeverShowsTheOldProfilesList() {
        launch()
        openConnectors()
        scope.launch {
            harness.configStore.selectProfile("homelab")
            harness.gateway.ensureConnected()
        }
        settle()
        assertEquals(0, count("connector-status"))
        client.connectors = listOf(GatewayConnector("home-assistant", ConnectorStatus.CONNECTED))
        openSession("session-9")
        openConnectors()
        assertEquals(0, count("connector-row-gmail"))
        rule.onNodeWithTag("connector-row-home-assistant").assertIsDisplayed()
        assertEquals("https://home.example.com" to "session-9", client.calls.last())
    }

    @Test
    fun leavingChatClosesTheList() {
        launch()
        openConnectors()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        assertEquals(0, count("connector-status"))
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
    fun narrowPhoneAtLargeTextKeepsEverythingReachable() = largeText(320f, 640f, "narrow")

    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h915dp-xhdpi")
    fun pixel7AtLargeText() = largeText(411f, 915f, "pixel7")

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedFoldAtLargeText() = largeText(851f, 882f, "fold")

    private fun largeText(width: Float, height: Float, name: String) {
        val long = "company-knowledge-base-and-document-archive"
        client.connectors = listOf(GatewayConnector(long, ConnectorStatus.CONNECTED)) + mixedConnectors
        // A dialog window reads the system font scale, so a LocalDensity override would not reach it.
        RuntimeEnvironment.setFontScale(2f)
        launch(width = width, height = height)
        openConnectors()
        // Twice the usual title height, or the scale never reached the dialog.
        rule.onNodeWithText("Connectors").assertHeightIsAtLeast(40.dp)
        rule.onNodeWithTag("connector-status-close").assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        rule.onNodeWithTag("connector-status-list").performScrollToNode(hasTestTag("connector-row-$long"))
        rule.onNodeWithTag("connector-row-$long").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        dialogShot("large-text-$name-dark")
        // The last row is reachable too.
        rule.onNodeWithTag("connector-status-list").performScrollToNode(hasTestTag("connector-row-dropbox"))
        rule.onNodeWithContentDescription("dropbox, Unknown").assertIsDisplayed()
    }
}
