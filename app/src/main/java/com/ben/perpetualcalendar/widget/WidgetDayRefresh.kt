package com.ben.perpetualcalendar.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.time.ZonedDateTime

/** One shared local-midnight alarm refreshes widgets even when the App process has been stopped by Android. */
object WidgetDayRefresh {
    const val ACTION = "com.ben.perpetualcalendar.WIDGET_DAY_CHANGED"

    fun nextMidnight(now: ZonedDateTime): ZonedDateTime = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)

    fun operation(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 1203, Intent(context, CalendarEvents::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val active = manager.getAppWidgetIds(ComponentName(context, MonthWidget::class.java)).isNotEmpty() ||
            manager.getAppWidgetIds(ComponentName(context, TodayWidget::class.java)).isNotEmpty()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val operation = operation(context)
        if (active) {
            // Inexact idle-capable alarms need no exact-alarm permission. Recompute in the current zone after every delivery/time change.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextMidnight(ZonedDateTime.now()).toInstant().toEpochMilli(), operation)
        } else {
            alarms.cancel(operation)
            operation.cancel()
        }
    }
}
