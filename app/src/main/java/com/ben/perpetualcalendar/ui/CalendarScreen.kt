package com.ben.perpetualcalendar.ui

import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.interaction.DragInteraction
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import java.time.temporal.ChronoUnit
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ben.perpetualcalendar.data.CalendarEngine
import com.ben.perpetualcalendar.R
import com.ben.perpetualcalendar.data.DayInfo
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private val light = lightColorScheme(
    primary = Color(0xFF42664F), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEADC), onPrimaryContainer = Color(0xFF173724),
    secondaryContainer = Color(0xFFE4ECDF), onSecondaryContainer = Color(0xFF304C39),
    background = Color(0xFFF6F7F2), surface = Color(0xFFFFFFFF),
    onBackground = Color(0xFF213329), onSurface = Color(0xFF213329),
    surfaceVariant = Color(0xFFEBEFE7), onSurfaceVariant = Color(0xFF3F4C42),
)
private val dark = darkColorScheme(
    primary = Color(0xFFB0D2B3), onPrimary = Color(0xFF163823),
    primaryContainer = Color(0xFF304F39), onPrimaryContainer = Color(0xFFDCEADC),
    secondaryContainer = Color(0xFF344D39), onSecondaryContainer = Color(0xFFDEEDDA),
    background = Color(0xFF141C17), surface = Color(0xFF202B25),
    onBackground = Color(0xFFE3ECE1), onSurface = Color(0xFFE3ECE1),
    surfaceVariant = Color(0xFF303E33), onSurfaceVariant = Color(0xFFAFBDAF),
)

// restrained semantic colors preserve holiday/workday meaning in both system themes.
@Composable
fun CalendarTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
}

