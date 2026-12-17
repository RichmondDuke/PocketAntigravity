package com.agyclient.app

import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists any fatal uncaught JVM/Android exception synchronously before process termination so
 * remote phones without USB ADB can inspect and copy the exact crash stacktrace on next launch.
 */
object CrashReporter {
    private const val PREFS_NAME = "agy_crash_report"
    private const val KEY_TRACE = "last_crash_trace"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appContext = context.applicationContext
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val sw = StringWriter()
                    val pw = PrintWriter(sw)
                    throwable.printStackTrace(pw)
                    pw.flush()
                    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                    val report = buildString {
                        appendLine("Time: $ts")
                        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
                        appendLine("Thread: ${thread.name}")
                        appendLine(sw.toString())
                    }
                    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_TRACE, report.take(8_000))
                        .commit()
                }
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                }
            }
            installed = true
        }
    }

    fun readLastCrash(context: Context): String? =
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TRACE, null)
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

    fun clearLastCrash(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_TRACE)
                .apply()
        }
    }
}
