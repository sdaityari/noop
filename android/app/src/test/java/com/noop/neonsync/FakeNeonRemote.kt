package com.noop.neonsync

import org.json.JSONArray

/**
 * An in-memory stand-in for Neon with the same observable behaviour the engines rely on: upsert by primary
 * key, keyset-ordered pull, and a schema version. Rows pass through the real JSON encoder and back, so
 * what a test compares is what would cross the wire.
 */
class FakeNeonRemote : NeonRemote {
    val tables = HashMap<String, java.util.TreeMap<List<Any?>, List<Any?>>>()
    var version: Int? = null
    var upsertCalls = 0
    var failUpsertAt: Int = -1
    var failure: NeonFailure = NeonFailure(NeonFailureKind.NO_NETWORK)

    override suspend fun ensureSchema() {
        val v = version
        if (v != null && v > NeonSchema.VERSION) throw NeonException(NeonFailure(NeonFailureKind.SCHEMA_MISMATCH))
        version = NeonSchema.VERSION
    }

    override suspend fun schemaVersion(): Int? = version

    private fun store(table: SyncTable) = tables.getOrPut(table.remote) {
        java.util.TreeMap<List<Any?>, List<Any?>>(::compareKeys)
    }

    override suspend fun upsert(table: SyncTable, rows: List<List<Any?>>) {
        upsertCalls++
        if (upsertCalls == failUpsertAt) throw NeonException(failure)
        val array = JSONArray(NeonRowCodec.toJsonText(table, rows))
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val row = table.columns.map { c ->
                val raw = if (obj.isNull(c.remote)) null else obj.get(c.remote)
                NeonRowCodec.coerce(raw, c.type)
            }
            store(table)[table.keys.indices.map { row[it] }] = row
        }
    }

    override suspend fun pull(table: SyncTable, after: List<Any?>?, limit: Int): List<List<Any?>> {
        val all = store(table)
        val view = if (after == null) all.values else all.tailMap(after, false).values
        return view.take(limit).toList()
    }

    fun rows(table: SyncTable): List<List<Any?>> = store(table).values.toList()

    private fun compareKeys(a: List<Any?>, b: List<Any?>): Int {
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            @Suppress("UNCHECKED_CAST")
            val c = (x as Comparable<Any>).compareTo(y as Any)
            if (c != 0) return c
        }
        return 0
    }
}
