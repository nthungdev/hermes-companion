package com.hermes.mobile.shortcuts

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.hermes.mobile.R
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.launch.LaunchRoutes

/** Publishes the dynamic shortcuts for the top quick prompts. Selecting one fills the composer and does not send. */
internal class ShortcutPublisher(private val context: Context) {
    fun publish(prompts: List<String>) {
        val capacity = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context) - ShortcutPlanner.STATIC_SHORTCUTS
        val shortcuts = ShortcutPlanner.plan(prompts, capacity).map { plan ->
            ShortcutInfoCompat.Builder(context, plan.id)
                .setShortLabel(plan.shortLabel)
                .setLongLabel(plan.longLabel)
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_prompt))
                .setIntent(LaunchRoutes.intent(context, LaunchRequest.DraftPrompt(plan.prompt)))
                .setRank(plan.rank)
                .build()
        }
        try {
            if (unchanged(ShortcutManagerCompat.getDynamicShortcuts(context), shortcuts)) return
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        } catch (_: IllegalStateException) {
            // The user is locked, or the launcher rejected the update. The next prompt change retries.
        } catch (_: IllegalArgumentException) {
            // A malformed shortcut must not crash the app. The static shortcut remains.
        }
    }

    // setDynamicShortcuts is rate limited while the app is in the background, so skip identical lists.
    private fun unchanged(current: List<ShortcutInfoCompat>, next: List<ShortcutInfoCompat>): Boolean =
        current.size == next.size && current.sortedBy { it.id }.zip(next.sortedBy { it.id }).all { (a, b) ->
            a.id == b.id && a.shortLabel.toString() == b.shortLabel.toString() && a.rank == b.rank &&
                a.intent.filterEquals(b.intent) && a.intent.getStringExtra(LaunchRoutes.EXTRA_PROMPT) ==
                b.intent.getStringExtra(LaunchRoutes.EXTRA_PROMPT)
        }
}
