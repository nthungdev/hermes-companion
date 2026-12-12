package com.hermes.watch.complication

import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.hermes.watch.MainActivity
import com.hermes.watch.R
import com.hermes.watch.appContainer
import com.hermes.watch.data.LinkStatus
import kotlinx.coroutines.flow.first

/**
 * SHORT_TEXT and SMALL_IMAGE complication. Shows the last known link state ("Hermes" or "Off")
 * written by the app, and opens a new voice session on tap.
 */
class HermesComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val status = runCatching { appContainer.settings.linkStatus.first() }.getOrDefault(LinkStatus.OFFLINE)
        return HermesComplication.build(this, request.complicationType, status == LinkStatus.CONNECTED)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        HermesComplication.build(this, type, connected = true)
}

object HermesComplication {
    fun build(context: Context, type: ComplicationType, connected: Boolean): ComplicationData? {
        val description = PlainComplicationText.Builder(
            if (connected) "Hermes connected. Tap to talk." else "Hermes offline. Tap to open.",
        ).build()
        val iconRes = if (connected) R.drawable.ic_hermes else R.drawable.ic_hermes_off
        val icon = Icon.createWithResource(context, iconRes)
        val tap = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            MainActivity.newVoiceSessionIntent(context, context.appContainer.launchGuard.token),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                PlainComplicationText.Builder(if (connected) "Hermes" else "Off").build(),
                description,
            )
                .setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                .setTapAction(tap)
                .build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                SmallImage.Builder(icon, SmallImageType.ICON).build(),
                description,
            )
                .setTapAction(tap)
                .build()
            else -> null
        }
    }

    private const val REQUEST_CODE = 41
}
