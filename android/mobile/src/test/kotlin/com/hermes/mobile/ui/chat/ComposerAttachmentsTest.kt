package com.hermes.mobile.ui.chat

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.testing.FakeAttachmentClient
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeSource
import com.hermes.mobile.testing.pngBytes
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.textBytes
import com.hermes.watch.protocol.AttachmentKind
import com.hermes.watch.protocol.AttachmentRules
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TransportMode
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Staging through the chat view model over the real [MobileGatewayManager], so profile binding is covered. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComposerAttachmentsTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val client = FakeAttachmentClient()
    private val store = FakeMobileConfigStore(initialProfiles = routineProfiles)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Subject(val gateway: MobileGatewayManager, val chat: ChatViewModel) {
        val attachments get() = chat.attachments
        val state get() = chat.attachments.state.value
        val names get() = state.items.map { it.name }
    }

    private fun stagingTest(connect: Boolean = true, block: suspend TestScope.(Subject) -> Unit) = runTest(dispatcher) {
        val gateway = MobileGatewayManager(store, client, { client }, client, backgroundScope)
        val chat = ChatViewModel(gateway, store)
        if (connect) gateway.ensureConnected().getOrThrow()
        block(Subject(gateway, chat))
    }

    private fun Subject.document(name: String = "agenda.txt") =
        attachments.add(AttachmentKind.DOCUMENT, FakeSource(name, textBytes, "text/plain"))

    private fun Subject.image(name: String = "trail.png") =
        attachments.add(AttachmentKind.IMAGE, FakeSource(name, pngBytes, "image/png"))

    @Test
    fun eachKindIsOfferedOnlyWhenAdvertised() {
        for ((capabilities, expected) in listOf(
            setOf("file.attach") to (true to false),
            setOf("image.attach_bytes") to (false to true),
            setOf("file.attach", "image.attach_bytes") to (true to true),
            setOf("event-replay-v1", "slash-exec-attachments-v1") to (false to false),
        )) {
            client.capabilities = capabilities
            stagingTest {
                assertEquals("$capabilities", expected, it.state.documents to it.state.images)
                it.document()
                it.image()
                assertEquals("$capabilities", listOf(expected.first, expected.second).count { on -> on }, it.state.items.size)
            }
            client.calls.clear()
        }
    }

    @Test
    fun httpOnlyAndDisconnectedOfferAndSendNothing() {
        stagingTest(connect = false) {
            assertFalse(it.state.documents || it.state.images)
            it.document()
            assertTrue(client.calls.isEmpty())
            assertEquals(ConnectionState.Disconnected, it.gateway.connectionState.value)
        }
        client.mode = TransportMode.HTTP_SSE
        stagingTest {
            assertFalse(it.state.documents || it.state.images)
            it.image()
            assertTrue(client.calls.isEmpty())
        }
    }

    @Test
    fun imagesAreNotOfferedWithoutASessionAuthority() {
        client.sessionAuthority = false
        stagingTest {
            assertEquals(true to false, it.state.documents to it.state.images)
        }
    }

    @Test
    fun aNewChatGetsOneSessionAndTheNextPromptNamesWhatWasStaged() = stagingTest {
        it.document()
        it.image()

        assertEquals(listOf("create s1", "document s1 agenda.txt", "image s1 trail.png"), client.calls)
        assertEquals("s1", it.chat.state.value.sessionId)
        assertFalse(it.state.uploading)

        it.chat.sendPrompt("Review these")

        assertEquals(
            Triple("s1", "Review these\n\n@file:attachments/agenda.txt", listOf("/srv/cache/trail.png")),
            client.prompts.single(),
        )
        assertEquals("Review these", it.chat.state.value.sessionTitle)
        assertTrue(it.state.items.isEmpty())
        val sent = it.chat.state.value.messages.single()
        assertEquals(listOf("agenda.txt", "trail.png"), it.chat.state.value.messageAttachments.getValue(sent.id).map { f -> f.name })
        assertEquals("No second session", 1, client.calls.count { call -> call.startsWith("create") })
    }

    @Test
    fun aRemovedFileIsNotSent() = stagingTest {
        it.document()
        it.image()

        it.state.items.forEach { item -> it.attachments.remove(item.id) }
        it.chat.sendPrompt("Plain")

        assertEquals(Triple("s1", "Plain", emptyList<String>()), client.prompts.single())
    }

    @Test
    fun sendWaitsForTheAcknowledgement() = stagingTest {
        client.hold = CompletableDeferred()
        it.image()

        assertTrue(it.state.uploading)
        assertFalse(it.chat.canSendPrompt("Now"))
        it.chat.sendPrompt("Now")
        assertTrue(client.prompts.isEmpty())

        client.hold!!.complete(Unit)

        assertFalse(it.state.uploading)
        assertTrue(it.chat.canSendPrompt("Now"))
    }

    @Test
    fun removingAnUploadDropsItsLateAcknowledgement() = stagingTest {
        client.hold = CompletableDeferred()
        it.image()

        it.attachments.remove(it.state.items.single().id)
        client.hold!!.complete(Unit)

        assertTrue(it.state.items.isEmpty())
        assertNull(it.state.error)
        it.chat.sendPrompt("Without")
        assertEquals(emptyList<String>(), client.prompts.single().third)
    }

    @Test
    fun aMissingAcknowledgementIsNotStaged() = stagingTest {
        client.uploadFailure = GatewayOpResult.Malformed
        it.document()

        assertTrue(it.state.items.isEmpty())
        assertEquals("The gateway didn't accept agenda.txt.", it.state.error)
        assertTrue("The kind stays offered", it.state.documents)
    }

    @Test
    fun denialHidesThatKindUntilTheNextConnection() = stagingTest {
        client.uploadFailure = GatewayOpResult.Denied
        it.image()

        assertEquals("The gateway refused images for this sign-in.", it.state.error)
        assertEquals(true to false, it.state.documents to it.state.images)

        client.uploadFailure = null
        it.gateway.reconnectActiveProfile().getOrThrow()

        assertEquals(true to true, it.state.documents to it.state.images)
    }

    @Test
    fun sizeAndTypeAreRefusedWithoutAnUpload() = stagingTest {
        val huge = FakeSource("video.png", pngBytes, "image/png", reportedSize = AttachmentRules.MAX_BYTES + 1L)
        it.attachments.add(AttachmentKind.IMAGE, huge)
        assertEquals("video.png is larger than 8 MB.", it.state.error)
        assertEquals("A declared size over the limit is not read", 0, huge.reads)

        // A provider that reports no size is still held to the limit.
        it.attachments.add(
            AttachmentKind.DOCUMENT,
            FakeSource("big.txt", ByteArray(AttachmentRules.MAX_BYTES + 100) { 'a'.code.toByte() }, "text/plain", reportedSize = null),
        )
        assertEquals("big.txt is larger than 8 MB.", it.state.error)

        it.attachments.add(AttachmentKind.IMAGE, FakeSource("notes.png", textBytes, "image/png"))
        assertEquals("notes.png isn't a PNG, JPEG, GIF or WebP image.", it.state.error)
        it.attachments.add(AttachmentKind.DOCUMENT, FakeSource("app.apk", textBytes, "application/zip"))
        assertTrue(it.state.error!!.startsWith("app.apk isn't a supported document."))
        it.attachments.add(AttachmentKind.DOCUMENT, FakeSource("empty.txt", ByteArray(0), "text/plain"))
        assertEquals("empty.txt is empty.", it.state.error)

        assertTrue(it.state.items.isEmpty())
        assertTrue("Nothing reached the gateway, not even a new session", client.calls.isEmpty())
    }

    @Test
    fun readPermissionAndReadFailuresAreReported() = stagingTest {
        it.attachments.add(AttachmentKind.DOCUMENT, FakeSource("a.txt", textBytes, failure = SecurityException("denied")))
        assertEquals("Permission to read a.txt was denied.", it.state.error)
        it.attachments.add(AttachmentKind.DOCUMENT, FakeSource("b.txt", textBytes, failure = IOException("gone")))
        assertEquals("Couldn't read b.txt.", it.state.error)
        it.attachments.dismissError()
        assertNull(it.state.error)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun atMostTenFilesAreStaged() = stagingTest {
        repeat(AttachmentRules.MAX_STAGED + 1) { index -> it.document("f$index.txt") }

        assertEquals(AttachmentRules.MAX_STAGED, it.state.items.size)
        assertTrue(it.state.full)
        assertEquals("You can attach up to 10 files.", it.state.error)
    }

    @Test
    fun anotherChatClearsStagedFilesAndCancelsUploads() = stagingTest {
        it.document()
        client.hold = CompletableDeferred()
        it.image()

        it.chat.openSession(SessionSummary("other", "Other", null, null))
        client.hold!!.complete(Unit)

        assertTrue(it.state.items.isEmpty())
        assertNull(it.state.error)
        it.chat.sendPrompt("Here")
        assertEquals(Triple("other", "Here", emptyList<String>()), client.prompts.single())
    }

    @Test
    fun aNewChatClearsStagedFiles() = stagingTest {
        it.document()

        it.chat.newChat()

        assertTrue(it.state.items.isEmpty())
        assertNull(it.chat.state.value.sessionId)
    }

    @Test
    fun aProfileSwitchClearsStagedFilesAndDropsLateAnswers() = stagingTest {
        it.document()
        client.hold = CompletableDeferred()
        it.image()

        store.selectProfile("homelab")
        client.hold!!.complete(Unit)

        assertTrue(it.state.items.isEmpty())
        assertFalse(it.state.documents || it.state.images)
    }

    @Test
    fun aReconnectClearsStagedFiles() = stagingTest {
        it.document()

        client.emit(ConnectionState.Reconnecting(1, "lost"))
        client.emit(client.connected())

        assertTrue(it.state.items.isEmpty())
        assertEquals("The connection changed. Attach your files again.", it.state.error)
        assertTrue(it.state.documents)
    }

    @Test
    fun aPickIsBoundToTheChatItWasOpenedFrom() = stagingTest {
        assertTrue(it.attachments.pickStarted(AttachmentKind.DOCUMENT))
        it.chat.newChat()
        it.attachments.picked(AttachmentKind.DOCUMENT, FakeSource("late.txt", textBytes, "text/plain"))

        assertTrue(it.state.items.isEmpty())
        assertEquals("The chat changed. Attach the file again.", it.state.error)
        assertTrue(client.calls.isEmpty())

        it.attachments.pickStarted(AttachmentKind.DOCUMENT)
        it.attachments.picked(AttachmentKind.DOCUMENT, null)
        it.attachments.pickStarted(AttachmentKind.DOCUMENT)
        it.attachments.picked(AttachmentKind.DOCUMENT, FakeSource("kept.txt", textBytes, "text/plain"))
        assertEquals(listOf("kept.txt"), it.names)
    }

    @Test
    fun aRefusedPromptPutsTheFilesBackAndRetrySendsThemOnce() = stagingTest {
        it.document()
        it.image()
        client.submitFailure = GatewayException.Refused(4009, "busy")

        it.chat.sendPrompt("Review these")

        assertEquals(listOf("agenda.txt", "trail.png"), it.names)
        assertEquals("Review these", it.chat.state.value.lastFailedPrompt)

        client.submitFailure = null
        it.chat.retryLast()

        assertEquals(
            Triple("s1", "Review these\n\n@file:attachments/agenda.txt", listOf("/srv/cache/trail.png")),
            client.prompts.single(),
        )
        assertTrue(it.state.items.isEmpty())
    }

    /** A cancelled prompt offers no Retry, so the typed text has to come back with its files. */
    @Test
    fun aCancelledPromptPutsTheTextAndFilesBack() = stagingTest {
        it.document()
        client.submitFailure = GatewayException.PromptCancelled("Cancelled before the turn started")

        it.chat.sendPrompt("Review these")

        assertEquals(listOf("agenda.txt"), it.names)
        assertEquals("Review these", it.chat.state.value.draftPrompt)
        assertNull(it.chat.state.value.lastFailedPrompt)

        client.submitFailure = null
        it.chat.sendPrompt()

        assertEquals("Review these\n\n@file:attachments/agenda.txt", client.prompts.single().second)
    }

    @Test
    fun filesStagedInAnotherSessionAreNotPutBack() = stagingTest {
        it.document()
        val batch = it.attachments.takeForSend()

        it.attachments.restore(batch, "another-session")

        assertTrue(it.state.items.isEmpty())
        assertEquals("Attach the files again in this chat.", it.state.error)
    }

    @Test
    fun anUnknownOutcomeDoesNotPutTheFilesBack() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val database = Room.inMemoryDatabaseBuilder(context, ChatHistoryDatabase::class.java).allowMainThreadQueries().build()
        try {
            val history = RoomChatHistoryRepository(database, store)
            val gateway = MobileGatewayManager(store, client, { client }, client, backgroundScope)
            val chat = ChatViewModel(gateway, store, history)
            chat.state.first { !it.loadingSession }
            gateway.ensureConnected().getOrThrow()
            chat.attachments.state.first { it.documents }
            chat.attachments.add(AttachmentKind.DOCUMENT, FakeSource("agenda.txt", textBytes, "text/plain"))
            chat.attachments.state.first { it.items.isNotEmpty() && !it.uploading }
            client.submitFailure = IOException("timed out")

            chat.sendPrompt("Review")
            chat.state.first { !it.submitting }

            assertTrue("The gateway may hold the prompt already", chat.attachments.state.value.items.isEmpty())
            // The session made for staging is now a saved chat, titled by its first prompt.
            assertEquals("Review", history.activeChat("studio")?.session?.title)
        } finally {
            database.close()
        }
    }
}
