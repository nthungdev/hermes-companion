package com.hermes.mobile.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.hermes.mobile.R
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.launch.LaunchRoutes

/** Quick Settings tile that opens a new chat with the composer focused. It shows no chat content. */
class AskHermesTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.tile_label)
            icon = Icon.createWithResource(this@AskHermesTileService, R.drawable.ic_tile_ask)
            if (Build.VERSION.SDK_INT >= 29) subtitle = getString(R.string.tile_subtitle)
            updateTile()
        }
    }

    override fun onClick() {
        // On a secure lock screen the user unlocks first, so the tile never opens chat content while locked.
        if (isLocked) unlockAndRun(::openChat) else openChat()
    }

    private fun openChat() {
        val intent = LaunchRoutes.intent(this, LaunchRequest.NewChat(voice = true))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            // The Intent overload throws only when targeting API 34 and higher, which the branch above covers.
            @Suppress("DEPRECATION")
            @SuppressLint("StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
