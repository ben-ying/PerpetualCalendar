package com.ben.perpetualcalendar

import android.app.Application
import com.ben.perpetualcalendar.holiday.HolidayRepository
import com.ben.perpetualcalendar.holiday.HolidayJobs
import android.util.Log
import java.time.LocalDate
import java.util.concurrent.Executors

// application-scoped ownership shares the synchronization lock without retaining an Activity.
class CalendarApplication : Application() {
    val holidays by lazy { HolidayRepository(this) }
    // queue every entry outside JobScheduler coalescing; Application ownership survives Activity stops without retaining a screen.
    private val entryExecutor = Executors.newSingleThreadExecutor()

    fun syncOnAppEntry() {
        val today = LocalDate.now()
        entryExecutor.execute {
            try {
                if (holidays.synchronizer.sync(today, appEntry = true)) HolidayJobs.publishChanges(this)
            } catch (exception: Exception) {
                Log.w("HolidayJobs", "进入应用时同步假期失败", exception)
            }
        }
    }
    override fun onCreate() {
        super.onCreate()
        HolidayJobs.schedule(this)
    }
}
