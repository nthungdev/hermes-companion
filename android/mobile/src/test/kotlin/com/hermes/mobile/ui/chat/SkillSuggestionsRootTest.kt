package com.hermes.mobile.ui.chat

import android.os.Looper
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.testing.FakeSkillClient
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.testing.studioSkills
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewaySkill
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

/** Skill suggestions inside the whole phone app: gating, the dialog's states and the draft. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class SkillSuggestionsRootTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeSkillClient()
    private lateinit var harness: RootHarness

    @After
    fun tearDown() = scope.cancel()

    private fun launch(mode: ThemeMode = ThemeMode.DARK, width: Float = 390f, height: Float = 844f) {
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
        rule.onNodeWithTag("composer").assertIsDisplayed()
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

    private fun openSkills() {
        click("composer-add-button")
        click("add-option-suggest-skill")
    }

    private val composerField get() = rule.onNode(hasSetTextAction())

    private val draft get() = harness.chat.state.value.draftPrompt

    private val selection
        get() = composerField.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    private fun shot(name: String) =
        saveScreenshot("skills-screenshots", name, rule.onRoot().captureToImage().asAndroidBitmap())

    private fun dialogShot(name: String) =
        saveScreenshot("skills-screenshots", name, rule.onNode(isDialog()).captureToImage().asAndroidBitmap())

    private fun menuShot(name: String) =
        saveScreenshot("skills-screenshots", name, rule.onNodeWithTag("add-to-chat-menu").captureToImage().asAndroidBitmap())

    private fun assertNoSkillControl() {
        // With no quick prompts or verified tools the Add button itself is disabled.
        click("composer-add-button")
        assertEquals(0, count("add-option-suggest-skill"))
        assertEquals(0, count("skill-suggestions"))
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun absentCapabilityShowsNoControl() {
        client.capabilities = setOf("event-replay-v1", "skills.manage")
        launch()
        assertNoSkillControl()
    }

    @Test
    fun httpOnlyShowsNoControl() {
        client.mode = TransportMode.HTTP_SSE
        launch()
        assertNoSkillControl()
    }

    @Test
    fun entryAndListDark() = entryAndList(ThemeMode.DARK, "dark")

    @Test
    fun entryAndListLight() = entryAndList(ThemeMode.LIGHT, "light")

    private fun entryAndList(mode: ThemeMode, suffix: String) {
        launch(mode)
        composerField.performTextInput("Draft the notes")
        settle()
        click("composer-add-button")
        rule.onNodeWithTag("add-option-suggest-skill").assertIsDisplayed()
        rule.onNodeWithText("Adds text to your message").assertIsDisplayed()
        menuShot("entry-$suffix")

        click("add-option-suggest-skill")
        rule.onNodeWithText("Adds a line to your message. Hermes decides whether to use the skill.").assertIsDisplayed()
        rule.onNodeWithText("writing").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close skill suggestions").assertIsDisplayed()
        val row = rule.onNodeWithTag("skill-row-release-notes")
        row.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(200.dp)
        assertEquals("Add to message", row.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        dialogShot("list-$suffix")

        click("skill-row-release-notes")
        assertEquals(0, count("skill-suggestions"))
        assertEquals("Draft the notes Use the release-notes skill.", draft)
        composerField.assertTextContains("Draft the notes Use the release-notes skill.")
        assertEquals(TextRange(draft.length), selection)
        assertTrue("Picking a skill sends nothing", client.prompts.isEmpty())
        shot("inserted-$suffix")
    }

    @Test
    fun theSuggestionGoesAtTheCursor() {
        launch()
        composerField.performTextInput("Before after")
        composerField.performTextInputSelection(TextRange(6))
        settle()
        openSkills()
        click("skill-row-changelog")
        assertEquals("Before Use the changelog skill. after", draft)
        assertEquals(TextRange("Before Use the changelog skill.".length), selection)
    }

    @Test
    fun loadingThenEmptyDark() = loadingThenEmpty(ThemeMode.DARK, "dark")

    @Test
    fun loadingThenEmptyLight() = loadingThenEmpty(ThemeMode.LIGHT, "light")

    private fun loadingThenEmpty(mode: ThemeMode, suffix: String) {
        client.skills["https://studio.example.com"] = emptyList()
        val gate = CompletableDeferred<Unit>()
        client.hold = gate
        launch(mode)
        openSkills()
        rule.onNodeWithTag("skills-loading").assertIsDisplayed()
        gate.complete(Unit)
        settle()
        rule.onNodeWithTag("skills-empty").assertIsDisplayed()
        dialogShot("empty-$suffix")
        click("skill-suggestions-close")
        assertEquals(0, count("skill-suggestions"))
        assertEquals("", draft)
    }

    @Test
    fun errorAndRetryDark() = errorAndRetry(ThemeMode.DARK, "dark")

    @Test
    fun errorAndRetryLight() = errorAndRetry(ThemeMode.LIGHT, "light")

    private fun errorAndRetry(mode: ThemeMode, suffix: String) {
        client.answer = GatewayOpResult.Failed("timed out")
        launch(mode)
        openSkills()
        rule.onNodeWithTag("skills-error").assertIsDisplayed()
        rule.onNodeWithTag("skills-retry").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        dialogShot("error-$suffix")
        client.answer = null
        click("skills-retry")
        rule.onNodeWithTag("skill-row-meeting-notes").assertIsDisplayed()
    }

    @Test
    fun deniedSaysSoAndRemovesTheControl() {
        client.answer = GatewayOpResult.Denied
        launch()
        openSkills()
        rule.onNodeWithTag("skills-denied").assertIsDisplayed()
        assertEquals(0, count("skills-retry"))
        click("skill-suggestions-close")
        click("composer-add-button")
        assertEquals(0, count("add-option-suggest-skill"))
    }

    @Test
    fun aNewChatClosesTheListAndKeepsNothing() {
        launch()
        openSkills()
        scope.launch { harness.chat.newChat() }
        settle()
        assertEquals(0, count("skill-suggestions"))
        assertTrue(harness.chat.skills.state.value.skills.isEmpty())
    }

    @Test
    fun disconnectingClosesTheListAndHidesTheControl() {
        launch()
        openSkills()
        client.emit(ConnectionState.Reconnecting(1, null))
        settle()
        assertEquals(0, count("skill-suggestions"))
        click("composer-add-button")
        assertEquals(0, count("add-option-suggest-skill"))
    }

    @Test
    fun switchingProfilesListsOnlyTheNewProfilesSkills() {
        launch()
        openSkills()
        scope.launch {
            harness.configStore.selectProfile("homelab")
            harness.gateway.ensureConnected()
        }
        settle()
        assertEquals(0, count("skill-suggestions"))
        openSkills()
        assertEquals(0, count("skill-row-release-notes"))
        rule.onNodeWithTag("skill-row-backup-check").assertIsDisplayed()
        assertEquals("https://home.example.com", client.calls.last())
    }

    @Test
    fun leavingChatClosesTheList() {
        launch()
        openSkills()
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        rule.onNodeWithTag("nav-chat").performClick()
        settle()
        assertEquals(0, count("skill-suggestions"))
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
        client.skills["https://studio.example.com"] =
            listOf(GatewaySkill("quarterly-planning-and-retrospective-facilitation", "general")) + studioSkills
        // A dialog window reads the system font scale, so a LocalDensity override would not reach it.
        RuntimeEnvironment.setFontScale(2f)
        launch(width = width, height = height)
        openSkills()
        // Twice the usual title height, or the scale never reached the dialog.
        rule.onNodeWithText("Suggest a skill").assertHeightIsAtLeast(40.dp)
        rule.onNodeWithTag("skill-suggestions-close").assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        val long = rule.onNodeWithTag("skill-row-quarterly-planning-and-retrospective-facilitation")
        rule.onNodeWithTag("skill-suggestions-list")
            .performScrollToNode(hasTestTag("skill-row-quarterly-planning-and-retrospective-facilitation"))
        long.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        dialogShot("large-text-$name-dark")
        rule.onNodeWithTag("skill-suggestions-list").performScrollToNode(hasTestTag("skill-row-changelog"))
        click("skill-row-changelog")
        assertEquals("Use the changelog skill.", draft)
    }
}
