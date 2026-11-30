package com.ben.perpetualcalendar.widget

import android.app.PendingIntent
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.ben.perpetualcalendar.CalendarApplication
import com.ben.perpetualcalendar.MainActivity
import com.ben.perpetualcalendar.R
import com.ben.perpetualcalendar.data.CalendarEngine
import com.ben.perpetualcalendar.holiday.HolidayJobs
import java.time.LocalDate
import java.time.Clock
import java.time.YearMonth
import java.util.concurrent.Executors

// goAsync keeps broadcast lifetime valid while cache reads and lunar rendering run off the main thread.
open class CalendarWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        WidgetRenderer.executor.execute {
            try {
                when (intent.action) {
                    AppWidgetManager.ACTION_APPWIDGET_DELETED -> {
                        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
                        WidgetRenderer.forget(context, id)
                    }
                    AppWidgetManager.ACTION_APPWIDGET_RESTORED -> {
                        val old = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS) ?: intArrayOf()
                        val new = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS) ?: intArrayOf()
                        WidgetRenderer.restore(context, old, new)
                    }
                    WidgetRenderer.ACTION_MONTH -> WidgetRenderer.navigate(context, intent)
                }
                WidgetRenderer.updateAll(context)
                HolidayJobs.request(context)
            } catch (exception: Exception) {
                Log.e("CalendarWidget", "桌面日历更新失败", exception)
            } finally { result.finish() }
        }
    }
}

class TodayWidget : CalendarWidget()
class MonthWidget : CalendarWidget()

class CalendarEvents : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(WidgetDayRefresh.ACTION, Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val result = goAsync()
        WidgetRenderer.executor.execute {
            try {
                HolidayJobs.schedule(context)
                HolidayJobs.request(context)
                WidgetRenderer.updateAll(context)
            } catch (exception: Exception) {
                Log.e("CalendarEvents", "日期变化后刷新失败", exception)
            } finally { result.finish() }
        }
    }
}

