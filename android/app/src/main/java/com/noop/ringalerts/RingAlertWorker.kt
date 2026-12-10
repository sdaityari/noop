package com.noop.ringalerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.noop.NoopApplication
import com.noop.data.DeviceBrandCatalog
import com.noop.data.WhoopRepository
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * The periodic wake behind the ring alerts that read stored data: low battery, no sync, no overnight data.
 * Same shape as `StaleBatteryWorker`: it does not depend on the BLE link, because the cases it exists for
 * are a ring that stopped talking. The out-of-range alert needs the live link and is handled by
 * [RingRangeWatcher], which this worker also (re)starts so it survives process death.
 *
 * Does nothing unless the active device is an Oura ring, and nothing for a toggle that is off.
 */
class RingAlertWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        runCatching {
            val app = applicationContext as NoopApplication
            RingRangeWatcher.sync(applicationContext)
            // The SUSPEND registry accessor, never `app.activeDeviceId` (it resolves through runBlocking).
            val deviceId = app.deviceRegistry.activeDeviceId() ?: return@runCatching
            if (!DeviceBrandCatalog.isOura(deviceId)) return@runCatching
            RingAlertRunner.run(
                context = applicationContext,
                repo = app.repository,
                deviceId = deviceId,
                nowSec = System.currentTimeMillis() / 1000L,
                zone = TimeZone.getDefault(),
            )
        }
        // Never Result.retry(): the next period covers a missed wake and the persisted gates stop repeats.
        return Result.success()
    }

    companion object {
        private const val WORK = "noop.ringAlerts"

        /** The alerts are about hours of silence or a morning check, so a half hour is ample. */
        const val INTERVAL_MINUTES = 30L

        /** KEEP, not REPLACE: replacing on every launch would restart the period for anyone who opens the app often. */
        fun ensureScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<RingAlertWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES).build()
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
            }
        }
    }
}

/** Reads what the alerts need from the repository, asks [RingAlertPolicy], posts, and persists the gates. */
internal object RingAlertRunner {

    suspend fun run(
        context: Context,
        repo: WhoopRepository,
        deviceId: String,
        nowSec: Long,
        zone: TimeZone,
    ) {
        val wantLow = RingAlertPrefs.lowBattery(context)
        val wantSync = RingAlertPrefs.noSync(context)
        val wantWorn = RingAlertPrefs.notWorn(context)
        if (!wantLow && !wantSync && !wantWorn) return

        val battery = repo.latestBattery(deviceId)
        val lastData = RingAlertPolicy.lastDataTs(battery?.ts, repo.latestHrSampleTs(deviceId), nowSec)

        if (wantLow) {
            val pct = battery?.soc?.roundToInt()
            val wasAlerted = RingAlertPrefs.lowAlerted(context)
            val d = RingAlertPolicy.lowBattery(pct = pct, charging = battery?.charging, lowAlerted = wasAlerted)
            if (d.newLowAlerted != wasAlerted) RingAlertPrefs.setLowAlerted(context, d.newLowAlerted)
            if (d.fire && battery != null && pct != null) {
                RingAlertNotifier.lowBattery(
                    context,
                    pct = pct,
                    ageSeconds = (nowSec - battery.ts).coerceAtLeast(0L),
                )
            }
        }

        if (wantSync) {
            val d = RingAlertPolicy.noSync(lastData, nowSec, RingAlertPrefs.noSyncFor(context))
            if (d.fire && lastData != null) {
                RingAlertPrefs.setNoSyncFor(context, lastData)
                RingAlertNotifier.noSync(context, d.ageSeconds)
            }
        }

        if (wantWorn) {
            val window = RingAlertPolicy.overnightWindow(nowSec, zone) ?: return
            // Only look at the data once the cheap timing and "heard from since" gates could pass.
            if (lastData == null || lastData < window.endTs) return
            val sessions = repo.sleepSessionsForDevice(deviceId, window.startTs, nowSec, limit = 10)
            val hasSession = sessions.any { it.endTs > window.startTs && it.startTs < window.endTs }
            val hr = repo.hrSamplesForDevice(
                deviceId, window.startTs, window.endTs, limit = RingAlertConfig.MIN_OVERNIGHT_HR_SAMPLES,
            ).size
            val fire = RingAlertPolicy.notWorn(
                window, nowSec, lastData, hasSession, hr, RingAlertPrefs.notWornDay(context),
            )
            if (fire) {
                RingAlertPrefs.setNotWornDay(context, window.dayKey)
                RingAlertNotifier.notWorn(context)
            }
        }
    }
}
