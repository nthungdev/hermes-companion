package com.hermes.watch.tile

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.testing.TestTileClient
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.hermes.watch.complication.HermesComplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class HermesTileServiceTest {
    private val device = DeviceParametersBuilders.DeviceParameters.Builder()
        .setScreenWidthDp(204)
        .setScreenHeightDp(204)
        .setScreenDensity(2f)
        .setScreenShape(DeviceParametersBuilders.SCREEN_SHAPE_ROUND)
        .build()

    private fun <T> ListenableFuture<T>.awaitOnMain(): T {
        val deadline = System.currentTimeMillis() + 10_000
        while (!isDone && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        return get(1, TimeUnit.SECONDS)
    }

    @Test
    fun tileRendersTalkButtonAndQuickPrompts() {
        // TestTileClient attaches the base context itself, so hand it an unattached service.
        val client = TestTileClient(HermesTileService(), MoreExecutors.directExecutor())
        val tile = client.requestTile(RequestBuilders.TileRequest.Builder().setDeviceConfiguration(device).build()).awaitOnMain()

        val layout = tile.tileTimeline?.timelineEntries?.single()?.layout
        assertNotNull(layout)
        val dump = layout!!.root.toString()
        assertTrue("talk button missing: $dump", dump.contains("Talk"))
        assertTrue(dump.contains("Status check"))
        assertTrue(dump.contains("Summarize inbox"))
        assertTrue(dump.contains("com.hermes.watch.MainActivity"))
        val token = com.hermes.watch.LaunchGuard(ApplicationProvider.getApplicationContext()).token
        assertTrue("launch token missing", dump.contains(token))

        val resources = client.requestTileResourcesAsync(
            RequestBuilders.ResourcesRequest.Builder().setVersion(tile.resourcesVersion).build(),
        ).awaitOnMain()
        assertEquals(tile.resourcesVersion, resources.version)
    }

    @Test
    fun complicationShortTextAndSmallImage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val short = HermesComplication.build(context, ComplicationType.SHORT_TEXT, connected = true) as ShortTextComplicationData
        assertNotNull(short.tapAction)
        assertEquals("Hermes", short.text.getTextAt(context.resources, java.time.Instant.now()).toString())
        val off = HermesComplication.build(context, ComplicationType.SHORT_TEXT, connected = false) as ShortTextComplicationData
        assertEquals("Off", off.text.getTextAt(context.resources, java.time.Instant.now()).toString())
        val image = HermesComplication.build(context, ComplicationType.SMALL_IMAGE, connected = true)
        assertTrue(image is SmallImageComplicationData)
        assertNull(HermesComplication.build(context, ComplicationType.LONG_TEXT, connected = true))
    }
}
