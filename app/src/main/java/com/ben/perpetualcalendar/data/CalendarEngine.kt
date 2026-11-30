package com.ben.perpetualcalendar.data

import com.nlf.calendar.Solar
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.runtime.Immutable

// date records and engine-built festival snapshots never mutate, allowing unchanged cells to skip recomposition.
@Immutable
data class HolidayDay(val date: LocalDate, val name: String, val isOffDay: Boolean)
@Immutable
data class DayInfo(
    val date: LocalDate,
    val lunar: String,
    val shortLunar: String,
    val solarTerm: String,
    val festivals: List<String>,
    val holiday: HolidayDay? = null,
) {
    // festivals are ordered traditional first, so overlaps keep their cultural label.
    // Previous: val label: String get() = solarTerm.ifBlank { festivals.firstOrNull() ?: shortLunar }
    val label: String get() = festivals.firstOrNull() ?: solarTerm.ifBlank { shortLunar }
}

// one date-only engine keeps the app and widgets consistent across device time zones.
object CalendarEngine {
    val firstDate: LocalDate = LocalDate.of(1901, 1, 1)
    val lastDate: LocalDate = LocalDate.of(2099, 12, 31)
    val firstMonth: YearMonth = YearMonth.from(firstDate)
    val lastMonth: YearMonth = YearMonth.from(lastDate)
    val weekdays = listOf("一", "二", "三", "四", "五", "六", "日")
    private val solarFestivals = mapOf(
        "1-1" to "元旦", "2-14" to "情人节", "3-8" to "妇女节", "5-1" to "劳动节",
        "6-1" to "儿童节", "10-1" to "国庆节", "12-25" to "圣诞节",
        "3-12" to "植树节", "4-1" to "愚人节", "5-4" to "青年节", "5-12" to "护士节",
        "7-1" to "建党节", "8-1" to "建军节", "9-10" to "教师节",
        "10-24" to "程序员节", "11-11" to "光棍节",
    )
    private val lunarFestivals = mapOf(
        "1-1" to "春节", "1-15" to "元宵节", "5-5" to "端午节", "7-7" to "七夕",
        "8-15" to "中秋节", "9-9" to "重阳节", "12-8" to "腊八节", "12-23" to "小年",
    )

    fun clamp(date: LocalDate): LocalDate = date.coerceIn(firstDate, lastDate)
    fun clamp(month: YearMonth): YearMonth = month.coerceIn(firstMonth, lastMonth)

    fun grid(month: YearMonth): List<LocalDate> {
        require(month in firstMonth..lastMonth)
        val start = month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())
        return List(42) { start.plusDays(it.toLong()) }
    }

    fun day(date: LocalDate, holiday: HolidayDay? = null): DayInfo {
        require(date in firstDate..lastDate)
        val lunar = Solar.fromYmd(date.year, date.monthValue, date.dayOfMonth).lunar
        val festivals = buildList {
            // move solar festivals after traditional ones; details retain every event.
            // Previous: solarFestivals["${date.monthValue}-${date.dayOfMonth}"]?.let(::add)
            // Leap months repeat lunar dates, but traditional festivals are only observed in the regular month.
            if (lunar.month > 0) lunarFestivals["${lunar.month}-${lunar.day}"]?.let(::add)
            val tomorrow = date.plusDays(1)
            val nextLunar = Solar.fromYmd(tomorrow.year, tomorrow.monthValue, tomorrow.dayOfMonth).lunar
            if (lunar.month == 12 && nextLunar.month == 1 && nextLunar.day == 1) add("除夕")
            if (lunar.jieQi == "清明") add("清明节")
            solarFestivals["${date.monthValue}-${date.dayOfMonth}"]?.let(::add)
            if (date.dayOfWeek.value == 7) {
                if (date.monthValue == 5 && date.dayOfMonth in 8..14) add("母亲节")
                if (date.monthValue == 6 && date.dayOfMonth in 15..21) add("父亲节")
            }
        }.distinct()
        return DayInfo(
            date, "${lunar.yearInChinese}年 ${lunar.monthInChinese}月${lunar.dayInChinese}",
            if (lunar.day == 1) "${lunar.monthInChinese}月" else lunar.dayInChinese,
            lunar.jieQi.orEmpty(), festivals, holiday,
        )
    }
}
