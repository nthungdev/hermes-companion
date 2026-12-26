package com.hermes.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.hermes.mobile.HermesMobileApp

class HermesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HermesWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        (context.applicationContext as? HermesMobileApp)?.container?.refreshWidgetPresence(true)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        if (appWidgetIds.isNotEmpty()) {
            (context.applicationContext as? HermesMobileApp)?.container?.refreshWidgetPresence(true)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        (context.applicationContext as? HermesMobileApp)?.container?.refreshWidgetPresence(false)
    }
}
