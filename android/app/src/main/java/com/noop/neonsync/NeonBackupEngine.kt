package com.noop.neonsync

import java.time.Instant
import java.time.ZoneId

/** Source of the Find my ring history (its own database). Rows are in [SyncRegistry.FIND_RING_LOCATION] column order. */
interface LocationSource {
    suspend fun rows(): List<List<Any?>>
}

/** Sink for restored Find my ring rows. Returns rows added. */
interface LocationSink {
    suspend fun insert(rows: List<List<Any?>>): Int
}

class NeonSyncOptions(
    val includeLocation: Boolean = false,
    val includeRaw: Boolean = false,
)

data class NeonRunResult(
    val rowsSent: Long = 0,
    val rowsRestored: Long = 0,
    val skippedRawBlobs: Int = 0,
    val failure: NeonFailure? = null,
) {
    val ok: Boolean get() = failure == null
}

/** Progress callback: the table being worked on and rows moved so far. */
fun interface NeonProgressListener {
    fun onProgress(table: String, rowsSoFar: Long)
}

/**
 * Uploads NOOP's data to Neon. Every table is an idempotent UPSERT by primary key, and a cursor moves
 * ONLY after its batch was stored, so any interruption simply repeats the last batch.
 *
 * What is sent, per [SyncKind]: heart rate as a one-minute average by insertion order; skin-temperature
 * and SpO2 candidate samples by insertion order; mutable tables (sleep, scores, workouts, journal) in
 * full once and then re-sent for a rolling [WINDOW_DAYS]-day window; small tables whole. Deleting
 * something on the phone never deletes it in Neon: this is a backup, not a mirror.
 */
