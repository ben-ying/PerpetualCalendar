package com.ben.perpetualcalendar.holiday

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.ben.perpetualcalendar.CalendarApplication
import com.ben.perpetualcalendar.widget.WidgetRenderer
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

// persisted, network-constrained jobs require no exact-alarm permission and let Android defer work for battery health.
object HolidayJobs {
    private const val DAILY = 1201
    private const val NOW = 1202
    // foreground and scheduled workers publish the same cache change; caller must be off the main thread.
    fun publishChanges(context: Context) {
        WidgetRenderer.updateAll(context)
        context.sendBroadcast(android.content.Intent(HolidayJobService.ACTION_CHANGED).setPackage(context.packageName))
    }
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val service = ComponentName(context, HolidayJobService::class.java)
        if (scheduler.getPendingJob(DAILY) == null) {
            val result = scheduler.schedule(JobInfo.Builder(DAILY, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true).setPeriodic(24 * 60 * 60 * 1000L).build())
            if (result == JobScheduler.RESULT_FAILURE) Log.w("HolidayJobs", "每日假期任务未能注册")
        }
    }

    fun request(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(NOW) == null) {
            val result = scheduler.schedule(JobInfo.Builder(NOW, ComponentName(context, HolidayJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
            if (result == JobScheduler.RESULT_FAILURE) Log.w("HolidayJobs", "即时假期任务未能注册")
        }
    }
}

class HolidayJobService : JobService() {
    private val executor = Executors.newFixedThreadPool(2)
    private val running = ConcurrentHashMap<Int, Future<*>>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = executor.submit {
            try {
                val app = application as CalendarApplication
                if (app.holidays.synchronizer.sync(LocalDate.now())) {
                    // share notifications with App-entry sync.
                    // Previous publication: WidgetRenderer.updateAll(this)
                    // sendBroadcast(android.content.Intent(ACTION_CHANGED).setPackage(packageName))
                    HolidayJobs.publishChanges(this)
                }
            } catch (exception: Exception) {
                Log.w("HolidayJobs", "后台假期任务失败", exception)
            } finally {
                if (!Thread.currentThread().isInterrupted) jobFinished(params, false)
                running.remove(params.jobId)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel(true)
        return true
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object { const val ACTION_CHANGED = "com.ben.perpetualcalendar.HOLIDAYS_CHANGED" }
}
