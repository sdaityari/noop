package com.noop.neonsync

/** The Postgres layout this build creates and understands. */
object NeonSchema {
    /** Bump together with a new migration statement list when the layout changes. */
    const val VERSION = 1
    const val SCHEMA = "noop"

    /** Version 1: one `CREATE TABLE IF NOT EXISTS` per mirrored table. Idempotent. */
    fun statements(): List<String> = SyncRegistry.ALL.map { NeonSqlBuilder.createTable(it) }
}

/**
 * Builds every SQL string the backup sends. Pure functions so the exact text is unit-tested.
 *
 * Uploads use one `INSERT ... SELECT FROM jsonb_to_recordset($1::jsonb) ... ON CONFLICT DO UPDATE`
 * per batch. The whole batch is one parameter, so the 65,535-parameter limit never applies, and a single
 * statement is atomic: a batch is either fully stored or not at all.
 */
object NeonSqlBuilder {
    const val GET_VERSION = "SELECT value FROM noop.sync_meta WHERE key = 'schema_version'"
    const val SET_VERSION =
        "INSERT INTO noop.sync_meta (key, value) VALUES ('schema_version', \$1::text) " +
            "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value"
    const val CREATE_META = "CREATE TABLE IF NOT EXISTS noop.sync_meta (key text PRIMARY KEY, value text NOT NULL)"
    const val SCHEMA_EXISTS =
        "SELECT schema_name FROM information_schema.schemata WHERE schema_name = 'noop'"
    const val CREATE_SCHEMA = "CREATE SCHEMA noop"

    fun qualified(table: SyncTable): String = "${NeonSchema.SCHEMA}.${table.remote}"

    fun createTable(table: SyncTable): String {
        val keyNames = table.keys.map { it.remote }.toSet()
        val columns = table.columns.joinToString(",\n  ") { c ->
            val notNull = if (c.remote in keyNames) " NOT NULL" else ""
            "${c.remote} ${c.type.pg}$notNull"
        }
        val pk = table.keys.joinToString(", ") { it.remote }
        return "CREATE TABLE IF NOT EXISTS ${qualified(table)} (\n  $columns,\n  PRIMARY KEY ($pk)\n)"
    }

    fun upsert(table: SyncTable): String {
        val names = table.columns.joinToString(", ") { it.remote }
        val select = table.columns.joinToString(", ") { c ->
            if (c.type == ColType.BYTES) "decode(x.${c.remote}, 'base64')" else "x.${c.remote}"
        }
        val recordset = table.columns.joinToString(", ") { c ->
            val type = if (c.type == ColType.BYTES) "text" else c.type.pg
            "${c.remote} $type"
        }
        val conflict = table.keys.joinToString(", ") { it.remote }
        val update = table.values.joinToString(", ") { "${it.remote} = EXCLUDED.${it.remote}" }
        return "INSERT INTO ${qualified(table)} ($names) " +
            "SELECT $select FROM jsonb_to_recordset(\$1::jsonb) AS x($recordset) " +
            "ON CONFLICT ($conflict) DO UPDATE SET $update"
    }

    /** Keyset-paged read in primary-key order. [hasAfter] adds the "strictly after this key" bound. */
    fun pull(table: SyncTable, hasAfter: Boolean, limit: Int): String {
        val select = table.columns.joinToString(", ") { c ->
            if (c.type == ColType.BYTES) {
                "replace(encode(${c.remote}, 'base64'), E'\\n', '') AS ${c.remote}"
            } else {
                c.remote
            }
        }
        val keyList = table.keys.joinToString(", ") { it.remote }
        val where = if (hasAfter) {
            val params = table.keys.indices.joinToString(", ") { i -> "\$${i + 1}::${table.keys[i].type.pg}" }
            " WHERE ($keyList) > ($params)"
        } else {
            ""
        }
        return "SELECT $select FROM ${qualified(table)}$where ORDER BY $keyList LIMIT $limit"
    }
}