class NeonBackupEngine(
    private val local: NeonLocalStore,
    private val remote: NeonRemote,
    private val progress: NeonProgress,
    private val options: NeonSyncOptions,
    private val scoringVersion: String,
    private val settingsJson: () -> String?,
    private val locations: LocationSource? = null,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val listener: NeonProgressListener = NeonProgressListener { _, _ -> },
) {
    private var sent = 0L
    private var skipped = 0

    suspend fun run(): NeonRunResult {
        sent = 0
        skipped = 0
        return try {
            remote.ensureSchema()
            if (progress.scoringVersion() != scoringVersion) {
                // The scores are re-computed under a new ScoringConfig: re-send them in full so Neon
                // holds the current values and the version column says which version was current.
                progress.setBaselineDone(SyncRegistry.DAILY_METRIC.remote, false)
                progress.setBaselineDone(SyncRegistry.METRIC_SERIES.remote, false)
            }
            sendWhole(SyncRegistry.DEVICE)
            for (table in SyncRegistry.APPENDED) sendAppended(table)
            for (table in SyncRegistry.WINDOWED) sendWindowed(table)
            sendSettings()
            if (options.includeLocation) sendLocation()
            if (options.includeRaw) sendRaw()
            progress.setScoringVersion(scoringVersion)
            NeonRunResult(rowsSent = sent, skippedRawBlobs = skipped)
        } catch (e: NeonException) {
            NeonRunResult(rowsSent = sent, skippedRawBlobs = skipped, failure = e.failure)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            NeonRunResult(rowsSent = sent, skippedRawBlobs = skipped, failure = NeonFailure(NeonFailureKind.LOCAL_ERROR))
        }
    }

    // ---- row preparation -------------------------------------------------------------------------

    /** Returns [rows] with location-sensitive cells nulled unless the user opted in, and the scoring version appended. */
    private fun prepare(table: SyncTable, rows: List<List<Any?>>): List<List<Any?>> {
        val localCount = table.localColumns.size
        val hideIndexes = if (options.includeLocation) emptyList() else
            table.localColumns.mapIndexedNotNull { i, c -> if (c.locationSensitive) i else null }
        val addVersion = table.columns.any { it.remote == SyncRegistry.SCORING_VERSION_COLUMN }
        if (hideIndexes.isEmpty() && !addVersion) return rows
        return rows.map { row ->
            val out = ArrayList<Any?>(row.take(localCount))
            for (i in hideIndexes) out[i] = null
            if (addVersion) out.add(scoringVersion)
            out
        }
    }

    private suspend fun upload(table: SyncTable, rows: List<List<Any?>>) {
        if (rows.isEmpty()) return
        remote.upsert(table, prepare(table, rows))
        sent += rows.size
        listener.onProgress(table.remote, sent)
    }

    // ---- per kind --------------------------------------------------------------------------------

    private suspend fun sendWhole(table: SyncTable) {
        var offset = 0
        while (true) {
            val rows = local.readWindowPage(table, null, offset, PAGE)
            if (rows.isEmpty()) break
            upload(table, rows)
            offset += rows.size
            if (rows.size < PAGE) break
        }
    }

    private suspend fun sendAppended(table: SyncTable) {
        for (deviceId in local.deviceIds(table)) {
            var cursor = progress.cursor(table.remote, deviceId)
            // A cursor is trusted only if the row it points at is still the row it was saved for. After a
            // restore, prune or VACUUM it may not be, and then the safe move is to start that device over.
            if (cursor != null && local.keyTsAt(table, deviceId, cursor.rowId) != cursor.keyTs) {
                progress.clearCursor(table.remote, deviceId)
                cursor = null
            }
            var after = cursor?.rowId ?: 0L
            while (true) {
                val next: NeonLocalStore.AppendPage? = if (table.kind == SyncKind.MINUTE_AVG) {
                    local.readMinutePage(deviceId, after, HR_SOURCE_PAGE)
                } else {
                    local.readAppendPage(table, deviceId, after, PAGE)
                }
                val page = next ?: break
                upload(table, page.rows)
                progress.saveCursor(table.remote, deviceId, NeonProgress.Cursor(page.lastRowId, page.lastKeyTs))
                after = page.lastRowId
            }
        }
    }

    private suspend fun sendWindowed(table: SyncTable) {
        val full = !progress.baselineDone(table.remote)
        val from: Any? = if (full) null else windowStart(table)
        var offset = 0
        while (true) {
            val rows = local.readWindowPage(table, from, offset, PAGE)
            if (rows.isEmpty()) break
            upload(table, rows)
            offset += rows.size
            if (rows.size < PAGE) break
        }
        if (full) progress.setBaselineDone(table.remote, true)
    }

    private fun windowStart(table: SyncTable): Any {
        val cutoff = nowSeconds() - WINDOW_DAYS * 86_400L
        return when (table.kind) {
            SyncKind.WINDOW_TS -> cutoff
            else -> Instant.ofEpochSecond(cutoff).atZone(zone).toLocalDate().toString()
        }
    }

    private suspend fun sendSettings() {
        val json = settingsJson() ?: return
        remote.upsert(SyncRegistry.APP_SETTING, listOf(listOf(SyncRegistry.SETTINGS_SCOPE, json)))
        sent += 1
    }

    private suspend fun sendLocation() {
        val rows = locations?.rows().orEmpty()
        if (rows.isNotEmpty()) upload(SyncRegistry.FIND_RING_LOCATION, rows)
    }

    private suspend fun sendRaw() {
        val full = !progress.baselineDone(SyncRegistry.RAW_BLOB.remote)
        val today = nowSeconds() / 86_400L
        val sinceDay = if (full) null else today - RAW_REWRITE_DAYS
        for (deviceId in local.rawDeviceIds()) {
            for (stream in RawStream.ALL) {
                for (day in local.rawDays(stream, deviceId, sinceDay)) {
                    val rows = local.rawRows(stream, deviceId, day)
                    if (rows.isEmpty()) continue
                    val payload = RawBlobCodec.encode(rows)
                    if (payload.size > RawBlobCodec.MAX_PAYLOAD_BYTES) {
                        skipped++
                        continue
                    }
                    remote.upsert(
                        SyncRegistry.RAW_BLOB,
                        listOf(
                            listOf(
                                deviceId, java.time.LocalDate.ofEpochDay(day).toString(), stream.name,
                                rows.size, RawBlobCodec.toBase64(payload),
                            ),
                        ),
                    )
                    sent += 1
                    listener.onProgress(SyncRegistry.RAW_BLOB.remote, sent)
                }
            }
        }
        if (full) progress.setBaselineDone(SyncRegistry.RAW_BLOB.remote, true)
    }

    companion object {
        const val WINDOW_DAYS = 14L
        const val RAW_REWRITE_DAYS = 3L
        const val PAGE = 2_000
        const val HR_SOURCE_PAGE = 5_000
    }
}
