package com.noop.neonsync

/**
 * Restores a Neon backup into this phone. Intended for a fresh install, and safe on a used one: every
 * local write is `INSERT OR IGNORE`, so a row the phone already has is never overwritten and a repeated
 * or interrupted restore just carries on.
 *
 * Each table is pulled in primary-key order, one page at a time, and each page is written in ONE SQLite
 * transaction. Derived scores are then recomputed by [recompute] with the CURRENT ScoringConfig.
 */
class NeonRestoreEngine(
    private val local: NeonLocalStore,
    private val remote: NeonRemote,
    private val options: NeonSyncOptions,
    private val applySettings: (String) -> Unit = {},
    private val locationSink: LocationSink? = null,
    private val recompute: suspend () -> Unit = {},
    private val listener: NeonProgressListener = NeonProgressListener { _, _ -> },
) {
    private var restored = 0L

    suspend fun run(): NeonRunResult {
        restored = 0
        return try {
            val version = remote.schemaVersion() ?: throw NeonException(NeonFailure(NeonFailureKind.NO_BACKUP))
            if (version > NeonSchema.VERSION) throw NeonException(NeonFailure(NeonFailureKind.SCHEMA_MISMATCH))
            for (table in SyncRegistry.ALL) {
                when (table.kind) {
                    SyncKind.SETTINGS -> restoreSettings()
                    SyncKind.LOCATION -> if (options.includeLocation) restoreLocation()
                    SyncKind.RAW -> if (options.includeRaw) restoreRaw()
                    else -> restoreRoomTable(table)
                }
            }
            runCatching { recompute() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            NeonRunResult(rowsRestored = restored)
        } catch (e: NeonException) {
            NeonRunResult(rowsRestored = restored, failure = e.failure)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            NeonRunResult(rowsRestored = restored, failure = NeonFailure(NeonFailureKind.LOCAL_ERROR))
        }
    }

    private suspend inline fun forEachPage(table: SyncTable, page: Int, block: (List<List<Any?>>) -> Unit) {
        var after: List<Any?>? = null
        while (true) {
            val rows = remote.pull(table, after, page)
            if (rows.isEmpty()) break
            block(rows)
            after = table.keys.indices.map { rows.last()[it] }
            if (rows.size < page) break
        }
    }

    private suspend fun restoreRoomTable(table: SyncTable) {
        forEachPage(table, PAGE) { rows ->
            restored += local.insertOrIgnore(table, rows)
            listener.onProgress(table.remote, restored)
        }
    }

    private suspend fun restoreSettings() {
        val rows = remote.pull(SyncRegistry.APP_SETTING, null, 10)
        val json = rows.firstOrNull { it[0] == SyncRegistry.SETTINGS_SCOPE }?.get(1) as? String ?: return
        applySettings(json)
    }

    private suspend fun restoreLocation() {
        val sink = locationSink ?: return
        forEachPage(SyncRegistry.FIND_RING_LOCATION, PAGE) { rows ->
            restored += sink.insert(rows)
        }
    }

    private suspend fun restoreRaw() {
        // Raw blobs are large, so one row per page.
        forEachPage(SyncRegistry.RAW_BLOB, RAW_PAGE) { rows ->
            for (row in rows) {
                val deviceId = row[0] as String
                val stream = RawStream.byName(row[2] as String) ?: continue
                val bytes = RawBlobCodec.fromBase64(row[4] as String)
                val decoded = RawBlobCodec.decode(bytes).map { cells ->
                    stream.columns.mapIndexed { i, column -> NeonRowCodec.coerce(cells.getOrNull(i), column.type) }
                }
                restored += local.restoreRaw(stream, deviceId, decoded)
            }
            listener.onProgress(SyncRegistry.RAW_BLOB.remote, restored)
        }
    }

    companion object {
        const val PAGE = 2_000
        const val RAW_PAGE = 4
    }
}
