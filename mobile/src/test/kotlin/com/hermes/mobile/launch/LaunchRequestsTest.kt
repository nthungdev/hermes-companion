package com.hermes.mobile.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchRequestsTest {
    private var clock = 1_000L
    private val requests = LaunchRequests { clock }

    @Test
    fun deliversEachRequestOnce() {
        requests.post(LaunchRequest.NewChat(voice = true))
        assertEquals(LaunchRequest.NewChat(voice = true), requests.take())
        assertNull(requests.take())
    }

    @Test
    fun newerRequestReplacesOlderOne() {
        requests.post(LaunchRequest.OpenApp)
        requests.post(LaunchRequest.DraftPrompt("Hi"))
        assertEquals(LaunchRequest.DraftPrompt("Hi"), requests.take())
    }

    @Test
    fun dropsRequestsThatWaitedTooLong() {
        requests.post(LaunchRequest.SendPrompt("p", "Status check"))
        clock += LaunchRequests.TTL_MS + 1
        assertNull(requests.take())
    }

    @Test
    fun clearDropsAPendingRequest() {
        requests.post(LaunchRequest.OpenApp)
        requests.clear()
        assertNull(requests.take())
    }

    @Test
    fun keepsRequestsAtTheLimit() {
        requests.post(LaunchRequest.OpenApp)
        clock += LaunchRequests.TTL_MS
        assertEquals(LaunchRequest.OpenApp, requests.take())
    }
}
