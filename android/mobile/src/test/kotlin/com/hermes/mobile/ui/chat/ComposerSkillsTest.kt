package com.hermes.mobile.ui.chat

import androidx.compose.ui.text.TextRange
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileSkills
import com.hermes.mobile.data.SkillAccess
import com.hermes.mobile.data.skillAccessFor
import com.hermes.mobile.testing.FakeSkillClient
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerSkillsTest {
    private val profile = GatewayProfileScope(false, "studio", "https://studio.example.com", null)

    private class Source : MobileSkills {
        val access = MutableStateFlow<SkillAccess?>(null)
        override val skillAccess = access
        var answer: GatewayOpResult<List<GatewaySkill>> = GatewayOpResult.Ok(listOf(GatewaySkill("notes", "general")))
        var failure: Exception? = null
        var hold: CompletableDeferred<Unit>? = null
        var calls = 0

        override suspend fun listSkills(): GatewayOpResult<List<GatewaySkill>> {
            calls++
            val result = answer
            // Answers even after the caller gave up, as a late gateway reply would.
            hold?.let { gate -> withContext(NonCancellable) { gate.await() } }
            failure?.let { throw it }
            return result
        }
    }

    private fun holder(test: suspend TestScope.(Source, ComposerSkills) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        test(source, ComposerSkills(backgroundScope, source))
    }

    private fun access(connection: Long = 1) = SkillAccess(profile, connection)

    @Test
    fun onlyAWebSocketConnectionThatAdvertisesListingGivesAccess() {
        val client = FakeSkillClient()
        fun of(state: ConnectionState) = skillAccessFor(profile, 1, state)

        assertNotNull(of(client.connected()))
        assertNull(of(ConnectionState.Disconnected))
        assertNull(of(ConnectionState.Reconnecting(1, null)))
        client.capabilities = setOf("skills.manage", "cron.manage.list")
        assertNull(of(client.connected()))
        client.capabilities = setOf("skills.manage.list")
        client.mode = TransportMode.HTTP_SSE
        assertNull(of(client.connected()))
    }

    @Test
    fun withoutAccessNothingOpensOrIsAsked() = holder { source, skills ->
        skills.open()
        assertFalse(skills.state.value.open)
        assertTrue(skillOptions(skills.state.value) {}.isEmpty())
        assertEquals(0, source.calls)
    }

    @Test
    fun openingLoadsAndEachOpeningReadsAgain() = holder { source, skills ->
        source.access.value = access()
        assertEquals("Suggest a skill", skillOptions(skills.state.value) {}.single().label)
        assertEquals(0, source.calls)

        source.hold = CompletableDeferred()
        skills.open()
        skills.open()
        assertEquals(SkillsPhase.LOADING, skills.state.value.phase)
        source.hold!!.complete(Unit)
        assertEquals(SkillsPhase.LOADED, skills.state.value.phase)
        assertEquals(listOf(GatewaySkill("notes", "general")), skills.state.value.skills)
        assertEquals(1, source.calls)

        skills.close()
        assertTrue(skills.state.value.skills.isEmpty())
        source.answer = GatewayOpResult.Ok(emptyList())
        source.hold = null
        skills.open()
        assertEquals(SkillsPhase.LOADED, skills.state.value.phase)
        assertTrue(skills.state.value.skills.isEmpty())
        assertEquals(2, source.calls)
    }

    @Test
    fun failuresCanBeRetried() = holder { source, skills ->
        source.access.value = access()
        source.answer = GatewayOpResult.Failed("timed out")
        skills.open()
        assertEquals(SkillsPhase.ERROR, skills.state.value.phase)

        source.answer = GatewayOpResult.Malformed
        skills.retry()
        assertEquals(SkillsPhase.ERROR, skills.state.value.phase)

        source.failure = IllegalStateException("The gateway profile changed")
        skills.retry()
        assertEquals(SkillsPhase.ERROR, skills.state.value.phase)

        source.failure = null
        source.answer = GatewayOpResult.Ok(listOf(GatewaySkill("notes", "general")))
        skills.retry()
        assertEquals(SkillsPhase.LOADED, skills.state.value.phase)
        // A loaded list has nothing to retry.
        skills.retry()
        assertEquals(4, source.calls)
    }

    @Test
    fun aRefusalHidesTheControlUntilTheNextConnection() {
        listOf(
            GatewayOpResult.Denied to SkillsPhase.DENIED,
            GatewayOpResult.Unavailable to SkillsPhase.UNAVAILABLE,
        ).forEach { (answer, phase) ->
            holder { source, skills ->
                source.access.value = access()
                source.answer = answer
                skills.open()
                // The open list says why. The menu row is gone.
                assertEquals(phase, skills.state.value.phase)
                assertFalse(skills.state.value.available)
                skills.close()
                skills.open()
                assertFalse(skills.state.value.open)
                skills.reset()
                assertFalse(skills.state.value.available)

                source.access.value = access(connection = 2)
                assertTrue(skills.state.value.available)
            }
        }
    }

    @Test
    fun aChatChangeOrNewConnectionDropsTheListAndLateAnswers() {
        val changes = listOf<Pair<String, (Source, ComposerSkills) -> Unit>>(
            "chat" to { _, skills -> skills.reset() },
            "close" to { _, skills -> skills.close() },
            "disconnect" to { source, _ -> source.access.value = null },
            "reconnect" to { source, _ -> source.access.value = access(connection = 2) },
            "profile" to { source, _ ->
                source.access.value = SkillAccess(profile.copy(profileId = "homelab", gatewayUrl = "https://home.example.com"), 2)
            },
        )
        changes.forEach { (name, change) ->
            holder { source, skills ->
                source.access.value = access()
                val gate = CompletableDeferred<Unit>()
                source.hold = gate
                skills.open()
                change(source, skills)
                assertFalse(name, skills.state.value.open)
                gate.complete(Unit)
                assertFalse(name, skills.state.value.open)
                assertTrue(name, skills.state.value.skills.isEmpty())
                assertEquals(name, source.access.value != null, skills.state.value.available)
            }
        }
    }

    @Test
    fun aLateAnswerNeverReplacesANewerList() = holder { source, skills ->
        source.access.value = access()
        val gate = CompletableDeferred<Unit>()
        source.hold = gate
        source.answer = GatewayOpResult.Ok(listOf(GatewaySkill("stale", "general")))
        skills.open()
        skills.close()
        source.hold = null
        source.answer = GatewayOpResult.Ok(listOf(GatewaySkill("fresh", "general")))
        skills.open()
        gate.complete(Unit)
        assertEquals(listOf("fresh"), skills.state.value.skills.map { it.name })
    }

    @Test
    fun aSuggestionIsAddedAtTheCursorWithoutRemovingText() {
        val text = skillSuggestion(GatewaySkill("release-notes", "writing"))
        assertEquals("Use the release-notes skill.", text)

        fun check(draft: String, cursor: Int, expected: String, after: String) {
            val result = insertSuggestion(draft, cursor, text)
            assertEquals(expected, result.text)
            assertEquals(TextRange(expected.indexOf(after) + after.length), result.selection)
        }
        check("", 0, text, text)
        check("Draft the notes", 15, "Draft the notes $text", text)
        check("Draft the notes ", 16, "Draft the notes $text", text)
        check("Draft the notes", 0, "$text Draft the notes", text)
        check("First line\nSecond", 10, "First line $text\nSecond", text)
        check("First line\nSecond", 11, "First line\n$text Second", text)
        // Inside "notes": the word stays whole.
        check("Draft the notes today", 12, "Draft the notes $text today", text)
        check("Short", 99, "Short $text", text)
    }
}
