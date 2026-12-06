package com.menglimi.xingyuan

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.CopyOnWriteArraySet

class CompanionApplication : Application(), Application.ActivityLifecycleCallbacks {
    private val foregroundListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()
    private val foregroundState = AppForegroundState(::notifyForegroundChanged)

    val isInForeground: Boolean
        get() = foregroundState.isForeground

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        registerActivityLifecycleCallbacks(this)
    }

    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                openFileOutput("last_uncaught_error.txt", MODE_PRIVATE).bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write("thread=${thread.name}\n")
                    writer.write(trace.take(24_000))
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun addForegroundListener(listener: (Boolean) -> Unit) {
        foregroundListeners.add(listener)
    }

    fun removeForegroundListener(listener: (Boolean) -> Unit) {
        foregroundListeners.remove(listener)
    }

    private fun notifyForegroundChanged(isForeground: Boolean) {
        foregroundListeners.forEach { listener -> listener(isForeground) }
    }

    override fun onActivityStarted(activity: Activity) {
        foregroundState.onActivityStarted()
    }

    override fun onActivityStopped(activity: Activity) {
        foregroundState.onActivityStopped(activity.isChangingConfigurations)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
