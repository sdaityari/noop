package com.noop.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.noop.NoopApplication
import com.noop.ouraviews.today.OuraTodayInputs
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.OuraTodayRowsReader
import com.noop.ouraviews.today.RingStatusUi
import com.noop.ouraviews.today.TodayRingKind
import com.noop.ui.ProfileStore
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** What the rings widget last scored. A null score draws an empty ring. */
data class RingsSnapshot(
    val sleep: Int? = null,
    val readiness: Int? = null,
    val activity: Int? = null,
    /** Newest stored heart-rate sample and its time (unix seconds), for when no live push is recent. */
    val storedHr: Int? = null,
    val storedHrTs: Long? = null,
    val batteryPct: Int? = null,
    val scoredAtMs: Long = 0L,
)

object RingsWidgetStore {
    private const val FILE = "noop_rings_widget"

    fun load(context: Context): RingsSnapshot {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        fun int(key: String) = p.getInt(key, -1).takeIf { it >= 0 }
        return RingsSnapshot(
            sleep = int("sleep"),
            readiness = int("readiness"),
            activity = int("activity"),
            storedHr = int("hr"),
            storedHrTs = p.getLong("hrTs", 0L).takeIf { it > 0L },
            batteryPct = int("battery"),
            scoredAtMs = p.getLong("scoredAt", 0L),
        )
    }

    fun save(context: Context, s: RingsSnapshot) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt("sleep", s.sleep ?: -1)
            .putInt("readiness", s.readiness ?: -1)
            .putInt("activity", s.activity ?: -1)
            .putInt("hr", s.storedHr ?: -1)
            .putLong("hrTs", s.storedHrTs ?: 0L)
            .putInt("battery", s.batteryPct ?: -1)
            .putLong("scoredAt", s.scoredAtMs)
            .apply()
    }
}

/** Scores the three rings off the home screen: a 15-minute periodic pass plus on-demand passes. */
object RingsWidgetRefresh {
    private const val PERIODIC = "noop.ringsWidgetRefresh"
    private const val ONCE = "noop.ringsWidgetRefreshNow"
    private const val STALE_MS = 5 * 60_000L

    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<RingsWidgetWorker>(15L, TimeUnit.MINUTES).build()
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    /** One pass now, unless one ran in the last five minutes. */
    fun refreshIfStale(context: Context) {
        if (System.currentTimeMillis() - RingsWidgetStore.load(context).scoredAtMs < STALE_MS) return
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                ONCE, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<RingsWidgetWorker>().build(),
            )
        }
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(PERIODIC) }
    }
}

/** Always succeeds: a failed read keeps the last rings, and the next pass tries again. */
class RingsWidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NoopApplication ?: return Result.success()
        val placed = runCatching {
            GlanceAppWidgetManager(app).getGlanceIds(RingsGlanceWidget::class.java).isNotEmpty()
        }.getOrNull()
        if (placed == false) {
            RingsWidgetRefresh.cancel(app)
            return Result.success()
        }
        runCatching {
            RingsWidgetStore.save(app, score(app))
            RingsGlanceWidget().updateAll(app)
        }
        return Result.success()
    }

    /** The same reads and mapper as the home screen, so the widget cannot show a different score. */
    private suspend fun score(app: NoopApplication): RingsSnapshot {
        val repo = app.repository
        val deviceId = app.sourceCoordinator.activeDeviceId.value ?: app.activeDeviceId
        val reader = OuraTodayRowsReader(
            repo, TimeZone.getDefault(), { ProfileStore.from(app).hrMax }, { System.currentTimeMillis() / 1000L },
        )
        val r = reader.load(deviceId)
        val state = OuraTodayMapper.build(
            OuraTodayInputs(
                nights = r.nights,
                latestNightHr = r.latestNightHr,
                latestNightMotion = r.latestNightMotion,
                priorResting = r.priorResting,
                skinTempByDay = r.skinTempByDay,
                dailyLoad = r.dailyLoad,
                activityToday = r.activityToday,
                strainToday = r.strainToday,
                utcOffsetSec = r.utcOffsetSec,
                nowSec = r.nowSec,
                dayKeyOf = reader.dayKeyOf,
                dateLabel = r.dateLabel,
                needsPairing = false,
                ring = RingStatusUi(),
                estimateStages = com.noop.ble.OuraCadencePrefs.read(app).estimatedHypnogram,
            ),
        )
        val hr = r.lastDataTs?.let { ts -> reader.readHr(deviceId, ts, ts).lastOrNull() }
        return RingsSnapshot(
            sleep = state.ring(TodayRingKind.SLEEP)?.value,
            readiness = state.ring(TodayRingKind.READINESS)?.value,
            activity = state.ring(TodayRingKind.ACTIVITY)?.value,
            storedHr = hr?.bpm,
            storedHrTs = hr?.ts,
            batteryPct = app.sourceCoordinator.ouraBatteryPct.value ?: r.bankedBattery?.soc?.toInt(),
            scoredAtMs = System.currentTimeMillis(),
        )
    }
}
