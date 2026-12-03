package se.rob.glastangent

import android.content.Context
import java.io.File

/** Small crash log shown in Glastangent's settings so problems can be sent back. */
object Crash {
    private fun f(c: Context) = File(c.filesDir, "crash.txt")
    fun log(c: Context, where: String, t: Throwable) {
        try { f(c).writeText("$where: ${android.util.Log.getStackTraceString(t).take(3000)}") } catch (_: Exception) { }
    }
    fun read(c: Context): String? = f(c).takeIf { it.exists() }?.readText()
    fun clear(c: Context) { f(c).delete() }
    fun install(c: Context) {
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, prev))
    }
    private class Handler(val c: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) { log(c, "krasch", e); prev?.uncaughtException(t, e) }
    }
}
