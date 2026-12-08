package com.noop.neonsync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.noop.analytics.IntelligenceEngine
import com.noop.analytics.RegistryDayOwnerSource
import com.noop.analytics.oura.ScoringConfig
import com.noop.NoopApplication
import com.noop.data.BackupSettingsBridge
import com.noop.data.WhoopDatabase
import com.noop.findring.FindRingDatabase
import com.noop.findring.FindRingRecord
import com.noop.ui.ProfileStore
import java.util.concurrent.TimeUnit

/** Find my ring history <-> Neon rows. */
internal class FindRingLocationAdapter(private val db: FindRingDatabase) : LocationSource, LocationSink {
    override suspend fun rows(): List<List<Any?>> = db.dao().latest(HISTORY_READ_LIMIT).map {
        // Column order of SyncRegistry.FIND_RING_LOCATION: timestamp_ms, event_type, lat, lon, accuracy, fix time.
        listOf(it.timestampMs, it.eventType, it.latitude, it.longitude, it.accuracyM.toDouble(), it.fixTimeMs)
    }

    override suspend fun insert(rows: List<List<Any?>>): Int {
        val dao = db.dao()
        val have = dao.latest(HISTORY_READ_LIMIT).map { it.timestampMs to it.eventType }.toHashSet()
        var added = 0
        for (r in rows) {
            val ts = r[0] as? Long ?: continue
            val type = r[1] as? String ?: continue
            if ((ts to type) in have) continue
            dao.insertAndTrim(
                FindRingRecord(
                    timestampMs = ts,
                    latitude = r[2] as? Double ?: continue,
                    longitude = r[3] as? Double ?: continue,
                    accuracyM = (r[4] as? Double ?: 0.0).toFloat(),
                    fixTimeMs = r[5] as? Long ?: ts,
                    eventType = type,
                ),
            )
            added++
        }
        return added
    }

    private companion object { const val HISTORY_READ_LIMIT = 1_000 }
}

/** Runs one backup or restore under WorkManager. Status goes to [NeonSyncSettings]; failures never include server text. */
class NeonSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = NeonSyncSettings.from(applicationContext)
        val operation = if (inputData.getString(KEY_OP) == NeonSyncSettings.Operation.RESTORE.name)
            NeonSyncSettings.Operation.RESTORE else NeonSyncSettings.Operation.BACKUP
        val periodic = inputData.getBoolean(KEY_PERIODIC, false)

        if (operation == NeonSyncSettings.Operation.BACKUP && periodic && !settings.snapshot().enabled) {
            return Result.success()
        }
        val connection = settings.connection()
        if (connection == null) {
            settings.markFailed(NeonFailure(NeonFailureKind.BAD_CONFIG))
            return Result.failure()
        }

        settings.markStarted(operation)
        val whoop = WhoopDatabase.get(applicationContext)
        val local = NeonLocalStore(whoop)
        val remote = NeonSqlRemote(NeonHttpSql(connection))
        val options = settings.options()
        val listener = NeonProgressListener { table, rows -> settings.markProgress(table, rows) }
        val findRing = FindRingLocationAdapter(FindRingDatabase.get(applicationContext))

        val result = if (operation == NeonSyncSettings.Operation.BACKUP) {
            NeonBackupEngine(
                local = local,
                remote = remote,
                progress = NeonPrefsProgress.from(applicationContext, connection.namespace),
                options = options,
                scoringVersion = ScoringConfig.VERSION,
                settingsJson = { BackupSettingsBridge.snapshotJson(applicationContext) },
                locations = findRing,
                listener = listener,
            ).run()
        } else {
            NeonRestoreEngine(
                local = local,
                remote = remote,
                options = options,
                applySettings = { BackupSettingsBridge.apply(applicationContext, it) },
                locationSink = findRing,
                recompute = { recomputeScores(applicationContext) },
                listener = listener,
            ).run()
        }

        val failure = result.failure
        return when {
            failure == null -> {
                settings.markComplete(operation, System.currentTimeMillis(), result.skippedRawBlobs)
                Result.success()
            }
            failure.retryable && runAttemptCount < MAX_ATTEMPTS -> {
                settings.markRetrying(failure)
                Result.retry()
            }
            else -> {
                settings.markFailed(failure)
                Result.failure()
            }
        }
    }

    companion object {
        const val KEY_OP = "op"
        const val KEY_PERIODIC = "periodic"
        const val MAX_ATTEMPTS = 5

        /** Re-scores restored history with the CURRENT ScoringConfig, the same engine the app's own loop uses. */
        internal suspend fun recomputeScores(context: Context) {
            val app = context.applicationContext as NoopApplication
            val profile = ProfileStore.from(app)
            IntelligenceEngine.analyzeRecent(
                repo = app.repository,
                profile = profile.toUserProfile(),
                maxDays = RECOMPUTE_DAYS,
                importedDeviceId = app.activeDeviceId,
                maxHROverride = profile.hrMaxOverride.takeIf { it > 0 }?.toDouble(),
                ownerSource = RegistryDayOwnerSource(app.deviceRegistry),
            )
        }

        const val RECOMPUTE_DAYS = 120
    }
}

/** The only place that queues Neon work. Backup is opt-in; nothing is scheduled until the user turns it on. */
object NeonSyncScheduler {
    const val UNIQUE_DAILY = "neon-sync-daily"
    const val UNIQUE_MANUAL = "neon-sync-manual"
    private const val BACKOFF_SECONDS = 60L

    /** Daily, only while charging and on an unmetered network (Wi-Fi). */
    fun scheduleDaily(context: Context) {
        val request = PeriodicWorkRequestBuilder<NeonSyncWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(true)
                    .build(),
            )
            .setInputData(Data.Builder().putString(NeonSyncWorker.KEY_OP, "BACKUP").putBoolean(NeonSyncWorker.KEY_PERIODIC, true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_DAILY, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancelDaily(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_DAILY)
    }

    /** "Back up now": any connected network, no charging requirement. One manual run at a time. */
    fun backupNow(context: Context) = enqueueManual(context, NeonSyncSettings.Operation.BACKUP)

    fun restoreNow(context: Context) = enqueueManual(context, NeonSyncSettings.Operation.RESTORE)

    private fun enqueueManual(context: Context, operation: NeonSyncSettings.Operation) {
        val request = OneTimeWorkRequestBuilder<NeonSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(Data.Builder().putString(NeonSyncWorker.KEY_OP, operation.name).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_MANUAL, ExistingWorkPolicy.KEEP, request)
    }
}
