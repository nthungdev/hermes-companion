package com.hermes.mobile.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchRequestsTest {
    private var clock = 1_000L
    private var ids = 0
    private val requests = LaunchRequests(now = { clock }, newId = { "id-${++ids}" })

    @Test
    fun deliversEachRequestOnce() {
        val id = requests.post(LaunchRequest.NewChat(voice = true))
        assertEquals(PendingLaunch(id, LaunchRequest.NewChat(voice = true)), requests.take(id))
        assertNull(requests.take(id))
    }

    @Test
    fun newerRequestReplacesOlderOne() {
        val first = requests.post(LaunchRequest.OpenApp)
        val second = requests.post(LaunchRequest.DraftPrompt("Hi"))
        assertNull(requests.take(first))
        assertEquals(LaunchRequest.DraftPrompt("Hi"), requests.take(second)?.request)
    }

    @Test
    fun equalRequestsGetDistinctIdentities() {
        val first = requests.post(LaunchRequest.OpenApp)
        val firstLaunch = requests.take(first)
        val second = requests.post(LaunchRequest.OpenApp)
        assertNotEquals(firstLaunch, requests.take(second))
    }

    @Test
    fun ignoresALaunchThatDoesNotNameTheRequest() {
        val id = requests.post(LaunchRequest.SendPrompt("p", "Status check"))
        assertNull(requests.take(null))
        assertNull(requests.take("guess"))
        assertEquals(LaunchRequest.SendPrompt("p", "Status check"), requests.take(id)?.request)
    }

    @Test
    fun survivesASlowColdStart() {
        val id = requests.post(LaunchRequest.SendPrompt("p", "Status check"))
        clock += 30_000L
        assertEquals(LaunchRequest.SendPrompt("p", "Status check"), requests.take(id)?.request)
    }

    @Test
    fun dropsRequestsThatWaitedTooLong() {
        val id = requests.post(LaunchRequest.SendPrompt("p", "Status check"))
        clock += LaunchRequests.TTL_MS + 1
        assertNull(requests.take(id))
    }

    @Test
    fun clearDropsAPendingRequest() {
        val id = requests.post(LaunchRequest.OpenApp)
        requests.clear()
        assertNull(requests.take(id))
    }

    @Test
    fun keepsRequestsAtTheLimit() {
        val id = requests.post(LaunchRequest.OpenApp)
        clock += LaunchRequests.TTL_MS
        assertEquals(LaunchRequest.OpenApp, requests.take(id)?.request)
    }
}
