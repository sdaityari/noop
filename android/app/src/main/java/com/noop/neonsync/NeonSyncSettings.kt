package com.noop.neonsync

import android.content.Context
import android.content.SharedPreferences
import com.noop.data.SecurePrefs

/**
 * User choices and status for the Neon backup. Everything defaults to OFF/empty.
 *
 * The connection string (it contains the database password) lives in an [SecurePrefs] encrypted file,
 * exactly like the AI provider key. Toggles and status live in a plain prefs file and hold nothing secret.
 */
class NeonSyncSettings(
    private val prefs: SharedPreferences,
    private val secrets: () -> SharedPreferences,
) {
    enum class RunState { IDLE, RUNNING, RETRYING, COMPLETE, FAILED }
    enum class Operation { BACKUP, RESTORE }

    data class Snapshot(
        val enabled: Boolean,
        val includeLocation: Boolean,
        val includeRaw: Boolean,
        val hasConnection: Boolean,
        val host: String?,
        val state: RunState,
        val operation: Operation,
        val currentTable: String?,
        val rowsSoFar: Long,
        val lastBackupSuccessAt: Long?,
        val lastRestoreSuccessAt: Long?,
        val lastFailure: NeonFailure?,
        val skippedRawBlobs: Int,
    ) {
        val ready: Boolean get() = hasConnection
        val busy: Boolean get() = state == RunState.RUNNING || state == RunState.RETRYING
    }

    fun snapshot(): Snapshot = Snapshot(
        enabled = prefs.getBoolean(K_ENABLED, false),
        includeLocation = prefs.getBoolean(K_LOCATION, false),
        includeRaw = prefs.getBoolean(K_RAW, false),
        hasConnection = connection() != null,
        host = connection()?.host,
        state = runCatching { RunState.valueOf(prefs.getString(K_STATE, null) ?: "IDLE") }.getOrDefault(RunState.IDLE),
        operation = runCatching { Operation.valueOf(prefs.getString(K_OP, null) ?: "BACKUP") }
            .getOrDefault(Operation.BACKUP),
        currentTable = prefs.getString(K_TABLE, null),
        rowsSoFar = prefs.getLong(K_ROWS, 0L),
        lastBackupSuccessAt = prefs.getLong(K_LAST_BACKUP, 0L).takeIf { it > 0L },
        lastRestoreSuccessAt = prefs.getLong(K_LAST_RESTORE, 0L).takeIf { it > 0L },
        lastFailure = NeonFailure.decode(prefs.getString(K_FAILURE, null)),
        skippedRawBlobs = prefs.getInt(K_SKIPPED, 0),
    )

    fun connection(): NeonConnection? {
        val stored = runCatching { secrets().getString(K_CONNECTION, null) }.getOrNull() ?: return null
        return (NeonConnection.parse(stored) as? NeonConnection.Parsed.Valid)?.connection
    }

    /** Saves a pasted connection string. Returns the problem, or null when it was stored. */
    fun saveConnection(text: String): NeonConnection.Problem? =
        when (val parsed = NeonConnection.parse(text)) {
            is NeonConnection.Parsed.Invalid -> parsed.problem
            is NeonConnection.Parsed.Valid -> {
                secrets().edit().putString(K_CONNECTION, parsed.connection.raw).commit()
                null
            }
        }

    fun clearConnection() {
        secrets().edit().remove(K_CONNECTION).commit()
        prefs.edit().putBoolean(K_ENABLED, false).commit()
    }

    /** Backup stays off until a connection is stored. */
    fun setEnabled(enabled: Boolean): Boolean {
        if (enabled && connection() == null) return false
        prefs.edit().putBoolean(K_ENABLED, enabled).commit()
        return true
    }

    fun setIncludeLocation(value: Boolean) { prefs.edit().putBoolean(K_LOCATION, value).commit() }
    fun setIncludeRaw(value: Boolean) { prefs.edit().putBoolean(K_RAW, value).commit() }

    fun options(): NeonSyncOptions = NeonSyncOptions(
        includeLocation = prefs.getBoolean(K_LOCATION, false),
        includeRaw = prefs.getBoolean(K_RAW, false),
    )

    // ---- run status, written by the worker ---------------------------------------------------------

    fun markStarted(operation: Operation) {
        prefs.edit().putString(K_STATE, RunState.RUNNING.name).putString(K_OP, operation.name)
            .putLong(K_ROWS, 0L).remove(K_TABLE).remove(K_FAILURE).putInt(K_SKIPPED, 0).apply()
    }

    fun markProgress(table: String, rows: Long) {
        prefs.edit().putString(K_TABLE, table).putLong(K_ROWS, rows).apply()
    }

    fun markRetrying(failure: NeonFailure) {
        prefs.edit().putString(K_STATE, RunState.RETRYING.name).putString(K_FAILURE, failure.encode()).apply()
    }

    fun markFailed(failure: NeonFailure) {
        prefs.edit().putString(K_STATE, RunState.FAILED.name).putString(K_FAILURE, failure.encode()).apply()
    }

    fun markComplete(operation: Operation, nowMs: Long, skippedRaw: Int = 0) {
        val editor = prefs.edit().putString(K_STATE, RunState.COMPLETE.name).remove(K_FAILURE)
            .putInt(K_SKIPPED, skippedRaw)
        if (operation == Operation.BACKUP) editor.putLong(K_LAST_BACKUP, nowMs)
        else editor.putLong(K_LAST_RESTORE, nowMs)
        editor.apply()
    }

    companion object {
        private const val PREFS_FILE = "noop_neon_sync"
        const val SECRET_FILE = "noop_neon_sync_secret"
        private const val K_CONNECTION = "connection"
        private const val K_ENABLED = "enabled"
        private const val K_LOCATION = "includeLocation"
        private const val K_RAW = "includeRaw"
        private const val K_STATE = "state"
        private const val K_OP = "operation"
        private const val K_TABLE = "table"
        private const val K_ROWS = "rows"
        private const val K_LAST_BACKUP = "lastBackupSuccessAt"
        private const val K_LAST_RESTORE = "lastRestoreSuccessAt"
        private const val K_FAILURE = "failure"
        private const val K_SKIPPED = "skippedRaw"

        fun from(context: Context): NeonSyncSettings {
            val app = context.applicationContext
            return NeonSyncSettings(
                prefs = app.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
                secrets = { SecurePrefs.of(app, SECRET_FILE) },
            )
        }
    }
}
