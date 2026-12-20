package com.hermes.mobile.widget

import app.cash.turbine.test
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.history.ChatHistoryReader
import com.hermes.mobile.data.history.LatestReply
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStateMapperTest {
    private val profile = GatewayProfile("p1", "Home", "https://secret-gateway.example")
    private val settings = MobileSettingsState(
        profiles = listOf(profile),
        activeProfileId = profile.id,
        quickPrompts = listOf("Status check", "Summarize inbox", "Check homelab", "Fourth"),
    )

    @Test
    fun noProfileShowsSetupAndNoChips() {
        val state = WidgetStateMapper.map(MobileSettingsState(profiles = emptyList()), latest = null)
        assertEquals(WidgetState.NoProfile, state)
        assertTrue(state.prompts.isEmpty())
    }

    @Test
    fun profileWithoutRepliesIsEmptyWithTopThreePrompts() {
        val state = WidgetStateMapper.map(settings, latest = null)
        assertEquals(WidgetState.Empty(listOf("Status check", "Summarize inbox", "Check homelab"), "p1"), state)
    }

    @Test
    fun demoModeIsEmptyEvenWithoutAProfile() {
        val state = WidgetStateMapper.map(MobileSettingsState(demoMode = true), latest = null)
        assertEquals(WidgetState.Empty(MobileSettingsState.DEFAULT_QUICK_PROMPTS), state)
    }

    @Test
    fun demoModeIgnoresAStoredReplyOfARealProfile() {
        val state = WidgetStateMapper.map(settings.copy(demoMode = true), LatestReply("s1", "Real reply", 5L))
        assertTrue(state is WidgetState.Empty)
    }

    @Test
    fun replyCarriesTheChatToOpenAndTheTime() {
        val state = WidgetStateMapper.map(settings, LatestReply("s1", "All services healthy", 1_700_000_000_000L))
        assertEquals(
            WidgetState.Reply(
                profileId = "p1",
                sessionId = "s1",
                preview = "All services healthy",
                repliedAtEpochMs = 1_700_000_000_000L,
                prompts = listOf("Status check", "Summarize inbox", "Check homelab"),
            ),
            state,
        )
    }

    @Test
    fun replyPreviewStripsMarkdownAndMatchesTheNotificationLimit() {
        val markdown = "**Done.** See [the report](https://example.com/r)\n- one\n- two\n- three\n- four\n" + "x".repeat(400)
        val reply = WidgetStateMapper.map(settings, LatestReply("s1", markdown, null)) as WidgetState.Reply
        assertFalse(reply.preview.contains("**"))
        assertFalse(reply.preview.contains("]("))
        assertTrue(reply.preview.lines().size <= 3)
        assertTrue(reply.preview.length <= 241)
    }

    @Test
    fun replyTextIsRedactedLikeANotification() {
        val reply = "Use Bearer abc123def to call https://x.example/api?token=hunter22 and key sk-live-9999999"
        val state = WidgetStateMapper.map(settings, LatestReply("s1", reply, 1L), secret = "sk-live-9999999") as WidgetState.Reply
        assertFalse(state.preview.contains("abc123def"))
        assertFalse(state.preview.contains("hunter22"))
        assertFalse(state.preview.contains("sk-live-9999999"))
    }

    @Test
    fun aSecretNearTheCutoffIsMaskedBeforeTruncation() {
        val secret = "tok-0123456789abcdef"
        val reply = "x".repeat(225) + secret
        val state = WidgetStateMapper.map(settings, LatestReply("s1", reply, 1L), secret) as WidgetState.Reply
        assertFalse(state.preview.contains("tok-"))
        assertFalse(state.preview.contains("0123456789abcdef"))
    }

    @Test
    fun statesReadTheProfileTokenForRedaction() = runTest {
        val history = FakeReader(mapOf("p1" to LatestReply("s1", "the key is gw-token-7788", 1L)))
        val first = WidgetStateMapper.states(MutableStateFlow(settings), history) { id -> "gw-token-7788".takeIf { id == "p1" } }
            .first() as WidgetState.Reply
        assertEquals("the key is ***", first.preview)
    }

    @Test
    fun stateNeverContainsTheGatewayAddressOrAToken() {
        val withToken = settings.copy(
            profiles = listOf(profile.copy(ticketEndpoint = "https://tickets.example/token")),
        )
        val state = WidgetStateMapper.map(withToken, LatestReply("s1", "Hello", 1L))
        val text = state.toString()
        assertFalse(text.contains("secret-gateway"))
        assertFalse(text.contains("tickets.example"))
    }

    @Test
    fun fewerThanThreePromptsAreKeptAsIs() {
        val state = WidgetStateMapper.map(settings.copy(quickPrompts = listOf("Only one")), null)
        assertEquals(listOf("Only one"), state.prompts)
    }

    @Test
    fun statesFollowTheActiveProfilesLatestReply() = runTest {
        val history = FakeReader()
        val current = MutableStateFlow(settings)
        WidgetStateMapper.states(current, history).test {
            assertTrue(awaitItem() is WidgetState.Empty)

            history.replies.value = mapOf("p1" to LatestReply("s1", "First", 1L))
            assertEquals("First", (awaitItem() as WidgetState.Reply).preview)

            history.replies.value = mapOf("p1" to LatestReply("s2", "Second", 2L))
            val second = awaitItem() as WidgetState.Reply
            assertEquals("s2", second.sessionId)

            current.value = settings.copy(quickPrompts = listOf("New prompt"))
            assertEquals(listOf("New prompt"), awaitItem().prompts)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun statesDoNotRepeatWhenNothingVisibleChanged() = runTest {
        val history = FakeReader()
        val current = MutableStateFlow(settings)
        WidgetStateMapper.states(current, history).test {
            awaitItem()
            current.value = settings.copy(demoMode = false)
            history.replies.value = mapOf("other" to LatestReply("s9", "Other profile", 9L))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun switchingProfilesShowsTheOtherProfilesReply() = runTest {
        val other = GatewayProfile("p2", "Work", "https://work.example")
        val both = settings.copy(profiles = listOf(profile, other))
        val history = FakeReader(
            mapOf("p1" to LatestReply("a", "Home reply", 1L), "p2" to LatestReply("b", "Work reply", 2L)),
        )
        val current = MutableStateFlow(both)
        WidgetStateMapper.states(current, history).test {
            assertEquals("Home reply", (awaitItem() as WidgetState.Reply).preview)
            current.value = both.copy(activeProfileId = "p2")
            val work = awaitItem() as WidgetState.Reply
            assertEquals("Work reply", work.preview)
            assertEquals("p2", work.profileId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class FakeReader(initial: Map<String, LatestReply> = emptyMap()) : ChatHistoryReader {
        val replies = MutableStateFlow(initial)
        override fun sessions(profileId: String): Flow<List<SessionSummary>> = flowOf(emptyList())
        override fun latestReply(profileId: String): Flow<String?> = replies.map { it[profileId]?.text }
        override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = replies.map { it[profileId] }
    }
}
