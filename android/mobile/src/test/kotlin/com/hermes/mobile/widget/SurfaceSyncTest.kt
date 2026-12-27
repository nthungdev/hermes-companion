package com.hermes.mobile.widget

import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.history.ChatHistoryReader
import com.hermes.mobile.data.history.LatestReply
import com.hermes.watch.protocol.SessionSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SurfaceSyncTest {
    private val profile = GatewayProfile("p1", "Home", "https://home.example")
    private val settings = MutableStateFlow(
        MobileSettingsState(profiles = listOf(profile), activeProfileId = "p1", quickPrompts = listOf("A", "B")),
    )
    private val replies = MutableStateFlow<LatestReply?>(null)
    private val history = object : ChatHistoryReader {
        override fun sessions(profileId: String): Flow<List<SessionSummary>> = flowOf(emptyList())
        override fun latestReply(profileId: String): Flow<String?> = replies.map { it?.text }
        override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = replies
    }
    private var widgetRefreshes = 0
    private var failRefresh = false
    private val published = mutableListOf<List<String>>()

    private fun TestScope.start(): CoroutineScope {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        SurfaceSync(
            scope = scope,
            settings = settings,
            history = history,
            readToken = { null },
            dispatcher = StandardTestDispatcher(testScheduler),
            refreshWidget = {
                widgetRefreshes++
                if (failRefresh) error("widget host unavailable")
            },
            publishShortcuts = { published += it },
        ).start()
        return scope
    }

    @Test
    fun refreshesTheWidgetWhenANewReplyIsStored() = runTest {
        val scope = start()
        advanceUntilIdle()
        assertEquals(1, widgetRefreshes)

        replies.value = LatestReply("s1", "Hello", 1L)
        advanceUntilIdle()
        assertEquals(2, widgetRefreshes)

        replies.value = LatestReply("s1", "Hello", 1L)
        advanceUntilIdle()
        assertEquals(2, widgetRefreshes)
        scope.cancel()
    }

    @Test
    fun publishesShortcutsOnStartAndOnlyWhenPromptsChange() = runTest {
        val scope = start()
        advanceUntilIdle()
        assertEquals(listOf(listOf("A", "B")), published)

        replies.value = LatestReply("s1", "Hello", 1L)
        advanceUntilIdle()
        assertEquals(1, published.size)

        settings.value = settings.value.copy(quickPrompts = listOf("A", "C"))
        advanceUntilIdle()
        assertEquals(listOf(listOf("A", "B"), listOf("A", "C")), published)
        scope.cancel()
    }

    @Test
    fun aThrowingTokenReadDoesNotCrashOrStopShortcuts() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        val failing = object : ChatHistoryReader by history {
            override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = kotlinx.coroutines.flow.flow {
                error("database unavailable")
            }
        }
        SurfaceSync(scope, settings, failing, { null }, StandardTestDispatcher(testScheduler), { widgetRefreshes++ }, { published += it }).start()
        // The widget read keeps retrying with a pause, so the scheduler never goes idle.
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf(listOf("A", "B")), published)
        assertEquals(0, widgetRefreshes)
        scope.cancel()
    }

    @Test
    fun aReadThatFailsOnceDoesNotStopLaterWidgetRefreshes() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        var failNextRead = true
        val flaky = object : ChatHistoryReader by history {
            override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = kotlinx.coroutines.flow.flow {
                if (failNextRead) {
                    failNextRead = false
                    error("database unavailable")
                }
                emitAll(replies)
            }
        }
        SurfaceSync(scope, settings, flaky, { null }, StandardTestDispatcher(testScheduler), { widgetRefreshes++ }, { published += it }).start()
        runCurrent()
        assertEquals(0, widgetRefreshes)

        advanceTimeBy(SurfaceSync.retryDelayMs(0) + 1)
        runCurrent()
        assertEquals(1, widgetRefreshes)

        replies.value = LatestReply("s1", "Hello", 1L)
        runCurrent()
        assertEquals(2, widgetRefreshes)
        scope.cancel()
    }

    @Test
    fun aStateThatArrivesResetsTheRetryPause() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        var subscriptions = 0
        val flaky = object : ChatHistoryReader by history {
            override fun latestReplyDetails(profileId: String): Flow<LatestReply?> = kotlinx.coroutines.flow.flow {
                when (subscriptions++) {
                    0 -> error("database unavailable")
                    1 -> {
                        emit(null)
                        kotlinx.coroutines.delay(10)
                        error("database unavailable again")
                    }
                    else -> emitAll(replies)
                }
            }
        }
        SurfaceSync(scope, settings, flaky, { null }, StandardTestDispatcher(testScheduler), { widgetRefreshes++ }, { published += it }).start()
        runCurrent()
        assertEquals(1, subscriptions)

        // First failure: one second. The emission after it resets the pause, so the second failure
        // also waits one second, not two.
        advanceTimeBy(SurfaceSync.retryDelayMs(0) + 1)
        runCurrent()
        assertEquals(2, subscriptions)
        assertEquals(1, widgetRefreshes)
        advanceTimeBy(10 + SurfaceSync.retryDelayMs(0) + 1)
        runCurrent()
        assertEquals(3, subscriptions)
        scope.cancel()
    }

    @Test
    fun retryDelayDoublesFromOneSecondUpToOneMinute() {
        assertEquals(1_000L, SurfaceSync.retryDelayMs(0))
        assertEquals(2_000L, SurfaceSync.retryDelayMs(1))
        assertEquals(32_000L, SurfaceSync.retryDelayMs(5))
        assertEquals(60_000L, SurfaceSync.retryDelayMs(6))
        assertEquals(60_000L, SurfaceSync.retryDelayMs(40))
    }

    @Test
    fun aFailedWidgetRefreshDoesNotStopLaterUpdates() = runTest {
        failRefresh = true
        val scope = start()
        advanceUntilIdle()
        failRefresh = false
        replies.value = LatestReply("s1", "Hello", 1L)
        advanceUntilIdle()
        assertEquals(2, widgetRefreshes)
        scope.cancel()
    }

    @Test
    fun skipsTokenReadAndWidgetRefreshWhenNoWidgetsArePinnedAndRefreshesOncePinned() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        var tokenReads = 0
        val pinned = MutableStateFlow(false)
        SurfaceSync(
            scope = scope,
            settings = settings,
            history = history,
            readToken = {
                tokenReads++
                "secret"
            },
            dispatcher = StandardTestDispatcher(testScheduler),
            refreshWidget = { widgetRefreshes++ },
            publishShortcuts = { published += it },
            widgetsPinned = pinned,
        ).start()
        advanceUntilIdle()
        replies.value = LatestReply("s1", "Hello", 1L)
        advanceUntilIdle()
        assertEquals(0, tokenReads)
        assertEquals(0, widgetRefreshes)
        assertEquals(listOf(listOf("A", "B")), published)

        // Pinning a widget later immediately subscribes, reads the token, and refreshes without a new state change.
        pinned.value = true
        advanceUntilIdle()
        assertEquals(1, tokenReads)
        assertEquals(1, widgetRefreshes)

        // Unpinning stops further token reads and refreshes.
        pinned.value = false
        advanceUntilIdle()
        replies.value = LatestReply("s1", "Later", 2L)
        advanceUntilIdle()
        assertEquals(1, tokenReads)
        assertEquals(1, widgetRefreshes)
        scope.cancel()
    }
}
