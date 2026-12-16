package io.github.explorew.firetvhome.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** In-memory event log shown on the settings page, plus a persisted last-crash report. */
object Diagnostics {
    private const val MAX_EVENTS = 30
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events

    fun log(message: String) {
        val line = "${synchronized(timeFormat) { timeFormat.format(Date()) }}  $message"
        while (true) {
            val current = _events.value
            if (_events.compareAndSet(current, (listOf(line) + current).take(MAX_EVENTS))) return
        }
    }

    fun installCrashHandler(context: Context) {
        val file = crashFile(context)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { Prefs(context).lastCrashAt = System.currentTimeMillis() }
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                file.writeText("${Date()}  thread=${thread.name}\n$trace")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun lastCrash(context: Context): String? =
        runCatching { crashFile(context).takeIf { it.exists() }?.readText()?.take(4000) }.getOrNull()

    fun clearCrash(context: Context) {
        runCatching { crashFile(context).delete() }
    }

    private fun crashFile(context: Context) = File(context.filesDir, "last_crash.txt")
}