// Writes run on a worker thread and must finish before the broadcast lifetime ends.
@SuppressLint("ApplySharedPref")
object WidgetRenderer {
    const val ACTION_MONTH = "com.ben.perpetualcalendar.WIDGET_MONTH"
    val executor = Executors.newSingleThreadExecutor()
    private fun preferences(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    // deletion clears all instance settings; month reset must retain appearance.
    // Previous: fun forget(context: Context, id: Int) { preferences(context).edit().remove("month_$id").commit() }
    fun forget(context: Context, id: Int) { preferences(context).edit().remove("month_$id").remove("opacity_$id").commit() }

    fun opacity(context: Context, id: Int): Int = preferences(context).getInt("opacity_$id", 100).coerceIn(0, 100)
    fun saveOpacity(context: Context, id: Int, value: Int): Boolean =
        preferences(context).edit().putInt("opacity_$id", value.coerceIn(0, 100)).commit()

    private fun background(context: Context, views: RemoteViews, id: Int) {
        views.setInt(R.id.widget_background_image, "setImageAlpha", opacity(context, id) * 255 / 100)
    }

    fun restore(context: Context, old: IntArray, new: IntArray) {
        val prefs = preferences(context)
        val restored = old.zip(new).map { (before, after) -> after to prefs.getString("month_$before", null) }
        val appearances = old.zip(new).map { (before, after) -> after to opacity(context, before) }
        val edit = prefs.edit()
        // Snapshot before removing old keys; the old and new ID sets may overlap.
        old.forEach { edit.remove("month_$it") }
        old.forEach { edit.remove("opacity_$it") }
        appearances.forEach { (after, value) -> edit.putInt("opacity_$after", value) }
        restored.forEach { (after, value) ->
            value?.let { edit.putString("month_$after", it) }
        }
        edit.commit()
    }

    private fun month(context: Context, id: Int, currentMonth: YearMonth = YearMonth.now()): YearMonth {
        val stored = preferences(context).getString("month_$id", null)
        return try {
            CalendarEngine.clamp(stored?.let(YearMonth::parse) ?: currentMonth)
        } catch (exception: java.time.format.DateTimeParseException) {
            Log.w("CalendarWidget", "重置损坏的组件月份", exception)
            // corrupted month must not erase the user's transparency.
            // Previous: forget(context, id)
            preferences(context).edit().remove("month_$id").commit()
            CalendarEngine.clamp(currentMonth)
        }
    }

    fun navigate(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
        val manager = AppWidgetManager.getInstance(context)
        if (manager.getAppWidgetInfo(id)?.provider != ComponentName(context, MonthWidget::class.java)) return
        val move = intent.getIntExtra("move", 0)
        if (move !in -1..1) return
        // reset only the date, preserving appearance.
        // Previous: if (move == 0) forget(context, id)
        if (move == 0) preferences(context).edit().remove("month_$id").commit()
        else preferences(context).edit().putString("month_$id", CalendarEngine.clamp(month(context, id).plusMonths(move.toLong())).toString()).commit()
    }

    // CalendarDate is an explicit, immutable PendingIntent; the URI makes dates and widget instances distinct.
    private fun open(context: Context, id: Int, date: LocalDate): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setData(Uri.parse("calendar://date/$id/$date"))
            .putExtra(MainActivity.EXTRA_DATE, date.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun move(context: Context, id: Int, amount: Int): PendingIntent {
        val intent = Intent(context, MonthWidget::class.java).setAction(ACTION_MONTH)
            .setData(Uri.parse("calendar://month/$id/$amount"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra("move", amount)
        return PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // Serialize job and broadcast renderers so an older month cannot overwrite a navigation refresh.
    @Synchronized
    fun updateAll(context: Context, clock: Clock = Clock.systemDefaultZone()) {
        // Schedule first so a rendering failure cannot break the next day's automatic refresh.
        WidgetDayRefresh.schedule(context)
        val app = context.applicationContext as CalendarApplication
        val manager = AppWidgetManager.getInstance(context)
        val today = CalendarEngine.clamp(LocalDate.now(clock))
        manager.getAppWidgetIds(ComponentName(context, TodayWidget::class.java)).forEach { id ->
            val calendar = app.holidays.load(today.year)
            val info = CalendarEngine.day(today, calendar?.days?.get(today))
            val views = RemoteViews(context.packageName, R.layout.widget_today)
            background(context, views, id)
            views.setTextViewText(R.id.today_month, "${today.year} 年 ${today.monthValue} 月 · 星期${CalendarEngine.weekdays[today.dayOfWeek.value - 1]}")
            views.setTextViewText(R.id.today_day, today.dayOfMonth.toString())
            // weekend numerals are red regardless of statutory work status; badges alone describe adjustments.
            views.setTextColor(R.id.today_day, context.getColor(if (today.dayOfWeek.value >= 6) R.color.widget_holiday else R.color.widget_text))
            views.setTextViewText(R.id.today_lunar, info.lunar)
            val events = (listOf(info.solarTerm) + info.festivals).filter { it.isNotBlank() }.distinct().joinToString(" · ")
            val holiday = info.holiday?.let { "${it.name} · ${if (it.isOffDay) "休" else "班"}" }
            // holiday status must not replace or recolor the green festival label.
            // Previous: views.setTextViewText(R.id.today_event, holiday ?: events.ifBlank { if (calendar == null) "假期安排暂无缓存" else "万年历" })
            views.setTextViewText(R.id.today_event, events.ifBlank { if (calendar == null) "假期安排暂无缓存" else "万年历" })
            views.setTextColor(R.id.today_event, context.getColor(if (events.isBlank()) R.color.widget_muted else R.color.widget_festival))
            views.setViewVisibility(R.id.today_status, if (holiday == null) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.today_status, holiday.orEmpty())
            views.setTextColor(R.id.today_status, context.getColor(if (info.holiday?.isOffDay == false) R.color.widget_workday else R.color.widget_holiday))
            views.setOnClickPendingIntent(R.id.today_root, open(context, id, today))
            manager.updateAppWidget(id, views)
        }
        manager.getAppWidgetIds(ComponentName(context, MonthWidget::class.java)).forEach { id -> renderMonth(context, manager, id, today) }
    }

    private fun renderMonth(context: Context, manager: AppWidgetManager, id: Int, today: LocalDate) {
        val month = month(context, id, YearMonth.from(today))
        val dates = CalendarEngine.grid(month)
        val app = context.applicationContext as CalendarApplication
        val calendars = dates.map { it.year }.distinct().associateWith { app.holidays.load(it) }
        val views = RemoteViews(context.packageName, R.layout.widget_month)
        background(context, views, id)
        views.setTextViewText(R.id.month_title, "${month.year} 年 ${month.monthValue} 月")
        views.setOnClickPendingIntent(R.id.month_previous, move(context, id, -1))
        views.setOnClickPendingIntent(R.id.month_next, move(context, id, 1))
        views.setOnClickPendingIntent(R.id.month_reset, move(context, id, 0))
        views.setFloat(R.id.month_previous, "setAlpha", if (month == CalendarEngine.firstMonth) .25f else 1f)
        views.setFloat(R.id.month_next, "setAlpha", if (month == CalendarEngine.lastMonth) .25f else 1f)
        // missing-year data must be distinguishable from a month without statutory holidays; never infer adjustments.
        // Previous: views.setTextViewText(R.id.month_status, if (calendars[month.year] == null) "假期安排暂无缓存" else "休：假期  班：调休")
        // Hide the explanatory footer; retain the warning when statutory data has not been fetched.
        val missingHolidays = calendars[month.year] == null
        views.setTextViewText(R.id.month_status, if (missingHolidays)
            "${month.year} 年休/班未知 · 假期安排未获取" else "")
        views.setViewVisibility(R.id.month_status, if (missingHolidays) View.VISIBLE else View.GONE)
        views.removeAllViews(R.id.month_weekdays)
        CalendarEngine.weekdays.forEach { label ->
            // enlarged date rows must not clip the shorter weekday header.
            // Previous header: RemoteViews(context.packageName, R.layout.widget_cell)
            val cell = RemoteViews(context.packageName, R.layout.widget_weekday)
            cell.setTextViewText(R.id.cell_day, label)
            // Previous: cell.setTextColor(R.id.cell_day, context.getColor(R.color.widget_muted))
            cell.setTextColor(R.id.cell_day, context.getColor(if (label == "六" || label == "日") R.color.widget_holiday else R.color.widget_muted))
            // Previous header hid cell_lunar and cell_badge; dedicated headings contain only cell_day.
            // cell.setViewVisibility(R.id.cell_lunar, View.GONE)
            // cell.setViewVisibility(R.id.cell_badge, View.GONE)
            views.addView(R.id.month_weekdays, cell)
        }
        views.removeAllViews(R.id.month_rows)
        dates.chunked(7).forEach { week ->
            val row = RemoteViews(context.packageName, R.layout.widget_row)
            week.forEach { date ->
                val cell = RemoteViews(context.packageName, R.layout.widget_cell)
                if (date !in CalendarEngine.firstDate..CalendarEngine.lastDate) {
                    cell.setViewVisibility(R.id.cell_root, View.INVISIBLE)
                } else {
                    // hosts can recycle cells from header/previous months; reset every conditional visibility before applying current data.
                    cell.setViewVisibility(R.id.cell_root, View.VISIBLE)
                    cell.setViewVisibility(R.id.cell_lunar, View.VISIBLE)
                    cell.setViewVisibility(R.id.cell_badge, View.GONE)
                    cell.setInt(R.id.cell_root, "setBackgroundResource", 0)
                    // Always reset both states: hosts can reuse yesterday's highlighted cell after midnight.
                    cell.setViewVisibility(R.id.cell_today_ring, if (date == today) View.VISIBLE else View.GONE)
                    val info = CalendarEngine.day(date, calendars[date.year]?.days?.get(date))
                    // independent badge remains visible in narrow cells; green labels match the app.
                    // Previous: cell.setTextViewText(R.id.cell_day, date.dayOfMonth.toString() + (info.holiday?.let { if (it.isOffDay) "休" else "班" } ?: ""))
                    cell.setTextViewText(R.id.cell_day, date.dayOfMonth.toString())
                    info.holiday?.let {
                        cell.setViewVisibility(R.id.cell_badge, View.VISIBLE)
                        cell.setTextViewText(R.id.cell_badge, if (it.isOffDay) "休" else "班")
                        // opaque badge colors remain legible over transparent widget backgrounds.
                        // Previous: cell.setTextColor(R.id.cell_badge, context.getColor(if (it.isOffDay) R.color.widget_holiday else R.color.widget_workday))
                        cell.setTextColor(R.id.cell_badge, android.graphics.Color.WHITE)
                        cell.setInt(R.id.cell_badge, "setBackgroundResource", if (it.isOffDay) R.drawable.widget_badge_rest else R.drawable.widget_badge_work)
                    }
                    // Previous unstyled label: cell.setTextViewText(R.id.cell_lunar, info.label)
                    // plain text clears the old bold span on recycled widget cells, without changing badge geometry.
                    /* Previous bold label:
                    val label = android.text.SpannableString(info.label)
                    if (info.festivals.isNotEmpty() || info.solarTerm.isNotBlank()) {
                        label.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    cell.setTextViewText(R.id.cell_lunar, label)
                    */
                    cell.setTextViewText(R.id.cell_lunar, info.label)
                    // Previous: if (info.festivals.isNotEmpty() || info.solarTerm.isNotBlank())
                    //     cell.setTextColor(R.id.cell_lunar, context.getColor(R.color.widget_festival))
                    cell.setTextColor(R.id.cell_lunar, context.getColor(
                        if (info.festivals.isNotEmpty() || info.solarTerm.isNotBlank()) R.color.widget_festival else R.color.widget_muted))
                    // Previous: cell.setFloat(R.id.cell_root, "setAlpha", if (YearMonth.from(date) == month) 1f else .35f)
                    // keep badges opaque and only dim text from neighboring months.
                    cell.setFloat(R.id.cell_day, "setAlpha", if (YearMonth.from(date) == month) 1f else .65f)
                    cell.setFloat(R.id.cell_lunar, "setAlpha", if (YearMonth.from(date) == month) 1f else .65f)
                    // Today's circle is rendered separately; weekday/holiday colors keep their meaning.
                    // Previous: info.holiday?.let { cell.setTextColor(R.id.cell_day, context.getColor(if (it.isOffDay) R.color.widget_holiday else R.color.widget_workday)) }
                    cell.setTextColor(R.id.cell_day, context.getColor(if (date.dayOfWeek.value >= 6) R.color.widget_holiday else R.color.widget_text))
                    // Previous description omitted statutory status.
                    // cell.setContentDescription(R.id.cell_root, "$date ${info.lunar} ${info.label}")
                    cell.setContentDescription(R.id.cell_root, "$date ${info.lunar} ${info.label} ${info.holiday?.let { if (it.isOffDay) "放假" else "调休上班" }.orEmpty()}")
                    cell.setOnClickPendingIntent(R.id.cell_root, open(context, id, date))
                }
                row.addView(R.id.row_cells, cell)
            }
            views.addView(R.id.month_rows, row)
        }
        manager.updateAppWidget(id, views)
    }
}
