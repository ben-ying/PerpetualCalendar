package com.ben.perpetualcalendar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.ben.perpetualcalendar.holiday.HolidayJobService
import com.ben.perpetualcalendar.ui.CalendarScreen
import com.ben.perpetualcalendar.ui.CalendarTheme
import com.ben.perpetualcalendar.ui.CalendarViewModel
import java.time.LocalDate

// widget navigation and visible-screen refresh share one ViewModel; receiver lifetime is bounded by onStart/onStop.
class MainActivity : ComponentActivity() {
    private val model: CalendarViewModel by viewModels()
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { model.refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) navigate(intent)
        setContent { CalendarTheme { CalendarScreen(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigate(intent)
    }

    private fun navigate(intent: Intent) {
        val value = intent.getStringExtra(EXTRA_DATE) ?: return
        try {
            model.select(LocalDate.parse(value))
        } catch (exception: java.time.format.DateTimeParseException) {
            Log.w("CalendarNavigation", "忽略无效的日期跳转", exception)
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(HolidayJobService.ACTION_CHANGED).apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, changes, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        model.refresh()
        // returning from background counts as a new attempt, even on the same day.
        // Previous trigger: HolidayJobs.request(this)
        (application as CalendarApplication).syncOnAppEntry()
    }

    override fun onStop() {
        unregisterReceiver(changes)
        super.onStop()
    }

    companion object { const val EXTRA_DATE = "date" }
}