@Composable
fun CalendarScreen(model: CalendarViewModel) {
    val state by model.state.collectAsState()
    var showMonth by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val pager = rememberPagerState(
        initialPage = ChronoUnit.MONTHS.between(CalendarEngine.firstMonth, state.month).toInt(),
        pageCount = { 199 * 12 },
    )
    // settle selection after a gesture; programmatic jumps animate through the same pager.
    LaunchedEffect(state.month) {
        val target = ChronoUnit.MONTHS.between(CalendarEngine.firstMonth, state.month).toInt()
        if (pager.currentPage != target) pager.animateScrollToPage(target)
    }
    LaunchedEffect(pager) {
        // only a user's drag may select a page; canceled programmatic animations must not override widget date intents.
        /* Previous:
        snapshotFlow { pager.isScrollInProgress }.drop(1).collectLatest { scrolling ->
            if (!scrolling) {
                val month = CalendarEngine.firstMonth.plusMonths(pager.currentPage.toLong())
                if (model.state.value.month != month) model.select(month.atDay(1))
            }
        }
        */
        pager.interactionSource.interactions.filterIsInstance<DragInteraction.Start>().collectLatest {
            val original = model.state.value.month
            snapshotFlow { pager.isScrollInProgress }.first { it }
            snapshotFlow { pager.isScrollInProgress }.first { !it }
            if (model.state.value.month == original) {
                val month = CalendarEngine.firstMonth.plusMonths(pager.settledPage.toLong())
                if (month != original) model.select(month.atDay(1))
            }
        }
    }
    Scaffold(containerColor = colors.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("万年历", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("农历 · 节气 · 假期", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
                FilledTonalButton(onClick = model::today, shape = RoundedCornerShape(14.dp)) { Text("回到今天") }
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showMonth = true }, modifier = Modifier.weight(1f)) {
                    Text("${state.month.year} 年 ${state.month.monthValue} 月  ▾", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                MonthArrow("‹", "上个月", state.month > CalendarEngine.firstMonth) { model.moveMonth(-1) }
                MonthArrow("›", "下个月", state.month < CalendarEngine.lastMonth) { model.moveMonth(1) }
            }
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(24.dp), color = colors.surface) {
                // preserve the old threshold gesture below for traceability; paging now follows the finger.
                /* Previous implementation:
                Column(Modifier.padding(10.dp).pointerInput(state.month) {
                    var distance = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = { if (distance > 100) model.moveMonth(-1) else if (distance < -100) model.moveMonth(1) },
                        onHorizontalDrag = { _, amount -> distance += amount },
                    )
                }) {
                    Row(Modifier.fillMaxWidth()) {
                        CalendarEngine.weekdays.forEachIndexed { index, label ->
                            Text(label, Modifier.weight(1f).padding(vertical = 12.dp), textAlign = TextAlign.Center,
                                color = if (index >= 5) holidayColor() else colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                    if (state.days.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(360.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        state.days.chunked(7).forEach { week ->
                            Row(Modifier.fillMaxWidth()) {
                                week.forEach { (date, info) ->
                                    DayCell(date, info, state, Modifier.weight(1f)) { model.select(date) }
                                }
                            }
                        }
                    }
                }
                */
                // rely on pager's directional prefetch; forcing three complete pages to measure adds work while dragging.
                // Previous: HorizontalPager(state = pager, beyondViewportPageCount = 1) { page ->
                HorizontalPager(state = pager) { page ->
                    val month = CalendarEngine.firstMonth.plusMonths(page.toLong())
                    var days by remember(month) { mutableStateOf<List<Pair<LocalDate, DayInfo?>>>(emptyList()) }
                    LaunchedEffect(month, state.holidayYear) {
                        days = model.loadMonth(month)
                    }
                    Column(Modifier.padding(10.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            CalendarEngine.weekdays.forEachIndexed { index, label ->
                                Text(label, Modifier.weight(1f).padding(vertical = 12.dp), textAlign = TextAlign.Center,
                                    color = if (index >= 5) holidayColor() else colors.onSurfaceVariant, fontSize = 12.sp)
                            }
                        }
                        if (days.isEmpty()) {
                            Box(Modifier.fillMaxWidth().height(384.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        } else {
                            days.chunked(7).forEach { week ->
                                Row(Modifier.fillMaxWidth()) {
                                    week.forEach { (date, info) ->
                                        // pass per-cell flags so selecting a date does not invalidate every cell of all three pages.
                                        // Previous: DayCell(date, info, state.selected, state.today, month, Modifier.weight(1f)) { model.select(date) }
                                        DayCell(date, info, date == state.selected, date == state.today,
                                            date.year == month.year && date.monthValue == month.monthValue, Modifier.weight(1f)) { model.select(date) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("休  法定假期", color = holidayColor(), fontSize = 12.sp)
                Text("班  调休上班", color = workdayColor(), fontSize = 12.sp)
                Text("左右滑动切月", color = colors.onSurfaceVariant, fontSize = 12.sp)
            }
            Spacer(Modifier.height(20.dp))
            state.detail?.let { DetailCard(it, state) }
            Spacer(Modifier.height(16.dp))
            Text("长按桌面空白处 → 小组件 → 万年历，可添加今日卡片或整月日历。", color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            Text("支持 1901—2099 年 · 小年按腊月二十三显示", color = colors.onSurfaceVariant, fontSize = 11.sp)
        }
    }
    if (showMonth) MonthDialog(state.month, onDismiss = { showMonth = false }) {
        model.select(it.atDay(1)); showMonth = false
    }
}

@Composable
private fun MonthArrow(text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = description }, contentPadding = PaddingValues(0.dp)) {
        Text(text, fontSize = 30.sp)
    }
}

// separate high contrast badges and stable cell inputs; avoid allocating CalendarState 42 times per page
/* Previous cell implementation:
@Composable
private fun DayCell(date: LocalDate, info: DayInfo?, state: CalendarState, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val selected = date == state.selected
    val today = date == state.today
    val inMonth = YearMonth.from(date) == state.month
    val background = if (selected) colors.primary else Color.Transparent
    val foreground = if (selected) colors.onPrimary else colors.onSurface.copy(alpha = if (inMonth) 1f else .35f)
    val secondary = if (selected) colors.onPrimary.copy(alpha = .85f) else colors.onSurfaceVariant.copy(alpha = if (inMonth) 1f else .35f)
    Box(modifier.padding(1.dp).heightIn(min = 62.dp)
        .background(background, RoundedCornerShape(12.dp))
        .then(if (today && !selected) Modifier.border(1.dp, colors.primary, RoundedCornerShape(12.dp)) else Modifier)
        .clickable(enabled = info != null, onClick = onClick)
        .semantics { contentDescription = "$date ${info?.lunar.orEmpty()} ${info?.label.orEmpty()} ${info?.holiday?.let { if (it.isOffDay) "放假" else "调休上班" }.orEmpty()}" }) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(date.dayOfMonth.toString(), fontSize = 18.sp, fontWeight = if (selected || today) FontWeight.Bold else FontWeight.Medium, color = foreground)
            Text(info?.label.orEmpty(), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (!selected && inMonth && (!info?.solarTerm.isNullOrBlank() || !info?.festivals.isNullOrEmpty())) colors.primary else secondary)
        }
        info?.holiday?.let { holiday ->
            Text(if (holiday.isOffDay) "休" else "班", modifier = Modifier.align(Alignment.TopEnd).padding(end = 2.dp), fontSize = 9.sp,
                color = if (selected) colors.onPrimary else if (holiday.isOffDay) holidayColor() else workdayColor())
        }
    }
}

*/
@Composable
// Previous: private fun DayCell(date: LocalDate, info: DayInfo?, selectedDate: LocalDate, todayDate: LocalDate, month: YearMonth, modifier: Modifier, onClick: () -> Unit)
private fun DayCell(date: LocalDate, info: DayInfo?, selected: Boolean, today: Boolean, inMonth: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Previous: val selected = date == selectedDate; val today = date == todayDate; val inMonth = YearMonth.from(date) == month
    // Keep weekend red and event green even when selected; a pale selection fill preserves their contrast.
    val alpha = if (inMonth) 1f else .65f
    val foreground = (if (date.dayOfWeek.value >= 6) holidayColor() else colors.onSurface).copy(alpha = alpha)
    val labelColor = (if (!info?.solarTerm.isNullOrBlank() || !info?.festivals.isNullOrEmpty()) festivalColor()
        else colors.onSurfaceVariant).copy(alpha = alpha)
    // keep the six-row pager compact while reserving a separate badge line.
    // Previous: Box(modifier.padding(1.dp).height(72.dp)
    Box(modifier.padding(1.dp).height(64.dp)
        .background(if (selected) colors.primaryContainer else Color.Transparent, RoundedCornerShape(12.dp))
        // Selection keeps its pale fill; today's independent handwritten mark shares the widget asset.
        .then(if (selected && !today) Modifier.border(2.dp, colors.primary, RoundedCornerShape(12.dp)) else Modifier)
        .clickable(enabled = info != null, onClick = onClick)
        .semantics { contentDescription = "$date ${info?.lunar.orEmpty()} ${info?.label.orEmpty()} ${info?.holiday?.let { if (it.isOffDay) "放假" else "调休上班" }.orEmpty()}" }) {
        if (today) {
            Image(painterResource(R.drawable.widget_today), contentDescription = null,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp).size(28.dp))
        }
        // Previous: Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally)
        Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(date.dayOfMonth.toString(), fontSize = 18.sp, fontWeight = if (selected || today) FontWeight.Bold else FontWeight.Medium, color = foreground)
            Text(info?.label.orEmpty(), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                // use regular event text with the requested WeChat green.
                // Previous: fontWeight = if (!info?.festivals.isNullOrEmpty() || !info?.solarTerm.isNullOrBlank()) FontWeight.Bold else FontWeight.Medium
                fontWeight = if (!info?.festivals.isNullOrEmpty() || !info?.solarTerm.isNullOrBlank()) FontWeight.Normal else FontWeight.Medium, color = labelColor)
        }
        info?.holiday?.let { holiday ->
            Text(if (holiday.isOffDay) "休" else "班",
                // move only the App badge 3dp right while keeping its vertical position.
                // Previous: Modifier.align(Alignment.TopEnd).padding(3.dp)
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 3.dp, bottom = 3.dp)
                    // share requested WeChat-green rest fill with the widget, independent of selection.
                    // Previous: .background(if (holiday.isOffDay) Color(0xFF982B25) else Color(0xFF24577C), RoundedCornerShape(4.dp)).padding(horizontal = 3.dp),
                    // Previous rest fill: Color(0xFF216237)
                    .size(14.dp).background(if (holiday.isOffDay) Color(0xFF07C160) else Color(0xFF982B25), CircleShape).wrapContentSize(Alignment.Center),
                // Previous: fontSize = 11.sp, lineHeight = 15.sp
                fontSize = 9.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
    }
}


@Composable
private fun DetailCard(day: DayInfo, state: CalendarState) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(24.dp), color = colors.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (day.date == state.today) "今日" else "日期详情", color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelLarge)
            Text(day.date.format(DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")), color = colors.onPrimaryContainer,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("星期${CalendarEngine.weekdays[day.date.dayOfWeek.value - 1]}  ·  农历${day.lunar}", color = colors.onPrimaryContainer, fontSize = 14.sp)
            val events = (listOf(day.solarTerm) + day.festivals).filter { it.isNotBlank() }.distinct()
            if (events.isNotEmpty()) Text(events.joinToString(" · "), color = colors.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
            day.holiday?.let {
                Text("${it.name} · ${if (it.isOffDay) "放假休息" else "调休上班"}", color = if (it.isOffDay) holidayColor() else workdayColor(), fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(color = colors.onPrimaryContainer.copy(alpha = .15f))
            Text(if (state.holidayYear != null) "${day.date.year} 年放假安排已缓存" else "${day.date.year} 年放假安排暂无缓存，休／班信息未知",
                color = colors.onPrimaryContainer, fontSize = 12.sp)
            // explain the November entry retry policy.
            // Previous copy: 每年 12 月起自动获取下一年，成功后不再重复下载。
            Text("每年 11 月 1 日起获取下一年；未成功时每次进入应用重试，成功后不再下载。", color = colors.onPrimaryContainer.copy(alpha = .75f), fontSize = 11.sp)
            state.holidayYear?.papers?.firstOrNull()?.let { source ->
                TextButton(onClick = {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source))) }
                    catch (exception: android.content.ActivityNotFoundException) {
                        Log.w("CalendarSource", "设备没有可打开公告的浏览器", exception)
                        Toast.makeText(context, "设备没有可用浏览器", Toast.LENGTH_SHORT).show()
                    }
                }, contentPadding = PaddingValues(0.dp)) { Text("查看国务院放假公告 ↗", fontSize = 12.sp) }
            }
            Text("假期数据由 holiday-cn 整理，依据国务院公告", color = colors.onPrimaryContainer.copy(alpha = .65f), fontSize = 10.sp)
        }
    }
}

@Composable
private fun MonthDialog(month: YearMonth, onDismiss: () -> Unit, onChoose: (YearMonth) -> Unit) {
    var year by rememberSaveable { mutableStateOf(month.year.toString()) }
    var number by rememberSaveable { mutableStateOf(month.monthValue.toString()) }
    val yearValue = year.toIntOrNull()
    val monthValue = number.toIntOrNull()
    val valid = yearValue != null && yearValue in 1901..2099 && monthValue != null && monthValue in 1..12
    AlertDialog(onDismissRequest = onDismiss, title = { Text("跳转年月") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(year, { year = it.take(4) }, label = { Text("年份（1901—2099）") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            OutlinedTextField(number, { number = it.take(2) }, label = { Text("月份（1—12）") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
        }
    }, confirmButton = { TextButton(enabled = valid, onClick = { onChoose(YearMonth.of(yearValue!!, monthValue!!)) }) { Text("跳转") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable private fun holidayColor() = if (isSystemInDarkTheme()) Color(0xFFFFB4A8) else Color(0xFFA23D32)
@Composable private fun workdayColor() = if (isSystemInDarkTheme()) Color(0xFFA2CDF0) else Color(0xFF2E6283)

// match the requested WeChat green across themes and widgets.
// Previous: if (isSystemInDarkTheme()) Color(0xFFB7E4BD) else Color(0xFF083D1B)
@Composable private fun festivalColor() = Color(0xFF07C160)
