package com.hermes.watch

import com.hermes.watch.ui.navigation.LaunchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchGuardTest {
    private val token = "per-install-secret"

    private fun parse(action: String?, index: Int = -1, token: String?) =
        MainActivity.parseLaunch(action, index, token, expectedToken = this.token)

    @Test
    fun extrasWithoutTheLaunchTokenAreIgnored() {
        // Another app starting the exported launcher with prompt or voice extras gets the home screen only.
        assertNull(parse(MainActivity.ACTION_PROMPT, 0, token = null))
        assertNull(parse(MainActivity.ACTION_NEW_VOICE, token = null))
        assertNull(parse(MainActivity.ACTION_PROMPT, 0, token = "guess"))
        assertNull(parse(MainActivity.ACTION_NEW_VOICE, token = ""))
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
    fun matchesIsExact() {
        assertTrue(LaunchGuard.matches("abc", "abc"))
        assertFalse(LaunchGuard.matches("abc", "abcd"))
        assertFalse(LaunchGuard.matches("abc", null))
    }
}
