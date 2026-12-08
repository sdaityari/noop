package com.noop.neonsync

import android.database.Cursor
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement

/** One raw stream that "Include raw nightly data" packs per device and UTC day. */
class RawStream(val name: String, val local: String, val columns: List<SyncColumn>) {
    companion object {
        private fun c(name: String, type: ColType) = SyncColumn(name, name, type)

        val RR_INTERVAL = RawStream(
            "rr_interval", "rrInterval",
            listOf(
                c("ts", ColType.BIGINT), c("rrMs", ColType.INT), c("seq", ColType.INT),
                c("ord", ColType.INT), c("srcChannel", ColType.INT), c("tsSuspect", ColType.INT),
            ),
        )
        val EVENT = RawStream(
            "event", "event",
            listOf(c("ts", ColType.BIGINT), c("kind", ColType.TEXT), c("payloadJSON", ColType.TEXT)),
        )
        val ALL: List<RawStream> = listOf(RR_INTERVAL, EVENT)
        fun byName(name: String): RawStream? = ALL.firstOrNull { it.name == name }
    }
}

/** Merges the minute indexes touched by a batch into a few ranges, so recomputing averages stays index-driven. */
object MinuteRanges {
    /** Inclusive minute-index ranges; two minutes closer than [maxGapMinutes] share a range. */
    fun merge(minutes: Collection<Long>, maxGapMinutes: Long = 60L): List<LongRange> {
        if (minutes.isEmpty()) return emptyList()
        val sorted = minutes.toSortedSet().toList()
        val out = ArrayList<LongRange>()
        var start = sorted[0]
        var end = sorted[0]
        for (i in 1 until sorted.size) {
            val m = sorted[i]
            if (m - end <= maxGapMinutes) {
                end = m
            } else {
                out.add(start..end)
                start = m
                end = m
            }
        }
        out.add(start..end)
        return out
    }
}

/**
 * Reads and writes NOOP's SQLite tables with explicit column lists from [SyncRegistry]. Everything here
 * is blocking and must be called off the main thread.
 */
class NeonLocalStore(private val roomDb: RoomDatabase) {

    private val db: SupportSQLiteDatabase get() = roomDb.openHelper.writableDatabase

    class AppendPage(val rows: List<List<Any?>>, val lastRowId: Long, val lastKeyTs: Long)

    fun deviceIds(table: SyncTable): List<String> =
        query("SELECT DISTINCT ${q("deviceId")} FROM ${q(table.local)} ORDER BY 1") { it.getString(0) }

    /** The `ts` of the row at [rowId] for [deviceId], or null when that row is gone (restore, prune, VACUUM). */
    fun keyTsAt(table: SyncTable, deviceId: String, rowId: Long): Long? =
        query("SELECT ts FROM ${q(table.local)} WHERE rowid = ? AND ${q("deviceId")} = ?", arrayOf(rowId, deviceId)) {
            it.getLong(0)
        }.firstOrNull()

    /** Next page of an APPEND_ROWID table after [afterRowId], or null when there is nothing new. */
    fun readAppendPage(table: SyncTable, deviceId: String, afterRowId: Long, limit: Int): AppendPage? {
        val columns = table.localColumns
        val sql = "SELECT rowid, ${columns.joinToString(", ") { q(it.local) }} FROM ${q(table.local)} " +
            "WHERE ${q("deviceId")} = ? AND rowid > ? ORDER BY rowid LIMIT ?"
        val rowIds = ArrayList<Long>()
        val rows = query(sql, arrayOf(deviceId, afterRowId, limit)) { c ->
            rowIds.add(c.getLong(0))
            columns.mapIndexed { i, column -> readCell(c, i + 1, column.type) }
        }
        if (rows.isEmpty()) return null
        val tsIndex = columns.indexOfFirst { it.local == "ts" }
        return AppendPage(rows, rowIds.last(), rows.last()[tsIndex] as Long)
    }

    /**
     * Next page of heart rate after [afterRowId], reduced to one rounded average per minute. A minute that
     * a late offload only partly filled is re-averaged over ALL its stored samples, so the value Neon holds
     * is always the full-minute average (the upsert makes the repeat harmless).
     */
    fun readMinutePage(deviceId: String, afterRowId: Long, limit: Int): AppendPage? {
        val table = SyncRegistry.HR_SAMPLE.local
        val touched = ArrayList<Long>()
        var lastRow = 0L
        var lastTs = 0L
        query(
            "SELECT rowid, ts FROM ${q(table)} WHERE ${q("deviceId")} = ? AND rowid > ? ORDER BY rowid LIMIT ?",
            arrayOf(deviceId, afterRowId, limit),
        ) { c ->
            lastRow = c.getLong(0)
            lastTs = c.getLong(1)
            touched.add(Math.floorDiv(c.getLong(1), 60L))
        }
        if (touched.isEmpty()) return null
        val rows = ArrayList<List<Any?>>()
        for (range in MinuteRanges.merge(touched)) {
            query(
                "SELECT ts / 60, CAST(ROUND(AVG(bpm)) AS INTEGER) FROM ${q(table)} " +
                    "WHERE ${q("deviceId")} = ? AND ts >= ? AND ts < ? GROUP BY ts / 60 ORDER BY 1",
                arrayOf(deviceId, range.first * 60L, (range.last + 1L) * 60L),
            ) { c -> rows.add(listOf(deviceId, c.getLong(0) * 60L, c.getLong(1))) }
        }
        return AppendPage(rows, lastRow, lastTs)
    }

