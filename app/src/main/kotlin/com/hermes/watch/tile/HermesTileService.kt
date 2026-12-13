package com.hermes.watch.tile

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.ButtonDefaults.filledTonalButtonColors
import androidx.wear.protolayout.material3.button
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.types.LayoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.hermes.watch.MainActivity
import com.hermes.watch.appContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future

/** "Talk to Hermes" tile: an edge button that starts a voice session plus quick prompt chips. */
class HermesTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        scope.future {
            val prompts = runCatching { appContainer.quickPrompts.prompts.first() }.getOrDefault(emptyList())
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(
                    TimelineBuilders.Timeline.fromLayoutElement(
                        HermesTileLayout.build(
                            this@HermesTileService,
                            requestParams.deviceConfiguration,
                            prompts,
                            appContainer.launchGuard.token,
                        ),
                    ),
                )
                .build()
        }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build())

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val RESOURCES_VERSION = "1"
    }
}

object HermesTileLayout {
    const val TALK_ID = "talk"

    fun build(
        context: Context,
        device: DeviceParametersBuilders.DeviceParameters,
        prompts: List<String>,
        launchToken: String,
    ): LayoutElementBuilders.LayoutElement {
        val chipCount = if (device.screenHeightDp >= 220) 3 else 2
        val shown = prompts.take(chipCount)
        return materialScope(context, device) {
            primaryLayout(
                titleSlot = { text(LayoutString("Hermes")) },
                mainSlot = {
                    val column = LayoutElementBuilders.Column.Builder()
                        .setWidth(DimensionBuilders.expand())
                        .setHeight(DimensionBuilders.expand())
                    shown.forEachIndexed { index, prompt ->
                        if (index > 0) {
                            column.addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(4f)).build())
                        }
                        column.addContent(
                            button(
                                onClick = launchClickable(context, "prompt_$index", promptIndex = index, launchToken),
                                labelContent = { text(LayoutString(prompt), maxLines = 1) },
                                width = DimensionBuilders.expand(),
                                height = DimensionBuilders.expand(),
                                colors = filledTonalButtonColors(),
                            ),
                        )
                    }
                    column.build()
                },
                bottomSlot = {
                    textEdgeButton(
                        onClick = launchClickable(context, TALK_ID, promptIndex = null, launchToken),
                        modifier = LayoutModifier.contentDescription("Talk to Hermes"),
                        labelContent = { text(LayoutString("Talk")) },
                    )
                },
            )
        }
    }

    private fun launchClickable(context: Context, id: String, promptIndex: Int?, launchToken: String): ModifiersBuilders.Clickable {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(context.packageName)
            .setClassName(MainActivity::class.java.name)
            .addKeyToExtraMapping(
                MainActivity.EXTRA_ACTION,
                ActionBuilders.AndroidStringExtra.Builder()
                    .setValue(if (promptIndex == null) MainActivity.ACTION_NEW_VOICE else MainActivity.ACTION_PROMPT)
                    .build(),
            )
            .addKeyToExtraMapping(
                MainActivity.EXTRA_LAUNCH_TOKEN,
                ActionBuilders.AndroidStringExtra.Builder().setValue(launchToken).build(),
            )
        if (promptIndex != null) {
            activity.addKeyToExtraMapping(
                MainActivity.EXTRA_PROMPT_INDEX,
                ActionBuilders.AndroidIntExtra.Builder().setValue(promptIndex).build(),
            )
        }
        return ModifiersBuilders.Clickable.Builder()
            .setId(id)
            .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activity.build()).build())
            .build()
    }
}
