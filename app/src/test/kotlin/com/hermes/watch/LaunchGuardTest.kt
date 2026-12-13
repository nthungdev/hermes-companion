package com.hermes.watch

import com.hermes.watch.ui.navigation.LaunchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchGuardTest {
    private val token = "per-install-secret"

    private fun parse(
        action: String?,
        index: Int = -1,
        token: String?,
        sessionId: String? = null,
        profileMismatch: Boolean = false,
    ) = MainActivity.parseLaunch(
        action = action,
        promptIndex = index,
        token = token,
        expectedToken = this.token,
        sessionId = sessionId,
        profileMismatch = profileMismatch,
    )

    @Test
    fun extrasWithoutTheLaunchTokenAreIgnored() {
        // Another app starting the exported launcher with prompt or voice extras gets the home screen only.
        assertNull(parse(MainActivity.ACTION_PROMPT, 0, token = null))
        assertNull(parse(MainActivity.ACTION_NEW_VOICE, token = null))
        assertNull(parse(MainActivity.ACTION_HANDOFF_SESSION, token = null, sessionId = "session-1"))
        assertNull(parse(MainActivity.ACTION_PROMPT, 0, token = "guess"))
        assertNull(parse(MainActivity.ACTION_NEW_VOICE, token = ""))
        assertNull(parse(MainActivity.ACTION_HANDOFF_SESSION, token = "guess", sessionId = "session-1"))
    }

    @Test
    fun tileAndComplicationLaunchesWithTheTokenWork() {
        assertEquals(LaunchRequest.NewVoiceSession, parse(MainActivity.ACTION_NEW_VOICE, token = token))
        assertEquals(LaunchRequest.QuickPrompt(1), parse(MainActivity.ACTION_PROMPT, 1, token = token))
        assertNull(parse(MainActivity.ACTION_PROMPT, -1, token = token))
        assertNull(parse("other", token = token))
        assertNull(parse(null, token = token))
    }

    @Test
    fun handoffLaunchRequiresValidTokenAndValidSessionId() {
        assertEquals(
            LaunchRequest.HandoffSession("demo-homelab_1:v2"),
            parse(MainActivity.ACTION_HANDOFF_SESSION, token = token, sessionId = "demo-homelab_1:v2"),
        )
        assertEquals(
            LaunchRequest.HandoffSession("demo-homelab_1:v2", profileMismatch = true),
            parse(MainActivity.ACTION_HANDOFF_SESSION, token = token, sessionId = "demo-homelab_1:v2", profileMismatch = true),
        )
        assertNull(parse(MainActivity.ACTION_HANDOFF_SESSION, token = "wrong", sessionId = "demo-homelab"))
        assertNull(parse(MainActivity.ACTION_HANDOFF_SESSION, token = null, sessionId = "demo-homelab"))

        val invalidIds = listOf(null, "", " ", "../etc", "a/b", "a?x=1", ".", "..", "x".repeat(129))
        for (bad in invalidIds) {
            assertNull("Expected null for invalid sessionId=$bad", parse(MainActivity.ACTION_HANDOFF_SESSION, token = token, sessionId = bad))
        }
    }

    @Test
    fun matchesIsExact() {
        assertTrue(LaunchGuard.matches("abc", "abc"))
        assertFalse(LaunchGuard.matches("abc", "abcd"))
        assertFalse(LaunchGuard.matches("abc", null))
    }
}