    /** A page of a mutable table, optionally only rows whose window column is >= [from]. */
    fun readWindowPage(table: SyncTable, from: Any?, offset: Int, limit: Int): List<List<Any?>> {
        val columns = table.localColumns
        val windowColumn = table.windowColumn
        val where = if (from != null && windowColumn != null) " WHERE ${q(windowColumn)} >= ?" else ""
        val order = table.keys.joinToString(", ") { q(it.local) }
        val sql = "SELECT ${columns.joinToString(", ") { q(it.local) }} FROM ${q(table.local)}$where " +
            "ORDER BY $order LIMIT ? OFFSET ?"
        val args = ArrayList<Any?>()
        if (where.isNotEmpty()) args.add(from)
        args.add(limit)
        args.add(offset)
        return query(sql, args.toTypedArray()) { c ->
            columns.mapIndexed { i, column -> readCell(c, i, column.type) }
        }
    }

    /**
     * Restore write: `INSERT OR IGNORE` of [rows] (remote column order) in ONE transaction. Rows this
     * phone already has are kept, so a restore can never overwrite newer local data. Returns rows added.
     */
    fun insertOrIgnore(table: SyncTable, rows: List<List<Any?>>): Int {
        if (rows.isEmpty()) return 0
        val columns = table.localColumns
        val indexes = table.columns.mapIndexedNotNull { i, column -> if (column.remoteOnly) null else i }
        val names = columns.map { q(it.local) } + table.localConstants.map { q(it.first) }
        val sql = "INSERT OR IGNORE INTO ${q(table.local)} (${names.joinToString(", ")}) " +
            "VALUES (${names.joinToString(", ") { "?" }})"
        var inserted = 0
        roomDb.runInTransaction {
            val statement = db.compileStatement(sql)
            try {
                for (row in rows) {
                    statement.clearBindings()
                    var position = 1
                    for (i in indexes) bind(statement, position++, row[i])
                    for (constant in table.localConstants) statement.bindLong(position++, constant.second)
                    if (statement.executeInsert() != -1L) inserted++
                }
            } finally {
                statement.close()
            }
        }
        return inserted
    }

    // ---- raw nightly data -------------------------------------------------------------------------

    fun rawDeviceIds(): List<String> =
        query(
            "SELECT ${q("deviceId")} FROM ${q(RawStream.RR_INTERVAL.local)} UNION " +
                "SELECT ${q("deviceId")} FROM ${q(RawStream.EVENT.local)} ORDER BY 1",
        ) { it.getString(0) }

    /** UTC day numbers (unix seconds / 86400) that have rows, optionally only from [sinceDay] on. */
    fun rawDays(stream: RawStream, deviceId: String, sinceDay: Long?): List<Long> {
        val where = if (sinceDay != null) " AND ts >= ?" else ""
        val args = ArrayList<Any?>()
        args.add(deviceId)
        if (sinceDay != null) args.add(sinceDay * 86_400L)
        return query(
            "SELECT DISTINCT ts / 86400 FROM ${q(stream.local)} WHERE ${q("deviceId")} = ?$where ORDER BY 1",
            args.toTypedArray(),
        ) { it.getLong(0) }
    }

    fun rawRows(stream: RawStream, deviceId: String, day: Long): List<List<Any?>> =
        query(
            "SELECT ${stream.columns.joinToString(", ") { q(it.local) }} FROM ${q(stream.local)} " +
                "WHERE ${q("deviceId")} = ? AND ts >= ? AND ts < ? ORDER BY rowid",
            arrayOf(deviceId, day * 86_400L, (day + 1L) * 86_400L),
        ) { c -> stream.columns.mapIndexed { i, column -> readCell(c, i, column.type) } }

    fun restoreRaw(stream: RawStream, deviceId: String, rows: List<List<Any?>>): Int {
        if (rows.isEmpty()) return 0
        val names = listOf(q("deviceId")) + stream.columns.map { q(it.local) } + q("synced")
        val sql = "INSERT OR IGNORE INTO ${q(stream.local)} (${names.joinToString(", ")}) " +
            "VALUES (${names.joinToString(", ") { "?" }})"
        var inserted = 0
        roomDb.runInTransaction {
            val statement = db.compileStatement(sql)
            try {
                for (row in rows) {
                    statement.clearBindings()
                    statement.bindString(1, deviceId)
                    stream.columns.forEachIndexed { i, _ -> bind(statement, i + 2, row.getOrNull(i)) }
                    statement.bindLong(stream.columns.size + 2, 0L)
                    if (statement.executeInsert() != -1L) inserted++
                }
            } finally {
                statement.close()
            }
        }
        return inserted
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private fun q(name: String) = "\"$name\""

    private fun <T> query(sql: String, args: Array<Any?> = emptyArray(), map: (Cursor) -> T): List<T> {
        val out = ArrayList<T>()
        db.query(sql, args).use { c ->
            while (c.moveToNext()) out.add(map(c))
        }
        return out
    }

    private fun readCell(c: Cursor, index: Int, type: ColType): Any? {
        if (c.isNull(index)) return null
        return when (type) {
            ColType.TEXT -> c.getString(index)
            ColType.BIGINT, ColType.INT -> c.getLong(index)
            ColType.DOUBLE -> c.getDouble(index)
            ColType.BOOL -> c.getLong(index) != 0L
            ColType.BYTES -> c.getBlob(index)
        }
    }

    private fun bind(statement: SupportSQLiteStatement, position: Int, value: Any?) {
        when (value) {
            null -> statement.bindNull(position)
            is Boolean -> statement.bindLong(position, if (value) 1L else 0L)
            is Long -> statement.bindLong(position, value)
            is Int -> statement.bindLong(position, value.toLong())
            is Double -> statement.bindDouble(position, value)
            is Number -> statement.bindDouble(position, value.toDouble())
            else -> statement.bindString(position, value.toString())
        }
    }
}
