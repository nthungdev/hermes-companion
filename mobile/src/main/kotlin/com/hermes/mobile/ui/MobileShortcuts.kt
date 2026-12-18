package com.hermes.mobile.ui

import android.content.ClipData
import android.content.Context
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key

/** App-wide keyboard shortcuts for hardware keyboards on tablets, foldables and ChromeOS. */
enum class MobileShortcut(val label: String) {
    /** Ctrl+N. */
    NEW_CHAT("New chat"),

    /** Esc while a reply is running. Otherwise Esc keeps its usual meaning (back). */
    CANCEL_TURN("Stop the reply"),
}

object MobileShortcuts {
    fun match(event: KeyEvent): MobileShortcut? {
        val noOtherModifiers = !event.isAltPressed && !event.isMetaPressed && !event.isShiftPressed
        return when {
            event.key == Key.N && event.isCtrlPressed && noOtherModifiers -> MobileShortcut.NEW_CHAT
            event.key == Key.Escape && !event.isCtrlPressed && noOtherModifiers -> MobileShortcut.CANCEL_TURN
            else -> null
        }
    }

    /** Enter or numpad Enter without Shift sends. Shift+Enter keeps its newline. */
    fun isSend(event: KeyEvent): Boolean =
        (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
            !event.isShiftPressed && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
}

/** Routes shortcuts that no focused composable handled, from the activity to the current root. */
class ShortcutRegistry {
    var handler: ((MobileShortcut) -> Boolean)? = null
}

/** The text of every item in a dropped clip, one per line, or null when the clip has no text. */
fun droppedText(clip: ClipData?, context: Context): String? {
    if (clip == null) return null
    val parts = (0 until clip.itemCount).mapNotNull { index ->
        clip.getItemAt(index).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

/** Adds dropped text to the end of the draft, with a space between them when needed. */
fun appendDroppedText(draft: String, dropped: String): String = when {
    draft.isEmpty() -> dropped
    draft.last().isWhitespace() -> draft + dropped
    else -> "$draft $dropped"
}
