package com.noop.neonsync

import android.content.Context
import android.content.SharedPreferences

/**
 * Where the backup got to. Kept in SharedPreferences (like the existing push progress) rather than in
 * Room, so the feature adds no database migration. Scoped by [NeonConnection.namespace], so pointing the
 * app at a different Neon database starts from zero.
 */
interface NeonProgress {
    /** Insertion-order position of the last row sent for one append table and device. */
    data class Cursor(val rowId: Long, val keyTs: Long)

    fun cursor(table: String, deviceId: String): Cursor?
    fun saveCursor(table: String, deviceId: String, cursor: Cursor)
    fun clearCursor(table: String, deviceId: String)

    /** Whether the one-off full upload of a windowed (or raw) table has completed. */
    fun baselineDone(table: String): Boolean
    fun setBaselineDone(table: String, done: Boolean)

    /** The ScoringConfig version at the last complete run; a change re-sends the score tables. */
    fun scoringVersion(): String?
    fun setScoringVersion(version: String)
}

class NeonPrefsProgress(
    private val prefs: SharedPreferences,
    private val namespace: String,
) : NeonProgress {

    private fun key(vararg parts: String) = (listOf(namespace) + parts).joinToString(".")

    override fun cursor(table: String, deviceId: String): NeonProgress.Cursor? {
        val base = key("c", table, deviceId)
        val rowId = prefs.getLong("$base.row", 0L)
        if (rowId <= 0L || !prefs.contains("$base.ts")) return null
        return NeonProgress.Cursor(rowId, prefs.getLong("$base.ts", 0L))
    }

    override fun saveCursor(table: String, deviceId: String, cursor: NeonProgress.Cursor) {
        val base = key("c", table, deviceId)
        check(prefs.edit().putLong("$base.row", cursor.rowId).putLong("$base.ts", cursor.keyTs).commit()) {
            "Could not persist backup cursor"
        }
    }

    override fun clearCursor(table: String, deviceId: String) {
        val base = key("c", table, deviceId)
        prefs.edit().remove("$base.row").remove("$base.ts").commit()
    }

    override fun baselineDone(table: String): Boolean = prefs.getBoolean(key("b", table), false)

    override fun setBaselineDone(table: String, done: Boolean) {
        check(prefs.edit().putBoolean(key("b", table), done).commit()) { "Could not persist backup progress" }
    }

    override fun scoringVersion(): String? = prefs.getString(key("scoring"), null)

    override fun setScoringVersion(version: String) {
        check(prefs.edit().putString(key("scoring"), version).commit()) { "Could not persist backup progress" }
    }

    companion object {
        private const val FILE = "noop_neon_sync_progress"

        fun from(context: Context, namespace: String): NeonPrefsProgress =
            NeonPrefsProgress(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE), namespace)
    }
}
