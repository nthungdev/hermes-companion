package com.hermes.mobile.ui.chat

import android.app.Activity
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.testing.FakeAttachmentClient
import com.hermes.mobile.testing.FakeSource
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.pngBytes
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.testing.textBytes
import com.hermes.mobile.ui.DraftKey
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.watch.protocol.AttachmentKind
import com.hermes.watch.protocol.AttachmentRules
import com.hermes.watch.protocol.TransportMode
import java.io.ByteArrayInputStream
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Add to chat inside the whole phone app: gating, the pickers, the chips and the send. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
class AttachmentsRootTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = FakeAttachmentClient()
    private lateinit var harness: RootHarness

    @After
    fun tearDown() = scope.cancel()

    private fun launch(mode: ThemeMode = ThemeMode.DARK, fontScale: Float? = null) {
        harness = RootHarness(scope, initialDemoMode = false, profiles = routineProfiles, realClient = client)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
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
                        windowAdaptiveInfo = WindowAdaptiveInfo(WindowSizeClass.compute(390f, 844f), Posture()),
                    )
                }
            }
        }
        scope.launch { harness.gateway.ensureConnected() }
        settle()
    }

    private fun settle() {
        repeat(5) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            rule.waitForIdle()
        }
    }

    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun openMenu() = tap("composer-add-button")

    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    private fun shot(name: String) =
        saveScreenshot("attachments-screenshots", name, rule.onRoot().captureToImage().asAndroidBitmap())

    private fun add(kind: AttachmentKind, source: FakeSource) {
        rule.runOnIdle { harness.chat.attachments.add(kind, source) }
        settle()
    }

    private fun document(name: String = "agenda.txt") = FakeSource(name, textBytes, "text/plain")

    private fun image(name: String = "trail.png") = FakeSource(name, pngBytes, "image/png")

    private fun assertNoAttachmentUi() {
        openMenu()
        assertEquals(0, count("add-option-attach-image"))
        assertEquals(0, count("add-option-attach-document"))
        rule.onNodeWithText("Add image").assertDoesNotExist()
        rule.onNodeWithText("Add document").assertDoesNotExist()
        rule.onNodeWithTag("staged-attachments").assertDoesNotExist()
        assertTrue(client.calls.isEmpty())
    }

    private fun hidden(mode: ThemeMode, suffix: String) {
        client.capabilities = setOf("event-replay-v1", "slash-exec-attachments-v1")
        launch(mode)
        assertNoAttachmentUi()
        shot("hidden-capability-absent-$suffix")
        rule.onNodeWithTag("composer").assertIsDisplayed()
    }

    @Test
    fun absentCapabilityShowsNoAttachmentControlsDark() = hidden(ThemeMode.DARK, "dark")

    @Test
    fun absentCapabilityShowsNoAttachmentControlsLight() = hidden(ThemeMode.LIGHT, "light")

    @Test
    fun httpOnlyShowsNoAttachmentControls() {
        client.mode = TransportMode.HTTP_SSE
        launch()
        assertNoAttachmentUi()
    }

    @Test
    fun fileOnlyOffersOnlyTheDocumentRow() {
        client.capabilities = setOf("file.attach")
        launch()
        openMenu()
        assertEquals(1, count("add-option-attach-document"))
        assertEquals(0, count("add-option-attach-image"))
    }

    @Test
    fun imageOnlyOffersOnlyTheImageRow() {
        client.capabilities = setOf("image.attach_bytes")
        launch()
        openMenu()
        assertEquals(1, count("add-option-attach-image"))
        assertEquals(0, count("add-option-attach-document"))
    }

    private fun menu(mode: ThemeMode, suffix: String) {
        launch(mode)
        openMenu()
        rule.onNodeWithTag("add-option-attach-image").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("add-option-attach-document").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        shot("menu-$suffix")
    }

    @Test
    fun menuDark() = menu(ThemeMode.DARK, "dark")

    @Test
    fun menuLight() = menu(ThemeMode.LIGHT, "light")

    private fun staged(mode: ThemeMode, suffix: String) {
        launch(mode)
        add(AttachmentKind.DOCUMENT, document())
        add(AttachmentKind.IMAGE, image("a-very-long-photo-name-from-the-weekend-trail-walk.png"))
        client.hold = CompletableDeferred()
        add(AttachmentKind.DOCUMENT, document("notes.md"))
        rule.onNodeWithText("agenda.txt").assertIsDisplayed()
        rule.onNodeWithText("Uploading", substring = true, useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove notes.md").assertIsDisplayed()
        rule.runOnIdle { harness.chat.onDraftChange("Summarize these for Friday") }
        settle()
        rule.onNodeWithTag("composer-send-button").assertIsNotEnabled()
        shot("staged-uploading-$suffix")

        client.hold!!.complete(Unit)
        settle()
        rule.onNodeWithTag("composer-send-button").assertIsEnabled()
        shot("staged-ready-$suffix")

        tap("composer-send-button")
        val (_, text, images) = client.prompts.single()
        assertTrue(text.startsWith("Summarize these for Friday\n\n@file:attachments/agenda.txt"))
        assertEquals(1, images.size)
        rule.onNodeWithTag("staged-attachments").assertDoesNotExist()
        // The cards stand in for the reference lines the gateway received.
        rule.onNodeWithText("@file:", substring = true, useUnmergedTree = true).assertDoesNotExist()
        // The chat title and the bubble.
        rule.onAllNodesWithText("Summarize these for Friday", useUnmergedTree = true).assertCountEquals(2)
        shot("sent-$suffix")
    }

    @Test
    fun stagedDark() = staged(ThemeMode.DARK, "dark")

    @Test
    fun stagedLight() = staged(ThemeMode.LIGHT, "light")

    private fun sizeError(mode: ThemeMode, suffix: String, fontScale: Float? = null) {
        launch(mode, fontScale)
        add(AttachmentKind.DOCUMENT, document())
        add(AttachmentKind.IMAGE, FakeSource("panorama.png", pngBytes, "image/png", AttachmentRules.MAX_BYTES + 1L))
        rule.onNodeWithTag("attachment-error").assertIsDisplayed()
        rule.onNodeWithText("panorama.png is larger than 8 MB.").assertIsDisplayed()
        shot("size-error-$suffix")
        rule.onNodeWithContentDescription("Dismiss attachment error").performClick()
        settle()
        rule.onNodeWithTag("attachment-error").assertDoesNotExist()
        rule.onNodeWithText("agenda.txt").assertIsDisplayed()
    }

    @Test
    fun sizeErrorDark() = sizeError(ThemeMode.DARK, "dark")

    @Test
    fun sizeErrorLight() = sizeError(ThemeMode.LIGHT, "light")

    @Test
    fun sizeErrorAtTwiceTheTextSize() = sizeError(ThemeMode.DARK, "large-text-dark", fontScale = 2f)

    @Test
    fun removingAChipBeforeSendLeavesItOut() {
        launch()
        add(AttachmentKind.DOCUMENT, document())
        add(AttachmentKind.IMAGE, image())

        rule.onNodeWithContentDescription("Remove trail.png").performClick()
        settle()
        rule.onNodeWithText("trail.png").assertDoesNotExist()
        rule.runOnIdle { harness.chat.onDraftChange("Only the agenda") }
        settle()
        tap("composer-send-button")

        assertEquals(emptyList<String>(), client.prompts.single().third)
    }

    private fun startedPicker(): Intent {
        val started = Shadows.shadowOf(rule.activity).nextStartedActivityForResult
        return started.intent
    }

    private fun answerPicker(intent: Intent, uri: Uri?) {
        Shadows.shadowOf(rule.activity).receiveResult(
            intent,
            if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
            Intent().setData(uri),
        )
        settle()
    }

    private fun content(uri: String, bytes: ByteArray): Uri = Uri.parse(uri).also {
        Shadows.shadowOf(rule.activity.contentResolver).registerInputStreamSupplier(it) { ByteArrayInputStream(bytes) }
    }

    private fun awaitChips(expected: Int) {
        // The picked file is read on the IO dispatcher.
        rule.waitUntil(5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            harness.chat.attachments.state.value.let { it.items.size == expected && !it.uploading || it.error != null }
        }
        settle()
    }

    @Test
    fun theDocumentPickerStagesTheChosenFile() {
        launch()
        openMenu()
        tap("add-option-attach-document")
        val picker = startedPicker()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)

        answerPicker(picker, content("content://com.example.files/docs/agenda.txt", textBytes))
        awaitChips(1)

        rule.onNodeWithText("agenda.txt").assertIsDisplayed()
        assertEquals(listOf("create s1", "document s1 agenda.txt"), client.calls)
    }

    @Test
    fun theImagePickerStagesTheChosenPhoto() {
        launch()
        openMenu()
        tap("add-option-attach-image")

        answerPicker(startedPicker(), content("content://com.example.photos/42/trail.png", pngBytes))
        awaitChips(1)

        assertEquals(listOf("create s1", "image s1 trail.png"), client.calls)
    }

    @Test
    fun backingOutOfThePickerStagesNothing() {
        launch()
        openMenu()
        tap("add-option-attach-document")

        answerPicker(startedPicker(), null)

        rule.onNodeWithTag("staged-attachments").assertDoesNotExist()
        rule.onNodeWithTag("attachment-error").assertDoesNotExist()
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun aFilePathOrThisAppsOwnContentIsNeverRead() {
        launch()
        val own = "content://${rule.activity.packageName}.provider/private.txt"
        val prefixed = "content://0@${rule.activity.packageName}.provider/private.txt"
        val shouting = "content://${rule.activity.packageName.uppercase()}.provider/private.txt"
        // A provider of this app whose authority does not start with the package name.
        Shadows.shadowOf(rule.activity.packageManager).addOrUpdateProvider(
            ProviderInfo().apply {
                authority = "hermes-files"
                name = "PrivateFiles"
                packageName = rule.activity.packageName
            },
        )
        val unprefixed = "content://hermes-files/private.txt"
        val path = "file:///data/data/${rule.activity.packageName}/files/private.txt"
        for (uri in listOf(path, own, prefixed, shouting, unprefixed)) {
            openMenu()
            tap("add-option-attach-document")
            answerPicker(startedPicker(), content(uri, textBytes))
            awaitChips(0)
            rule.onNodeWithText("Permission to read the file was denied.").assertIsDisplayed()
            assertTrue(client.calls.isEmpty())
        }
    }

    @Test
    fun aDraftInAProjectOffersNoStagingUntilItHasASession() {
        val draft = DraftKey.forNewDraft(profileId = "studio", projectId = "proj-1")
        assertFalse(allowsStaging(null, draft))
        assertTrue(allowsStaging("s1", draft))
        assertTrue(allowsStaging(null, DraftKey.forNewDraft(profileId = "studio")))
        assertTrue(allowsStaging(null, null))
    }
}
