package com.ben.perpetualcalendar

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import com.ben.perpetualcalendar.data.CalendarEngine
import com.ben.perpetualcalendar.holiday.*
import com.ben.perpetualcalendar.widget.MonthWidget
import com.ben.perpetualcalendar.widget.TodayWidget
import com.ben.perpetualcalendar.widget.WidgetRenderer
import com.ben.perpetualcalendar.ui.CalendarViewModel
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// device-side checks exercise Android's actual JSON/AtomicFile APIs without a simulated Android runtime.
class CalendarInstrumentation : Instrumentation() {
    private val passed = mutableListOf<String>()
    private var widgetSnapshot: android.graphics.Bitmap? = null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val results = Bundle()
        try {
            calendarChecks()
            holidayChecks()
            widgetChecks()
            navigationChecks()
            results.putString("stream", "\nPASS ${passed.size} checks\n" + passed.joinToString("\n"))
            results.putInt("passed", passed.size)
            finish(Activity.RESULT_OK, results)
        } catch (exception: Exception) {
            Log.e("CalendarChecks", "验证失败", exception)
            results.putString("stream", "\nFAIL after ${passed.size} checks: ${exception.stackTraceToString()}")
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    private fun verify(name: String, condition: Boolean) {
        check(condition) { name }
        passed += name
    }

    // idle UI does not imply the system delivered a PendingIntent; await the observable result with a bounded timeout.
    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
        waitForIdleSync()
    }

    private fun calendarChecks() {
        verify("2026 春节", "春节" in CalendarEngine.day(LocalDate.of(2026, 2, 17)).festivals)
        verify("2026 除夕", "除夕" in CalendarEngine.day(LocalDate.of(2026, 2, 16)).festivals)
        verify("2024 春节", "春节" in CalendarEngine.day(LocalDate.of(2024, 2, 10)).festivals)
        verify("2025 闰六月不重复节日", CalendarEngine.day(LocalDate.of(2025, 7, 25)).lunar.contains("闰六月"))
        verify("2026 清明", CalendarEngine.day(LocalDate.of(2026, 4, 5)).solarTerm == "清明")
        val sameDay = CalendarEngine.day(LocalDate.of(2020, 10, 1))
        verify("国庆和中秋同日保留", sameDay.festivals.containsAll(listOf("国庆节", "中秋节")))
        // shared labels must prefer traditional festivals while preserving all details.
        verify("同日传统节日优先", sameDay.label == "中秋节" && sameDay.festivals.first() == "中秋节")
        verify("光棍节", "光棍节" in CalendarEngine.day(LocalDate.of(2026, 11, 11)).festivals)
        verify("程序员节", "程序员节" in CalendarEngine.day(LocalDate.of(2026, 10, 24)).festivals)
        verify("护士节", "护士节" in CalendarEngine.day(LocalDate.of(2026, 5, 12)).festivals)
        verify("母亲节按第二个周日", "母亲节" in CalendarEngine.day(LocalDate.of(2026, 5, 10)).festivals &&
            "母亲节" !in CalendarEngine.day(LocalDate.of(2025, 5, 10)).festivals)
        verify("父亲节按第三个周日", "父亲节" in CalendarEngine.day(LocalDate.of(2026, 6, 21)).festivals)
        verify("公历闰日", CalendarEngine.day(LocalDate.of(2024, 2, 29)).date.dayOfMonth == 29)
        verify("周一为每周起点", CalendarEngine.grid(YearMonth.of(2026, 11)).first().dayOfWeek.value == 1)
        verify("六行月历", CalendarEngine.grid(YearMonth.of(2026, 11)).size == 42)
        verify("最小日期", CalendarEngine.day(CalendarEngine.firstDate).lunar.isNotBlank())
        verify("最大日期", CalendarEngine.day(CalendarEngine.lastDate).lunar.isNotBlank())
        verify("日期范围钳制", CalendarEngine.clamp(LocalDate.of(2100, 1, 1)) == CalendarEngine.lastDate)
    }

