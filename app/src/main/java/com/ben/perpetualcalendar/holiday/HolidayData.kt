package com.ben.perpetualcalendar.holiday

import com.ben.perpetualcalendar.data.HolidayDay
import org.json.JSONObject
import java.net.URI
import java.time.LocalDate

data class HolidayYear(val year: Int, val papers: List<String>, val days: Map<LocalDate, HolidayDay>)

// reject empty, mismatched or malformed responses before a year can become permanently cached.
object HolidayParser {
    fun parse(expectedYear: Int, raw: String): HolidayYear {
        require(raw.length <= 512_000) { "假期数据过大" }
        val root = JSONObject(raw)
        require(root.get("year") is Number && root.getDouble("year") == expectedYear.toDouble()) { "假期年份不匹配" }
        val references = root.getJSONArray("papers")
        require(references.length() > 0) { "缺少国务院公告来源" }
        val papers = List(references.length()) { index ->
            references.getString(index).also {
                val uri = URI(it)
                require(uri.scheme == "https" && uri.host in setOf("www.gov.cn", "gov.cn")) { "公告来源无效" }
            }
        }
        val entries = root.getJSONArray("days")
        require(entries.length() in 1..366) { "假期列表为空或过大" }
        val days = linkedMapOf<LocalDate, HolidayDay>()
        repeat(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            val date = LocalDate.parse(item.getString("date"))
            val name = item.getString("name")
            require(date.year == expectedYear && name.isNotBlank() && name.length <= 40) { "假期条目无效" }
            require(item.get("isOffDay") is Boolean) { "休息日标记无效" }
            require(date !in days) { "假期日期重复" }
            days[date] = HolidayDay(date, name, item.getBoolean("isOffDay"))
        }
        return HolidayYear(expectedYear, papers, days)
    }
}

interface HolidayStore {
    fun load(year: Int): HolidayYear?
    fun lastAttempt(year: Int): LocalDate?
    fun markAttempt(year: Int, date: LocalDate)
    fun save(year: Int, raw: String)
}

object HolidaySyncPolicy {
    // eligibility follows local November 1, independently of the browsed month.
    fun targetYears(today: LocalDate): List<Int> = buildList {
        if (today.year in 1901..2099) add(today.year)
        // Previous December gate: if (today.monthValue == 12 && today.year + 1 in 1901..2099) add(today.year + 1)
        if (today.monthValue >= 11 && today.year + 1 in 1901..2099) add(today.year + 1)
    }
}

// serialize cache-check/download/save so overlapping foreground and background triggers cannot download the same year twice.
class HolidaySynchronizer(
    private val store: HolidayStore,
    private val fetch: (Int) -> String,
    private val reportFailure: (Int, Exception) -> Unit,
) {
    @Synchronized
    // each App entry may retry missing next-year data; background triggers keep their daily limit.
    // Previous signature: fun sync(today: LocalDate): Boolean
    fun sync(today: LocalDate, appEntry: Boolean = false): Boolean {
        var changed = false
        for (year in HolidaySyncPolicy.targetYears(today)) {
            if (Thread.currentThread().isInterrupted) break
            // Previous call: changed = syncYear(year, today) || changed
            changed = syncYear(year, today, retryMissing = appEntry && year == today.year + 1) || changed
        }
        return changed
    }

    // Previous signature: private fun syncYear(year: Int, today: LocalDate): Boolean
    private fun syncYear(year: Int, today: LocalDate, retryMissing: Boolean): Boolean {
        return try {
            // successful cache always wins; only foreground next-year retries bypass attempt dates.
            // Previous check: if (store.load(year) != null || store.lastAttempt(year) == today) return false
            if (store.load(year) != null || (!retryMissing && store.lastAttempt(year) == today)) return false
            // Persist before HTTP so background/widget triggers remain limited even after an App-entry failure.
            store.markAttempt(year, today)
            val raw = fetch(year)
            HolidayParser.parse(year, raw)
            if (Thread.currentThread().isInterrupted) return false
            store.save(year, raw)
            true
        } catch (exception: Exception) {
            reportFailure(year, exception)
            false
        }
    }
}
