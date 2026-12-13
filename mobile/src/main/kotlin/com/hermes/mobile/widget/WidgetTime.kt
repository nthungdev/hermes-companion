package com.hermes.mobile.widget

import android.content.Context
import android.text.format.DateUtils

internal object WidgetTime {
    /** A fixed label, so the widget does not go stale between updates: a time today, otherwise a date and time. */
    fun format(context: Context, epochMs: Long): String {
        val flags = if (DateUtils.isToday(epochMs)) {
            DateUtils.FORMAT_SHOW_TIME
        } else {
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        }
        return DateUtils.formatDateTime(context, epochMs, flags)
    }
}
