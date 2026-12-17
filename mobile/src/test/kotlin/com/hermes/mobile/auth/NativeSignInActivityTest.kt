package com.hermes.mobile.auth

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeBrowser
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeNativeAuthApi
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** Supplies the sign-in manager to [NativeSignInActivity] without the real app container. */
class TestSignInApp : Application(), NativeSignInHost {
    override val nativeSignInManager: NativeSignInManager get() = manager!!

    companion object {
        var manager: NativeSignInManager? = null
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = TestSignInApp::class)
class NativeSignInActivityTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = InMemoryNativeGrantStore()
    private val api = FakeNativeAuthApi("https://gw.example")
    private lateinit var manager: NativeSignInManager

    @Before
    fun setUp() {
        val configStore = FakeMobileConfigStore(initialProfiles = listOf(GatewayProfile("p1", "Home", "https://gw.example")))
        manager = NativeSignInManager(
            configStore = configStore,
            store = store,
            credentials = NativeCredentials(store, refresherFor = { TokenRefresher { fakeTokens("r") } }),
            authFlowsProbe = { emptySet() },
            apiFor = { api },
            scope = scope,
        )
        TestSignInApp.manager = manager
    }

    @After
    fun tearDown() {
        manager.cancel()
        scope.cancel()
        TestSignInApp.manager = null
    }

    private fun launch(savedState: Bundle? = null): ActivityController<NativeSignInActivity> {
        val intent = NativeSignInActivity.intent(ApplicationProvider.getApplicationContext(), "p1")
        val controller = Robolectric.buildActivity(NativeSignInActivity::class.java, intent)
        return if (savedState == null) controller.setup() else controller.setup(savedState)
    }

    /** Runs the main looper until [condition] holds; the sign-in itself runs on IO threads. */
    private fun idleUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out; progress=${manager.progress.value}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun browserUrl(activity: Activity): String {
        idleUntil { shadowOf(activity).peekNextStartedActivity() != null }
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        return opened.data.toString()
    }

    @Test
    fun opensTheAuthorizeUrlAndFinishesOkAfterTheRedirect() {
        val controller = launch()
        val activity = controller.get()
        val url = browserUrl(activity)
        assertTrue(url.startsWith("https://gw.example/auth/native/authorize?"))
        controller.pause().stop() // the browser is on top

        assertEquals(200, FakeBrowser.completeSignIn(url, code = "fake-code").status)
        idleUntil { activity.isFinishing }

        // It brought itself forward over the Custom Tab, then finished.
        val forward = shadowOf(activity).nextStartedActivity
        assertNotNull(forward)
        assertTrue(forward.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(forward.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
        assertEquals("fake-access-1", runBlocking { store.read("p1") }!!.tokens.accessToken)
        assertEquals(listOf("fake-code" to api.lastPkce!!.verifier), api.exchanges)
        assertEquals(SignInProgress.Idle, manager.progress.value)
    }

    @Test
    fun returningWithoutSigningInCancels() {
        val controller = launch()
        val activity = controller.get()
        browserUrl(activity)

        controller.pause().stop()
        controller.restart().resume() // the user closed the Custom Tab
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
        assertNull(runBlocking { store.read("p1") })
    }

    @Test
    fun refusedCodeStaysOpenWithTheError() {
        api.exchangeResult = { _, _ -> throw NativeAuthException.InvalidCode() }
        val controller = launch()
        val activity = controller.get()
        val url = browserUrl(activity)
        controller.pause().stop()

        FakeBrowser.completeSignIn(url)
        idleUntil { manager.progress.value is SignInProgress.Failed }
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(activity.isFinishing)
        assertNull(runBlocking { store.read("p1") })
    }

    @Test
    fun processDeathWhileTheBrowserIsOpenAsksToRetry() {
        val saved = Bundle().apply {
            putBoolean("browser_opened", true)
            putBoolean("left_for_browser", true)
        }
        val controller = launch(saved)
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()

        // No new attempt starts on its own and the screen stays for Try again.
        assertNull(shadowOf(activity).peekNextStartedActivity())
        assertFalse(activity.isFinishing)
        assertEquals(SignInProgress.Idle, manager.progress.value)
    }

    @Test
    fun missingProfileIdFinishesCancelled() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), NativeSignInActivity::class.java)
        val activity = Robolectric.buildActivity(NativeSignInActivity::class.java, intent).setup().get()

        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }
}
