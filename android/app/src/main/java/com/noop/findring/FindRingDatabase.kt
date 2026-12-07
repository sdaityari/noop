package com.noop.findring

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import kotlinx.coroutines.flow.Flow

/**
 * The Find my ring location history, in its OWN small database file rather than in `noop_whoop.db`.
 *
 * Why separate: a `.noopbak` export and Backup & Sync copy `noop_whoop.db` byte for byte, so a table inside
 * it would carry the user's whereabouts into every backup and any folder it is synced to. Location history
 * must stay on this device unless the user opts in separately, so it lives in a file the backup never reads
 * (Android's own cloud backup and device transfer already exclude all databases, see data_extraction_rules).
 *
 * Schema conventions follow the main database: versioned migrations only, never edit a shipped one, no
 * destructive fallback. Version 1 has none; add `MIGRATION_1_2` to [MIGRATIONS] when the schema changes.
 */
@Database(entities = [FindRingRecord::class], version = 1, exportSchema = false)
abstract class FindRingDatabase : RoomDatabase() {

    abstract fun dao(): FindRingDao

    companion object {
        const val DB_NAME = "noop_findring.db"

        /** Every migration, in order. Empty at v1; a hole here makes Room throw on upgrade instead of wiping data. */
        internal val MIGRATIONS: Array<Migration> = emptyArray()

        @Volatile
        private var instance: FindRingDatabase? = null

        fun get(context: Context): FindRingDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(context.applicationContext, FindRingDatabase::class.java, DB_NAME)
                    .addMigrations(*MIGRATIONS)
                    .build()
                    .also { instance = it }
            }
    }
}

@Dao
abstract class FindRingDao {

    @Insert
    abstract suspend fun insertRow(row: FindRingRecord): Long

    @Query(
        "DELETE FROM findRingLocation WHERE id NOT IN " +
            "(SELECT id FROM findRingLocation ORDER BY timestampMs DESC, id DESC LIMIT :keep)",
    )
    abstract suspend fun trimTo(keep: Int)

    /**
     * Insert [row] and trim to the latest record plus [historyLimit] earlier ones, in one transaction so a
     * crash between the two steps can never leave the table over its cap.
     */
    @Transaction
    open suspend fun insertAndTrim(row: FindRingRecord, historyLimit: Int = FindRingConfig.HISTORY_LIMIT): Long {
        val id = insertRow(row)
        trimTo(historyLimit + 1)
        return id
    }

    @Query("SELECT * FROM findRingLocation ORDER BY timestampMs DESC, id DESC LIMIT 1")
    abstract fun observeLatest(): Flow<FindRingRecord?>

    @Query("SELECT * FROM findRingLocation ORDER BY timestampMs DESC, id DESC LIMIT :limit")
    abstract suspend fun latest(limit: Int): List<FindRingRecord>

    @Query("SELECT COUNT(*) FROM findRingLocation")
    abstract suspend fun count(): Int

    @Query("DELETE FROM findRingLocation")
    abstract suspend fun clear()
}
