package com.example.musicvisualizer.motion

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Crash log: if the app ever crashes, the error is saved to a file before Android closes the app, and the
 * Motion lab shows it on the next start, so the user can copy it into a report ("Feature > Operation: problem").
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            write(app, e, thread.name)
            previous?.uncaughtException(thread, e)
        }
    }

    /** Saves an error's text so the app can show it (crashes, and caught failures such as a failed export). */
    fun write(context: Context, e: Throwable, where: String = Thread.currentThread().name) {
        try {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            file(context.applicationContext).writeText("Thread: $where\n$sw")
        } catch (_: Throwable) {}
    }

    /** The last crash's text (first lines), or null. */
    fun read(context: Context): String? = file(context).takeIf { it.exists() }?.readText()?.lines()?.take(14)?.joinToString("\n")

    fun clear(context: Context) { file(context).delete() }
}
