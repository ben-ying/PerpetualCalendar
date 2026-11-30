package com.ben.perpetualcalendar.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ben.perpetualcalendar.CalendarApplication
import com.ben.perpetualcalendar.data.CalendarEngine
import com.ben.perpetualcalendar.data.DayInfo
import com.ben.perpetualcalendar.holiday.HolidayYear
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth

data class CalendarState(
    val month: YearMonth = YearMonth.from(CalendarEngine.clamp(LocalDate.now())),
    val selected: LocalDate = CalendarEngine.clamp(LocalDate.now()),
    val today: LocalDate = LocalDate.now(),
    val days: List<Pair<LocalDate, DayInfo?>> = emptyList(),
    val detail: DayInfo? = null,
    val holidayYear: HolidayYear? = null,
    val loading: Boolean = true,
)

// cache IO and lunar calculations run off the UI thread; cancellation prevents stale month results from replacing a newer selection.
class CalendarViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as CalendarApplication).holidays
    private val mutableState = MutableStateFlow(CalendarState())
    val state = mutableState.asStateFlow()
    private var loading: Job? = null
    // bound month caching and serialize duplicate page requests; invalidate on external refresh.
    private val monthLock = Mutex()
    private val months = object : LinkedHashMap<YearMonth, List<Pair<LocalDate, DayInfo?>>>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<YearMonth, List<Pair<LocalDate, DayInfo?>>>?) = size > 7
    }
    init { refresh() }

    fun select(date: LocalDate) {
        if (date !in CalendarEngine.firstDate..CalendarEngine.lastDate) return
        mutableState.value = mutableState.value.copy(month = YearMonth.from(date), selected = date, loading = true)
        // Previous: refresh() -- navigation does not invalidate already computed months.
        refresh(invalidate = false)
    }

    fun moveMonth(amount: Long) {
        val month = mutableState.value.month.plusMonths(amount)
        if (month !in CalendarEngine.firstMonth..CalendarEngine.lastMonth) return
        select(month.atDay(1))
    }

    fun today() = select(CalendarEngine.clamp(LocalDate.now()))

    // adjacent pager pages preload without blocking gestures or changing the selected day.
    /* reuse computed months during paging instead of recalculating every visit
    suspend fun loadMonth(month: YearMonth): List<Pair<LocalDate, DayInfo?>> = withContext(Dispatchers.IO) {
        val dates = CalendarEngine.grid(month)
        val years = dates.map { it.year }.distinct().associateWith { repository.load(it) }
        dates.map { date -> date to if (date in CalendarEngine.firstDate..CalendarEngine.lastDate)
            CalendarEngine.day(date, years[date.year]?.days?.get(date)) else null }
    }

    */
    suspend fun loadMonth(month: YearMonth): List<Pair<LocalDate, DayInfo?>> = withContext(Dispatchers.IO) {
        monthLock.withLock {
            months[month] ?: run {
                val dates = CalendarEngine.grid(month)
                val years = dates.map { it.year }.distinct().associateWith { repository.load(it) }
                dates.map { date -> date to if (date in CalendarEngine.firstDate..CalendarEngine.lastDate)
                    CalendarEngine.day(date, years[date.year]?.days?.get(date)) else null
                }.also { months[month] = it }
            }
        }
    }


    // Previous: fun refresh() -- external events alone invalidate computed holiday labels.
    fun refresh(invalidate: Boolean = true) {
        loading?.cancel()
        val requested = mutableState.value
        loading = viewModelScope.launch {
            if (invalidate) monthLock.withLock { months.clear() }
            val days = loadMonth(requested.month)
            val updated = withContext(Dispatchers.IO) {
                val dates = CalendarEngine.grid(requested.month)
                val years = (dates.map { it.year } + requested.selected.year).distinct()
                    .associateWith { repository.load(it) }
                requested.copy(
                    today = LocalDate.now(), loading = false,
                    /* use the pager's same cached grid.
                    days = dates.map { date ->
                        date to if (date in CalendarEngine.firstDate..CalendarEngine.lastDate)
                            CalendarEngine.day(date, years[date.year]?.days?.get(date)) else null
                    },
                    */
                    days = days,
                    detail = CalendarEngine.day(requested.selected, years[requested.selected.year]?.days?.get(requested.selected)),
                    holidayYear = years[requested.selected.year],
                )
            }
            mutableState.value = updated
            // warm neighboring data independently from UI composition; the pager can prefetch only the views it needs.
            listOf(requested.month.minusMonths(1), requested.month.plusMonths(1))
                .filter { it in CalendarEngine.firstMonth..CalendarEngine.lastMonth }
                .forEach { loadMonth(it) }
        }
    }
}