    private fun holidayChecks() {
        // Local midnight must follow calendar days, including DST transitions rather than fixed 24-hour delays.
        val shanghai = java.time.ZoneId.of("Asia/Shanghai")
        val midnight = java.time.ZonedDateTime.of(2026, 12, 31, 23, 59, 0, 0, shanghai)
        verify("跨年刷新安排在当地次日零点", com.ben.perpetualcalendar.widget.WidgetDayRefresh.nextMidnight(midnight) ==
            java.time.ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, shanghai))
        val newYork = java.time.ZoneId.of("America/New_York")
        val spring = java.time.LocalDate.of(2026, 3, 8).atStartOfDay(newYork)
        val autumn = java.time.LocalDate.of(2026, 11, 1).atStartOfDay(newYork)
        verify("夏令时开始按23小时日刷新", java.time.Duration.between(spring, com.ben.perpetualcalendar.widget.WidgetDayRefresh.nextMidnight(spring)).toHours() == 23L)
        verify("夏令时结束按25小时日刷新", java.time.Duration.between(autumn, com.ben.perpetualcalendar.widget.WidgetDayRefresh.nextMidnight(autumn)).toHours() == 25L)
        // test both sides of November eligibility without changing the device clock.
        // Previous boundary: November 30 / December 1.
        val octoberEnd = LocalDate.of(2026, 10, 31)
        val novemberStart = LocalDate.of(2026, 11, 1)
        verify("10 月 31 日仅获取当年", HolidaySyncPolicy.targetYears(octoberEnd) == listOf(2026))
        verify("11 月 1 日包含下一年", HolidaySyncPolicy.targetYears(novemberStart) == listOf(2026, 2027))
        verify("11 月底仍包含下一年", HolidaySyncPolicy.targetYears(LocalDate.of(2026, 11, 30)) == listOf(2026, 2027))
        verify("12 月仍包含下一年", HolidaySyncPolicy.targetYears(LocalDate.of(2026, 12, 1)) == listOf(2026, 2027))
        verify("跨年后转为当年", HolidaySyncPolicy.targetYears(LocalDate.of(2027, 1, 1)) == listOf(2027))
        verify("2099 边界不请求 2100", HolidaySyncPolicy.targetYears(LocalDate.of(2099, 12, 1)) == listOf(2099))
        val parsed = HolidayParser.parse(2026, raw(2026))
        verify("区分休息与调休", parsed.days.values.map { it.isOffDay } == listOf(true, false))
        verify("年份错配被拒绝", rejects { HolidayParser.parse(2027, raw(2026)) })
        verify("小数年份被拒绝", rejects { HolidayParser.parse(2026, raw(2026).replace("\"year\":2026", "\"year\":2026.5")) })
        verify("空数据被拒绝", rejects { HolidayParser.parse(2026, """{"year":2026,"papers":["https://www.gov.cn/a"],"days":[]}""") })
        verify("重复日期被拒绝", rejects { HolidayParser.parse(2026, raw(2026).replace("2026-01-04", "2026-01-01")) })
        verify("非布尔休息标记被拒绝", rejects { HolidayParser.parse(2026, raw(2026).replace("true", "\"true\"")) })
        verify("伪造公告域名被拒绝", rejects { HolidayParser.parse(2026, raw(2026).replace("www.gov.cn", "www.gov.cn.example.com")) })
        val actualYear = HolidayParser.parse(2026, context.assets.open("holidays-2026.json").bufferedReader().use { it.readText() })
        verify("真实 2026 年公告数据可解析", actualYear.days[LocalDate.of(2026, 2, 17)]?.isOffDay == true)
        verify("真实 2026 年调休数据可解析", actualYear.days[LocalDate.of(2026, 1, 4)]?.isOffDay == false)
        val store = MemoryStore()
        var calls = 0
        val errors = mutableListOf<Exception>()
        val sync = HolidaySynchronizer(store, { calls++; raw(it) }, { _, error -> errors += error })
        verify("成功下载并缓存当年", sync.sync(octoberEnd) && calls == 1)
        verify("已成功年份不重复获取", !sync.sync(octoberEnd.minusDays(1)) && calls == 1)
        verify("11 月补取下一年", sync.sync(novemberStart) && calls == 2)
        verify("同日和后续日期均不重复", !sync.sync(novemberStart) && !sync.sync(novemberStart.plusDays(10)) && calls == 2)
        val failedStore = MemoryStore()
        var failures = 0
        val failure = HolidaySynchronizer(failedStore, { failures++; throw IOException("simulated HTTP 404") }, { _, error -> errors += error })
        failure.sync(octoberEnd); failure.sync(octoberEnd)
        verify("失败同日仅尝试一次", failures == 1 && failedStore.load(2026) == null)
        failure.sync(octoberEnd.plusDays(1))
        verify("失败次日允许重试", failures == 3)
        val invalidStore = MemoryStore()
        HolidaySynchronizer(invalidStore, { "invalid" }, { _, error -> errors += error }).sync(octoberEnd)
        verify("无效响应不标记成功", invalidStore.load(2026) == null)
        // failures must retry on every entry while background requests remain throttled and success remains permanent.
        val entryStore = MemoryStore().apply { save(2026, raw(2026)) }
        var entryCalls = 0
        val entrySync = HolidaySynchronizer(entryStore, {
            entryCalls++
            when (entryCalls) {
                1, 2 -> throw IOException("simulated HTTP 404")
                3 -> "invalid"
                else -> raw(it)
            }
        }, { _, error -> errors += error })
        verify("11 月前进入不请求下一年", !entrySync.sync(octoberEnd, appEntry = true) && entryCalls == 0)
        entrySync.sync(novemberStart)
        verify("后台失败后同日进入立即重试", !entrySync.sync(novemberStart, appEntry = true) && entryCalls == 2)
        verify("同日再次进入重试且坏数据不缓存", !entrySync.sync(novemberStart, appEntry = true) && entryCalls == 3 && entryStore.load(2027) == null)
        verify("前台失败后后台仍每日限次", !entrySync.sync(novemberStart) && entryCalls == 3)
        verify("同日后续进入可成功缓存", entrySync.sync(novemberStart, appEntry = true) && entryCalls == 4 && entryStore.load(2027) != null)
        verify("成功后同日及后续进入均不下载", !entrySync.sync(novemberStart, appEntry = true) && !entrySync.sync(novemberStart.plusDays(3), appEntry = true) && entryCalls == 4)
        // Previous empty store tested only current-year background synchronization.
        val concurrent = MemoryStore().apply { save(2026, raw(2026)) }
        var concurrentCalls = 0
        val single = HolidaySynchronizer(concurrent, { concurrentCalls++; Thread.sleep(50); raw(it) }, { _, error -> errors += error })
        val pool = Executors.newFixedThreadPool(2)
        val done = CountDownLatch(2)
        try {
            // Previous call: single.sync(octoberEnd)
            repeat(2) { pool.execute { single.sync(novemberStart, appEntry = true); done.countDown() } }
            verify("并发进入成功年份去重", done.await(10, TimeUnit.SECONDS) && concurrentCalls == 1)
        } finally { pool.shutdownNow() }
        val directory = File(targetContext.cacheDir, "holiday-test-${System.nanoTime()}")
        val isolated = object : ContextWrapper(targetContext) {
            override fun getFilesDir(): File = directory
            override fun getApplicationContext() = this
        }
        try {
            val disk = HolidayRepository(isolated)
            disk.save(2026, raw(2026)); disk.markAttempt(2026, octoberEnd)
            val restarted = HolidayRepository(isolated)
            verify("进程重建后年度缓存仍在", restarted.load(2026)?.days?.size == 2)
            verify("进程重建后重试日期仍在", restarted.lastAttempt(2026) == octoberEnd)
            File(directory, "holidays/2026.json").writeText("corrupt")
            verify("损坏缓存不视为成功", restarted.load(2026) == null)
        } finally { directory.deleteRecursively() }
    }

    private fun rejects(block: () -> Unit): Boolean = try { block(); false } catch (_: Exception) { true }

    private fun widgetChecks() {
        val context = targetContext
        val manager = AppWidgetManager.getInstance(context)
        val host = AppWidgetHost(context, 0xCA1201)
        val ids = mutableListOf<Int>()
        fun shell(command: String): String =
            ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
        val userId = shell("am get-current-user").trim().toInt()
        // Binding permission is temporary and the test host owns only the IDs created here.
        shell("appwidget grantbind --package ${context.packageName} --user $userId")
        try {
            fun bind(provider: Class<*>): Pair<Int, AppWidgetHostView> {
                val id = host.allocateAppWidgetId()
                ids += id
                check(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, provider))) { "测试组件绑定失败" }
                lateinit var view: AppWidgetHostView
                runOnMainSync { view = host.createView(context, id, manager.getAppWidgetInfo(id)) }
                return id to view
            }
            runOnMainSync { host.startListening() }
            val (todayId, todayView) = bind(TodayWidget::class.java)
            val (firstId, firstView) = bind(MonthWidget::class.java)
            val (secondId, secondView) = bind(MonthWidget::class.java)
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("当天组件正常渲染", todayView.findViewById<TextView>(R.id.today_day)?.text?.toString() == CalendarEngine.clamp(LocalDate.now()).dayOfMonth.toString())
            val now = CalendarEngine.clamp(YearMonth.now())
            val originalTitle = "${now.year} 年 ${now.monthValue} 月"
            verify("整月组件正常渲染", firstView.findViewById<TextView>(R.id.month_title)?.text == originalTitle)
            verify("整月组件日期格正常渲染", firstView.findViewById<TextView>(R.id.cell_day) != null)
            verify("组件配置入口已注册", manager.getAppWidgetInfo(firstId).configure == ComponentName(context, com.ben.perpetualcalendar.widget.WidgetConfigurationActivity::class.java))
            verify("旧组件默认不透明", WidgetRenderer.opacity(context, firstId) == 100)
            WidgetRenderer.saveOpacity(context, firstId, 35)
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("背景透明度实际渲染", firstView.findViewById<android.widget.ImageView>(R.id.widget_background_image).imageAlpha == 35 * 255 / 100)
            verify("透明度按实例隔离", WidgetRenderer.opacity(context, secondId) == 100)
            WidgetRenderer.navigate(context, Intent(WidgetRenderer.ACTION_MONTH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, firstId).putExtra("move", -1))
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            val previous = CalendarEngine.clamp(now.minusMonths(1))
            verify("组件切换上个月", firstView.findViewById<TextView>(R.id.month_title)?.text == "${previous.year} 年 ${previous.monthValue} 月")
            verify("组件多实例月份隔离", secondView.findViewById<TextView>(R.id.month_title)?.text == originalTitle)
            WidgetRenderer.restore(context, intArrayOf(firstId, secondId), intArrayOf(secondId, firstId))
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("恢复时交叉 ID 不丢失月份", secondView.findViewById<TextView>(R.id.month_title)?.text == "${previous.year} 年 ${previous.monthValue} 月")
            verify("交叉 ID 保留透明度", WidgetRenderer.opacity(context, secondId) == 35 && WidgetRenderer.opacity(context, firstId) == 100)
            WidgetRenderer.restore(context, intArrayOf(secondId), intArrayOf(secondId))
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("恢复时同 ID 保留月份", secondView.findViewById<TextView>(R.id.month_title)?.text == "${previous.year} 年 ${previous.monthValue} 月")
            verify("同 ID 保留透明度", WidgetRenderer.opacity(context, secondId) == 35)
            WidgetRenderer.navigate(context, Intent(WidgetRenderer.ACTION_MONTH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, secondId).putExtra("move", 0))
            verify("回到当前月保留透明度", WidgetRenderer.opacity(context, secondId) == 35)
            WidgetRenderer.navigate(context, Intent(WidgetRenderer.ACTION_MONTH).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, firstId).putExtra("move", 0))
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("组件回到当前月", firstView.findViewById<TextView>(R.id.month_title)?.text == originalTitle)
            verify("当天与月历 ID 独立", todayId != firstId && firstId != secondId)
            val activity = startActivitySync(Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_DATE, "2026-02-17").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            val model = ViewModelProvider(activity)[CalendarViewModel::class.java]
            verify("日期跳转显示对应日期", model.state.value.selected == LocalDate.of(2026, 2, 17))
            runOnMainSync { todayView.findViewById<android.view.View>(R.id.today_root).performClick() }
            awaitCondition { model.state.value.selected == CalendarEngine.clamp(LocalDate.now()) }
            waitForIdleSync()
            verify("点击当天组件进入今天", model.state.value.selected == CalendarEngine.clamp(LocalDate.now()))
            runOnMainSync { firstView.findViewById<android.view.ViewGroup>(R.id.month_rows).findViewById<android.view.View>(R.id.cell_root).performClick() }
            awaitCondition { model.state.value.selected == CalendarEngine.grid(now).first() }
            waitForIdleSync()
            verify("点击月历组件进入选中日期", model.state.value.selected == CalendarEngine.grid(now).first())
            // Use only this temporary host's settings; never change the user's launcher widget month.
            val app = context.applicationContext as CalendarApplication
            if (app.holidays.load(2026) == null) app.holidays.save(2026, this.context.assets.open("holidays-2026.json").bufferedReader().use { it.readText() })
            context.getSharedPreferences("widgets", 0).edit().putString("month_$firstId", "2026-02").commit()
            fun clock(date: String) = java.time.Clock.fixed(java.time.LocalDate.parse(date).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant(), java.time.ZoneId.systemDefault())
            WidgetRenderer.updateAll(context, clock("2026-02-17"))
            waitForIdleSync()
            val rows = firstView.findViewById<android.view.ViewGroup>(R.id.month_rows)
            val cells = (0 until rows.childCount).flatMap { row ->
                val group = rows.getChildAt(row) as android.view.ViewGroup
                (0 until group.childCount).map { group.getChildAt(it) }
            }
            fun cell(day: String) = cells.first { it.findViewById<TextView>(R.id.cell_day).text.toString() == day }
            verify("当天显示红色手绘圈", cell("17").findViewById<android.widget.ImageView>(R.id.cell_today_ring).let {
                it.visibility == android.view.View.VISIBLE && it.drawable is android.graphics.drawable.VectorDrawable &&
                    it.drawable.intrinsicWidth == it.drawable.intrinsicHeight && context.getColor(R.color.widget_today) == android.graphics.Color.parseColor("#F05A50")
            })
            verify("非当天不圈注", cell("18").findViewById<android.view.View>(R.id.cell_today_ring).visibility == android.view.View.GONE)
            verify("休角标独立显示", cell("17").findViewById<TextView>(R.id.cell_badge).let { it.text == "休" && it.visibility == android.view.View.VISIBLE })
            verify("班角标独立显示", cell("14").findViewById<TextView>(R.id.cell_badge).let { it.text == "班" && it.visibility == android.view.View.VISIBLE })
            // Styled text is a Spanned value; compare its visible characters.
            verify("节日名称标绿", cell("17").findViewById<TextView>(R.id.cell_lunar).let { it.text.toString() == "春节" && it.currentTextColor == context.getColor(R.color.widget_festival) })
            // assert rendered span styles, enlarged numbers and raised badge geometry.
            fun boldLabel(day: String): Boolean {
                val text = cell(day).findViewById<TextView>(R.id.cell_lunar).text as? android.text.Spanned ?: return false
                return text.getSpans(0, text.length, android.text.style.StyleSpan::class.java).any { it.style == android.graphics.Typeface.BOLD }
            }
            // verify the requested regular-weight WeChat green.
            // Previous: verify("绿色节日文字加粗", boldLabel("17"))
            verify("绿色节日文字不加粗", !boldLabel("17"))
            verify("节日使用微信绿", context.getColor(R.color.widget_festival) == android.graphics.Color.parseColor("#07C160"))
            verify("普通农历不加粗", !boldLabel("9"))
            verify("组件日期数字放大至16sp", kotlin.math.abs(cell("17").findViewById<TextView>(R.id.cell_day).textSize - android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, context.resources.displayMetrics)) < .1f)
            // validate actual geometry at minimum widget size, not just RemoteViews text assignments.
            verify("周六调休数字仍为红色", cell("14").findViewById<TextView>(R.id.cell_day).currentTextColor == context.getColor(R.color.widget_holiday))
            verify("周日数字为红色", cell("8").findViewById<TextView>(R.id.cell_day).currentTextColor == context.getColor(R.color.widget_holiday))
            verify("普通周末不标休", cell("8").findViewById<TextView>(R.id.cell_badge).visibility == android.view.View.GONE)
            verify("普通工作日数字颜色", cell("9").findViewById<TextView>(R.id.cell_day).currentTextColor == context.getColor(R.color.widget_text))
            verify("休班角标为白字实底", cell("14").findViewById<TextView>(R.id.cell_badge).let { it.currentTextColor == android.graphics.Color.WHITE && it.background != null })
            // verify semantic colors and actual circular geometry on the rendered host.
            verify("休为绿色圆形背景", (cell("17").findViewById<TextView>(R.id.cell_badge).background as android.graphics.drawable.GradientDrawable).let {
                // requested rest fill replaces #216237.
                it.shape == android.graphics.drawable.GradientDrawable.OVAL && it.color?.defaultColor == android.graphics.Color.parseColor("#07C160") })
            verify("班为红色圆形背景", (cell("14").findViewById<TextView>(R.id.cell_badge).background as android.graphics.drawable.GradientDrawable).let {
                it.shape == android.graphics.drawable.GradientDrawable.OVAL && it.color?.defaultColor == android.graphics.Color.parseColor("#982B25") })
            verify("切月后农历和节日恢复可见", cell("17").findViewById<TextView>(R.id.cell_lunar).visibility == android.view.View.VISIBLE &&
                cell("9").findViewById<TextView>(R.id.cell_lunar).visibility == android.view.View.VISIBLE)
            var badgeFits = false
            var lunarFits = false
            var datesCentered = false
            // attach the temporary host to a real window so pre-draw and hardware text rendering participate in the screenshot.
            runOnMainSync {
                val density = context.resources.displayMetrics.density
                val frame = android.widget.FrameLayout(activity)
                frame.addView(firstView, android.widget.FrameLayout.LayoutParams((250 * density).toInt(), (300 * density).toInt(), android.view.Gravity.CENTER))
                activity.setContentView(frame)
            }
            Thread.sleep(300)
            waitForIdleSync()
            runOnMainSync {
                val density = context.resources.displayMetrics.density
                val width = (250 * density).toInt()
                val height = (300 * density).toInt()
                firstView.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY))
                firstView.layout(0, 0, width, height)
                val badge = cell("14").findViewById<TextView>(R.id.cell_badge)
                val number = cell("14").findViewById<TextView>(R.id.cell_day)
                Log.i("CalendarChecks", "badge=(${badge.left},${badge.top},${badge.right},${badge.bottom}) baseline=${badge.baseline}; number=(${number.left},${number.top},${number.right},${number.bottom}) baseline=${number.baseline}")
                // Font fallback can give both TextViews the same top despite a visibly raised glyph; compare actual glyph bounds and baselines.
                val numberGlyph = android.graphics.Rect().also { number.paint.getTextBounds("14", 0, 2, it) }
                val badgeGlyph = android.graphics.Rect().also { badge.paint.getTextBounds("班", 0, 1, it) }
                // overlay views share width; compare actual drawn glyphs and confirm badged/unbadged dates keep the same center.
                val numberInk = android.graphics.RectF(numberGlyph).apply {
                    offset(number.x + (number.width - number.paint.measureText("14")) / 2f, number.y + number.baseline)
                }
                val badgeInk = android.graphics.RectF(badgeGlyph).apply {
                    offset(badge.x + (badge.width - badge.paint.measureText("班")) / 2f, badge.y + badge.baseline)
                }
                badgeFits = badge.width > 0 && badge.width == badge.height && badge.height >= badge.paint.fontMetrics.let { it.descent - it.ascent } &&
                    // Previous layout required number.right <= badge.left; full-width centered dates now use separate overlay bounds.
                    number.paint.measureText("14") <= number.width && !android.graphics.RectF.intersects(numberInk, badgeInk) &&
                    badgeInk.top < numberInk.top && numberInk.bottom <= (number.parent as android.view.View).height &&
                    badge.bottom <= (badge.parent as android.view.View).height
                datesCentered = listOf("9", "14", "17").all { day ->
                    val dateView = cell(day).findViewById<TextView>(R.id.cell_day)
                    val parent = dateView.parent as android.view.View
                    kotlin.math.abs(dateView.x + dateView.width / 2f - parent.width / 2f) < 1f &&
                        dateView.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK == android.view.Gravity.CENTER_HORIZONTAL
                }
                val lunar = cell("17").findViewById<TextView>(R.id.cell_lunar)
                val visible = android.graphics.Rect()
                lunarFits = lunar.getLocalVisibleRect(visible) && visible.height() >= lunar.paint.fontMetrics.let { it.descent - it.ascent }
                Log.i("CalendarChecks", "lunar geometry=${lunar.width}x${lunar.height} baseline=${lunar.baseline} visible=$visible text=${lunar.text} parent=${(lunar.parent as android.view.View).height}")
                // Previous software-only snapshot skipped the attached-window drawing lifecycle:
                // val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                // firstView.draw(android.graphics.Canvas(bitmap)); widgetSnapshot = bitmap
            }
            widgetSnapshot = uiAutomation.takeScreenshot()
            verify("最小尺寸休班角标不重叠不裁字", badgeFits)
            verify("有无休班角标的日期都居中", datesCentered)
            verify("组件休班文字恢复至9sp", kotlin.math.abs(cell("14").findViewById<TextView>(R.id.cell_badge).textSize - android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 9f, context.resources.displayMetrics)) < .1f)
            verify("最小尺寸农历节日文字未被裁切", lunarFits)
            widgetSnapshot?.let { bitmap ->
                try { File(context.cacheDir, "widget-test.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
                finally { bitmap.recycle(); widgetSnapshot = null }
            }
            // Render a simulated next day without changing the device clock, then deliver the real background PendingIntent with the Activity closed.
            WidgetRenderer.updateAll(context, clock("2026-02-18"))
            waitForIdleSync()
            fun highlightedDays(): List<String> {
                val currentRows = firstView.findViewById<android.view.ViewGroup>(R.id.month_rows)
                return (0 until currentRows.childCount).flatMap { row ->
                    val group = currentRows.getChildAt(row) as android.view.ViewGroup
                    (0 until group.childCount).map { group.getChildAt(it) }
                }.filter { it.findViewById<android.view.View>(R.id.cell_today_ring).visibility == android.view.View.VISIBLE }
                    .map { it.findViewById<TextView>(R.id.cell_day).text.toString() }
            }
            verify("跨天圈注移动且清除旧圆圈", highlightedDays() == listOf("18"))
            runOnMainSync { activity.finish() }
            com.ben.perpetualcalendar.widget.WidgetDayRefresh.operation(context).send()
            awaitCondition { todayView.findViewById<TextView>(R.id.today_day).text.toString() == LocalDate.now().dayOfMonth.toString() }
            verify("关闭界面后后台接收器自动刷新日期", todayView.findViewById<TextView>(R.id.today_day).text.toString() == LocalDate.now().dayOfMonth.toString())
            verify("后台刷新不改浏览月份", firstView.findViewById<TextView>(R.id.month_title).text.toString() == "2026 年 2 月")
            context.getSharedPreferences("widgets", 0).edit().putString("month_$firstId", "2098-02").commit()
            WidgetRenderer.updateAll(context)
            waitForIdleSync()
            verify("缺失年份明确提示休班未知", firstView.findViewById<TextView>(R.id.month_status).text.toString().let {
                it.contains("2098") && it.contains("休/班未知") && it.contains("未获取") })
            val configure = startActivitySync(Intent(context, com.ben.perpetualcalendar.widget.WidgetConfigurationActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, firstId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Activity
            runOnMainSync { configure.finish() }
            verify("取消配置不修改透明度", WidgetRenderer.opacity(context, firstId) == 100)
            startActivitySync(Intent(context, com.ben.perpetualcalendar.widget.WidgetConfigurationActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, firstId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Thread.sleep(500)
            waitForIdleSync()
            fun findNode(node: android.view.accessibility.AccessibilityNodeInfo?, predicate: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean): android.view.accessibility.AccessibilityNodeInfo? {
                if (node == null || predicate(node)) return node
                for (index in 0 until node.childCount) {
                    val found = findNode(node.getChild(index), predicate)
                    if (found != null) return found
                }
                return null
            }
            val slider = checkNotNull(findNode(uiAutomation.rootInActiveWindow) { it.rangeInfo != null })
            verify("配置滑杆可调整透明度", slider.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                Bundle().apply { putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 65f) }))
            waitForIdleSync()
            var button = checkNotNull(findNode(uiAutomation.rootInActiveWindow) { it.text?.toString() == "保存并添加" })
            while (!button.isClickable && button.parent != null) button = button.parent
            check(button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (WidgetRenderer.opacity(context, firstId) != 35 && System.nanoTime() < deadline) Thread.sleep(50)
            verify("配置页面保存所选透明度", WidgetRenderer.opacity(context, firstId) == 35)
            Thread.sleep(500)
            waitForIdleSync()
            verify("配置保存后刷新组件背景", firstView.findViewById<android.widget.ImageView>(R.id.widget_background_image).imageAlpha == 35 * 255 / 100)
            WidgetRenderer.forget(context, secondId)
            verify("删除组件清理透明度", WidgetRenderer.opacity(context, secondId) == 100)
        } finally {
            runOnMainSync { host.stopListening() }
            ids.forEach { WidgetRenderer.forget(context, it) }
            host.deleteHost()
            shell("appwidget revokebind --package ${context.packageName} --user $userId")
        }
    }

    private fun navigationChecks() {
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val model = ViewModelProvider(activity)[CalendarViewModel::class.java]
        runOnMainSync { model.select(CalendarEngine.firstDate); model.moveMonth(-1) }
        verify("最小月份无法继续切换", model.state.value.selected == CalendarEngine.firstDate)
        runOnMainSync { model.select(CalendarEngine.lastDate); model.moveMonth(1) }
        verify("最大月份无法继续切换", model.state.value.selected == CalendarEngine.lastDate)
        runOnMainSync { model.today() }
        verify("回到今天恢复设备日期", model.state.value.selected == CalendarEngine.clamp(LocalDate.now()))
        // exercise physical swipes against Compose rather than only calling ViewModel methods.
        Thread.sleep(1200)
        waitForIdleSync()
        val cached = kotlinx.coroutines.runBlocking { model.loadMonth(model.state.value.month) }
        verify("切月数据复用同一缓存", cached === kotlinx.coroutines.runBlocking { model.loadMonth(model.state.value.month) })
        runOnMainSync { model.refresh() }
        awaitCondition { model.state.value.days !== cached }
        verify("外部刷新使月份缓存失效", cached !== kotlinx.coroutines.runBlocking { model.loadMonth(model.state.value.month) })
        fun dateBounds(node: android.view.accessibility.AccessibilityNodeInfo?): android.graphics.Rect? {
            if (node == null) return null
            if (node.contentDescription?.toString()?.startsWith(CalendarEngine.grid(model.state.value.month)[10].toString() + " ") == true)
                return android.graphics.Rect().also { node.getBoundsInScreen(it) }
            for (index in 0 until node.childCount) {
                val found = dateBounds(node.getChild(index))
                if (found != null) return found
            }
            return null
        }
        val bounds = checkNotNull(dateBounds(uiAutomation.rootInActiveWindow)) { "找不到可滑动日期格" }
        val width = targetContext.resources.displayMetrics.widthPixels
        fun swipe(from: Int, to: Int) {
            ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("input swipe $from ${bounds.centerY()} $to ${bounds.centerY()} 400"))
                .bufferedReader().use { it.readText() }
            Thread.sleep(700)
            waitForIdleSync()
        }
        val month = model.state.value.month
        swipe(width * 4 / 5, width / 5)
        verify("实际左滑进入下月", model.state.value.month == month.plusMonths(1))
        swipe(width / 5, width * 4 / 5)
        verify("实际右滑返回本月", model.state.value.month == month)
        swipe(width / 2, width / 2 - width / 20)
        verify("短距离拖动回弹保留月份", model.state.value.month == month)
    }

    private class MemoryStore : HolidayStore {
        val years = mutableMapOf<Int, HolidayYear>()
        val attempts = mutableMapOf<Int, LocalDate>()
        override fun load(year: Int) = years[year]
        override fun lastAttempt(year: Int) = attempts[year]
        override fun markAttempt(year: Int, date: LocalDate) { attempts[year] = date }
        override fun save(year: Int, raw: String) { years[year] = HolidayParser.parse(year, raw) }
    }

    private fun raw(year: Int) = """{"year":$year,"papers":["https://www.gov.cn/zhengce/holiday"],"days":[{"name":"元旦","date":"$year-01-01","isOffDay":true},{"name":"元旦","date":"$year-01-04","isOffDay":false}]}"""
}
