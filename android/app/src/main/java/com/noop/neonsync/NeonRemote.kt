package com.noop.neonsync

import org.json.JSONArray
import org.json.JSONObject

/** Row-level view of the Neon side: what the engines need, independent of SQL and HTTP. */
interface NeonRemote {
    /** Creates the `noop` schema and tables if missing; throws SCHEMA_MISMATCH when Neon is newer than this build. */
    suspend fun ensureSchema()

    /** The schema version stored in Neon, or null when there is no backup schema at all. */
    suspend fun schemaVersion(): Int?

    /** Idempotent upsert by primary key. Each row is in [SyncTable.columns] order. */
    suspend fun upsert(table: SyncTable, rows: List<List<Any?>>)

    /** Rows strictly after [after] (a key tuple, or null for the start), in primary-key order. */
    suspend fun pull(table: SyncTable, after: List<Any?>?, limit: Int): List<List<Any?>>
}

/** [NeonRemote] over [NeonSql]. */
class NeonSqlRemote(private val sql: NeonSql) : NeonRemote {

    override suspend fun ensureSchema() {
        val exists = sql.query(NeonSqlBuilder.SCHEMA_EXISTS, emptyList(), listOf("schema_name")).isNotEmpty()
        if (!exists) sql.query(NeonSqlBuilder.CREATE_SCHEMA)
        sql.query(NeonSqlBuilder.CREATE_META)
        val current = readVersion()
        if (current != null && current > NeonSchema.VERSION) {
            throw NeonException(NeonFailure(NeonFailureKind.SCHEMA_MISMATCH))
        }
        if (current == null || current < NeonSchema.VERSION) {
            for (statement in NeonSchema.statements()) sql.query(statement)
            sql.query(NeonSqlBuilder.SET_VERSION, listOf(NeonSchema.VERSION.toString()))
        }
    }

    override suspend fun schemaVersion(): Int? = try {
        readVersion()
    } catch (e: NeonException) {
        // 42P01 undefined_table, 3F000 invalid_schema_name: no backup has ever been made here.
        if (e.failure.pgCode == "42P01" || e.failure.pgCode == "3F000") null else throw e
    }

    private suspend fun readVersion(): Int? {
        val rows = sql.query(NeonSqlBuilder.GET_VERSION, emptyList(), listOf("value"))
        return rows.firstOrNull()?.firstOrNull()?.toString()?.toIntOrNull()
    }

    override suspend fun upsert(table: SyncTable, rows: List<List<Any?>>) {
        if (rows.isEmpty()) return
        sql.query(NeonSqlBuilder.upsert(table), listOf(NeonRowCodec.toJsonText(table, rows)))
    }

    override suspend fun pull(table: SyncTable, after: List<Any?>?, limit: Int): List<List<Any?>> {
        val names = table.columns.map { it.remote }
        val raw = sql.query(NeonSqlBuilder.pull(table, after != null, limit), after ?: emptyList(), names)
        return raw.map { row ->
            table.columns.mapIndexed { i, column -> NeonRowCodec.coerce(row.getOrNull(i), column.type) }
        }
    }
}

/** Conversions between Kotlin row values and JSON. */
internal object NeonRowCodec {
    /** A JSON-safe value: non-finite doubles become null, since Postgres jsonb cannot hold NaN. */
    fun jsonValue(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Boolean, is String, is Long, is Int -> value
        is Double -> if (value.isNaN() || value.isInfinite()) JSONObject.NULL else value
        is Float -> if (value.isNaN() || value.isInfinite()) JSONObject.NULL else value.toDouble()
        is Number -> value.toDouble()
        else -> value.toString()
    }

    /** `[{"col": value, ...}, ...]` with Postgres column names, the shape `jsonb_to_recordset` reads. */
    fun toJsonText(table: SyncTable, rows: List<List<Any?>>): String {
        val array = JSONArray()
        for (row in rows) {
            val obj = JSONObject()
            table.columns.forEachIndexed { i, column -> obj.put(column.remote, jsonValue(row.getOrNull(i))) }
            array.put(obj)
        }
        return array.toString()
    }

    /** Reads a cell the server returned as a number, string or boolean into the type the column declares. */
    fun coerce(value: Any?, type: ColType): Any? {
        if (value == null) return null
        return when (type) {
            ColType.TEXT, ColType.BYTES -> value.toString()
            ColType.BIGINT, ColType.INT -> when (value) {
                is Number -> value.toLong()
                else -> value.toString().trim().toLongOrNull() ?: value.toString().trim().toDoubleOrNull()?.toLong()
            }
            ColType.DOUBLE -> when (value) {
                is Number -> value.toDouble()
                else -> value.toString().trim().toDoubleOrNull()
            }
            ColType.BOOL -> when (value) {
                is Boolean -> value
                is Number -> value.toInt() != 0
                else -> when (value.toString().trim().lowercase()) {
                    "t", "true", "1" -> true
                    "f", "false", "0" -> false
                    else -> null
                }
            }
        }
    }
}
