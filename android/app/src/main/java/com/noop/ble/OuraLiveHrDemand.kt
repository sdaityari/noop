package com.noop.ble

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager

/**
 * Tells the Oura source whether a screen currently needs live HR: counts started NOOP activities and
 * follows the display's on/off broadcasts. Deliberately dependency-free (plain `ActivityLifecycleCallbacks`
 * and a dynamic receiver) so this patch adds no Gradle artefact. The decision itself lives in the pure
 * [OuraLiveHrPolicy]; this class only supplies its inputs and calls [onChanged] on every transition.
 *
 * All callbacks arrive on the main thread, the same looper `OuraLiveSource` posts to.
 */
class OuraLiveHrDemand(
    context: Context,
    private val onChanged: (foregrounded: Boolean) -> Unit,
) {
    private val app = context.applicationContext
    private val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager

    @Volatile var foregroundActivities = 0
        private set
    @Volatile var screenOn: Boolean = power?.isInteractive ?: true
        private set
    /** When NOOP last stopped being on screen (last activity stopped, or the display went dark). */
    @Volatile var backgroundedAtMs: Long? = null
        private set

    private var registered = false

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            foregroundActivities += 1
            backgroundedAtMs = null
            onChanged(true)
        }

        override fun onActivityStopped(activity: Activity) {
            foregroundActivities = (foregroundActivities - 1).coerceAtLeast(0)
            if (foregroundActivities == 0) backgroundedAtMs = System.currentTimeMillis()
            onChanged(false)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    backgroundedAtMs = System.currentTimeMillis()
                    onChanged(false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    // The screen coming back only counts as demand if a NOOP activity is still started.
                    if (foregroundActivities > 0) backgroundedAtMs = null
                    onChanged(foregroundActivities > 0)
                }
            }
        }
    }

    /** Start observing. Idempotent. */
    fun register() {
        if (registered) return
        registered = true
        (app as? Application)?.registerActivityLifecycleCallbacks(lifecycle)
        runCatching {
            app.registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
            )
        }
        screenOn = power?.isInteractive ?: true
        // This may run AFTER an activity has already started (the source is created lazily), in which case
        // that onActivityStarted was missed. The process importance says whether a NOOP activity is on
        // screen right now; seed the count from it. The count self-corrects (it never goes below 0).
        if (foregroundActivities == 0 && screenOn && processIsForeground()) foregroundActivities = 1
        // Started in the background (process woken for BLE): there is no screen to serve, and the grace
        // clock is already expired. Starting it at "now" would hold live HR for one extra grace window.
        if (foregroundActivities == 0 && backgroundedAtMs == null) backgroundedAtMs = 0L
    }

    private fun processIsForeground(): Boolean = runCatching {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)

    /** Stop observing. Idempotent. */
    fun unregister() {
        if (!registered) return
        registered = false
        (app as? Application)?.unregisterActivityLifecycleCallbacks(lifecycle)
        runCatching { app.unregisterReceiver(screenReceiver) }
    }
}
