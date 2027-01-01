package com.photoalbumstudio

import android.app.Application
import android.content.Context
import android.widget.Toast
import java.lang.Thread.UncaughtExceptionHandler

class PhotoAlbumApplication : Application(), Thread.UncaughtExceptionHandler {

    private var defaultHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate() {
        super.onCreate()
        AlbumStore.init(this)
        defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        val msg = throwable.message ?: "Unknown crash"
        // Save crash info to a file in cache for later inspection.
        try {
            val log = "CRASH at ${java.lang.System.currentTimeMillis()}\n$msg\n${throwable.stackTrace.joinToString("\n") { it.toString() }}\n"
            val f = java.io.File(cacheDir, "last_crash.txt")
            f.writeText(log)
        } catch (_: Exception) {}
        defaultHandler?.uncaughtException(thread, throwable)
    }

    companion object {
        fun readLastCrash(context: Context): String? {
            val f = java.io.File(context.cacheDir, "last_crash.txt")
            return if (f.exists()) f.readText() else null
        }
    }
}
