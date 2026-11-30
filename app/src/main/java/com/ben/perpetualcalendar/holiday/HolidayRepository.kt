package com.ben.perpetualcalendar.holiday

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

// private atomic files survive restarts without treating a partial download as a completed year; call only on a worker thread.
class HolidayRepository(context: Context) : HolidayStore {
    private val appContext = context.applicationContext
    // getFilesDir may create directories, so resolve it lazily on the first worker-thread cache operation.
    private val directory by lazy { File(appContext.filesDir, "holidays") }
    val synchronizer = HolidaySynchronizer(this, ::download) { year, error ->
        Log.w("HolidaySync", "$year 年假期获取失败，将在后续日期重试", error)
    }

    @Synchronized
    override fun load(year: Int): HolidayYear? {
        val file = AtomicFile(File(directory, "$year.json"))
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return try {
            HolidayParser.parse(year, file.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() })
        } catch (exception: Exception) {
            Log.w("HolidayCache", "$year 年缓存损坏，允许重新获取", exception)
            null
        }
    }

    @Synchronized
    override fun lastAttempt(year: Int): LocalDate? {
        val file = AtomicFile(File(directory, "$year.attempt"))
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return try {
            LocalDate.parse(file.openRead().bufferedReader().use { it.readText() })
        } catch (exception: Exception) {
            Log.w("HolidayCache", "忽略损坏的重试日期", exception)
            null
        }
    }

    @Synchronized
    override fun markAttempt(year: Int, date: LocalDate) = write("$year.attempt", date.toString())

    @Synchronized
    override fun save(year: Int, raw: String) {
        HolidayParser.parse(year, raw)
        write("$year.json", raw)
    }

    private fun write(name: String, value: String) {
        check(directory.isDirectory || directory.mkdirs()) { "无法创建假期缓存目录" }
        val file = AtomicFile(File(directory, name))
        val stream = file.startWrite()
        try {
            stream.write(value.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (exception: Exception) {
            file.failWrite(stream)
            throw exception
        }
    }

    private fun download(year: Int): String {
        val connection = URL("https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json")
            .openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            // Bound the response even when the server omits or misstates Content-Length.
            connection.inputStream.use { input ->
                java.io.ByteArrayOutputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var count = input.read(buffer)
                    while (count != -1) {
                        if (output.size() + count > 512_000) throw IOException("假期响应超过大小限制")
                        output.write(buffer, 0, count)
                        count = input.read(buffer)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
