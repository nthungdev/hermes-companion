package com.hermes.mobile.launch

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.MainActivity
import com.hermes.mobile.tile.AskHermesTileService
import com.hermes.mobile.widget.HermesWidgetReceiver
import com.hermes.watch.protocol.WatchSyncContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LaunchRoutesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun everyRequestSurvivesAnIntentRoundTrip() {
        val requests = listOf(
            LaunchRequest.OpenApp,
            LaunchRequest.OpenChat("profile-1", "session-1"),
            LaunchRequest.NewChat(voice = false),
            LaunchRequest.NewChat(voice = true),
            LaunchRequest.SendPrompt("profile-1", "Status check"),
            LaunchRequest.SendPrompt(null, "Status check"),
            LaunchRequest.DraftPrompt("Summarize inbox"),
        )
        for (request in requests) {
            assertEquals(request, LaunchRoutes.parse(LaunchRoutes.intent(context, request)))
        }
    }

    @Test
    fun intentsTargetOnlyTheInternalRouteWithADistinctPendingIntentIdentity() {
        val first = LaunchRoutes.intent(context, LaunchRequest.SendPrompt("p", "One"))
        val second = LaunchRoutes.intent(context, LaunchRequest.SendPrompt("p", "Two"))
        assertEquals(ComponentName(context, RouteActivity::class.java), first.component)
        assertFalse(first.filterEquals(second))
    }

    @Test
    fun promptsThatShareAHashCodeStillGetDistinctIntentIdentities() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val first = LaunchRoutes.intent(context, LaunchRequest.DraftPrompt("Aa"))
        val second = LaunchRoutes.intent(context, LaunchRequest.DraftPrompt("BB"))
        assertFalse(first.filterEquals(second))
    }

    @Test
    fun rejectsIntentsWithoutTheRouteActionOrWithUnknownRoutes() {
        assertNull(LaunchRoutes.parse(null))
        assertNull(LaunchRoutes.parse(Intent().putExtra(LaunchRoutes.EXTRA_ROUTE, LaunchRoutes.ROUTE_NEW_CHAT)))
        assertNull(
            LaunchRoutes.parse(
                Intent(LaunchRoutes.ACTION).putExtra(LaunchRoutes.EXTRA_ROUTE, "delete_everything"),
            ),
        )
        assertNull(LaunchRoutes.parse(Intent(LaunchRoutes.ACTION)))
    }

    @Test
    fun rejectsMissingBlankOrOversizedFields() {
        fun route(name: String, vararg extras: Pair<String, String>) =
            Intent(LaunchRoutes.ACTION).putExtra(LaunchRoutes.EXTRA_ROUTE, name).also { intent ->
                extras.forEach { (key, value) -> intent.putExtra(key, value) }
            }

        assertNull(LaunchRoutes.parse(route(LaunchRoutes.ROUTE_OPEN_CHAT)))
        assertNull(
            LaunchRoutes.parse(
                route(LaunchRoutes.ROUTE_OPEN_CHAT, LaunchRoutes.EXTRA_PROFILE_ID to " ", LaunchRoutes.EXTRA_SESSION_ID to "s"),
            ),
        )
        assertNull(
            LaunchRoutes.parse(
                route(LaunchRoutes.ROUTE_OPEN_CHAT, LaunchRoutes.EXTRA_PROFILE_ID to "p", LaunchRoutes.EXTRA_SESSION_ID to "s".repeat(300)),
            ),
        )
        assertNull(LaunchRoutes.parse(route(LaunchRoutes.ROUTE_SEND_PROMPT)))
        assertNull(LaunchRoutes.parse(route(LaunchRoutes.ROUTE_SEND_PROMPT, LaunchRoutes.EXTRA_PROMPT to "  \n ")))
    }

    @Test
    fun promptsAreSanitizedAndNeverTrimmedIntoADifferentPrompt() {
        val control = Intent(LaunchRoutes.ACTION)
            .putExtra(LaunchRoutes.EXTRA_ROUTE, LaunchRoutes.ROUTE_SEND_PROMPT)
            .putExtra(LaunchRoutes.EXTRA_PROMPT, "Check\u0000 disk\u0007")
        assertEquals(LaunchRequest.SendPrompt(null, "Check disk"), LaunchRoutes.parse(control))

        val tooLong = Intent(LaunchRoutes.ACTION)
            .putExtra(LaunchRoutes.EXTRA_ROUTE, LaunchRoutes.ROUTE_SEND_PROMPT)
            .putExtra(LaunchRoutes.EXTRA_PROMPT, "x".repeat(WatchSyncContract.MAX_QUICK_PROMPT_LENGTH + 1))
        assertNull(LaunchRoutes.parse(tooLong))
    }

    @Test
    fun routeActivityAndWidgetAreNotExportedAndTheTileRequiresTheSystemPermission() {
        val packageManager = context.packageManager
        val route = packageManager.getActivityInfo(ComponentName(context, RouteActivity::class.java), 0)
        assertFalse(route.exported)
        val receiver = packageManager.getReceiverInfo(ComponentName(context, HermesWidgetReceiver::class.java), 0)
        assertFalse(receiver.exported)
        val tile = packageManager.getServiceInfo(ComponentName(context, AskHermesTileService::class.java), 0)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", tile.permission)
    }

    @Test
    fun noExportedComponentAcceptsTheRouteAction() {
        val packageManager = context.packageManager
        val main = packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertTrue(main.exported)
        val matches = packageManager.queryIntentActivities(
            Intent(LaunchRoutes.ACTION).setPackage(context.packageName),
            PackageManager.MATCH_ALL,
        )
        assertTrue(matches.none { it.activityInfo.exported })
    }

    @Test
    fun anImplicitRouteIntentDoesNotResolveToAnyActivity() {
        val implicit = Intent(LaunchRoutes.ACTION).putExtra(LaunchRoutes.EXTRA_ROUTE, LaunchRoutes.ROUTE_SEND_PROMPT)
        val resolved = context.packageManager.resolveActivity(implicit, 0)
        assertTrue(resolved == null || !resolved.activityInfo.exported)
        assertNotEquals(MainActivity::class.java.name, resolved?.activityInfo?.name)
    }

    @Test
    fun staticShortcutTargetsThePackageThatIsInstalled() {
        // The target comes from a resValue built from each variant's applicationId, so a suffix cannot break it.
        val xml = context.resources.getXml(com.hermes.mobile.R.xml.shortcuts)
        val android = "http://schemas.android.com/apk/res/android"
        var targetRes = 0
        while (xml.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "intent") {
                targetRes = xml.getAttributeResourceValue(android, "targetPackage", 0)
            }
            xml.next()
        }
        assertNotEquals("targetPackage must reference a resource", 0, targetRes)
        assertEquals(context.packageName, context.getString(targetRes))
    }
}
