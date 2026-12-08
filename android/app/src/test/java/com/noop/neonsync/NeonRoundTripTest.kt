package com.noop.neonsync

import android.content.Context
import androidx.room.Room
import com.noop.data.WhoopDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Back up one in-memory database, wipe (use a fresh one), restore, and compare rows. */
@RunWith(RobolectricTestRunner::class)
class NeonRoundTripTest {
    private lateinit var source: WhoopDatabase
    private lateinit var target: WhoopDatabase
    private val dev = "oura-ring5"
    private val now = 1_800_000_000L // fixed clock so the 14-day window is deterministic
    private val day0 = now - 3 * 86_400L

    private class MemProgress : NeonProgress {
        val cursors = HashMap<String, NeonProgress.Cursor>()
        val baselines = HashSet<String>()
        var scoring: String? = null
        override fun cursor(table: String, deviceId: String) = cursors["$table/$deviceId"]
        override fun saveCursor(table: String, deviceId: String, cursor: NeonProgress.Cursor) { cursors["$table/$deviceId"] = cursor }
        override fun clearCursor(table: String, deviceId: String) { cursors.remove("$table/$deviceId") }
        override fun baselineDone(table: String) = table in baselines
        override fun setBaselineDone(table: String, done: Boolean) { if (done) baselines.add(table) else baselines.remove(table) }
        override fun scoringVersion() = scoring
        override fun setScoringVersion(version: String) { scoring = version }
    }

    @Before fun open() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        source = Room.inMemoryDatabaseBuilder(ctx, WhoopDatabase::class.java).allowMainThreadQueries().build()
        target = Room.inMemoryDatabaseBuilder(ctx, WhoopDatabase::class.java).allowMainThreadQueries().build()
        seed(source)
    }

    @After fun close() { source.close(); target.close() }

    private fun seed(db: WhoopDatabase) {
        val w = db.openHelper.writableDatabase
        w.execSQL("INSERT INTO device (id, mac, name, firstSeen, lastSeen) VALUES (?, ?, ?, ?, ?)", arrayOf(dev, "AA:BB:CC:DD:EE:FF", "Oura Ring 5", day0, now))
        // 3 heart-rate samples per minute for 120 minutes (the backup keeps one average per minute).
        for (m in 0 until 120) for (s in 0 until 3) {
            w.execSQL("INSERT INTO hrSample (deviceId, ts, bpm, synced) VALUES (?, ?, ?, 0)", arrayOf(dev, day0 + m * 60L + s * 20L, 50 + (m % 10) + s))
        }
        for (i in 0 until 10) {
            w.execSQL("INSERT INTO skinTempSample (deviceId, ts, raw, synced, aux1Raw, aux2Raw) VALUES (?, ?, ?, 0, ?, NULL)", arrayOf(dev, day0 + i * 300L, 3300 + i, 7 + i))
            w.execSQL("INSERT INTO spo2Sample (deviceId, ts, red, ir, synced) VALUES (?, ?, ?, ?, 0)", arrayOf(dev, day0 + i * 300L, 1000 + i, 2000 + i))
        }
        w.execSQL(
            "INSERT INTO sleepSession (deviceId, startTs, endTs, efficiency, restingHr, avgHrv, stagesJSON, userEdited, startTsAdjusted, motionJSON, sleepStateJSON, stagingSparse) " +
                "VALUES (?, ?, ?, 0.91, 52, NULL, '[[0,\"light\"],[60,\"deep\"]]', 0, NULL, '[1,2]', '[3,4]', 0)",
            arrayOf(dev, day0, day0 + 8 * 3600L),
        )
        val dayStr = java.time.Instant.ofEpochSecond(day0).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        w.execSQL("INSERT INTO dailyMetric (deviceId, day, totalSleepMin, efficiency, restingHr, recovery, strain, sleepHrOnly) VALUES (?, ?, 480.0, 0.91, 52, 71.5, 8.2, 1)", arrayOf(dev, dayStr))
        w.execSQL("INSERT INTO metricSeries (deviceId, day, \"key\", value) VALUES (?, ?, 'readiness_estimate', 64.0)", arrayOf(dev, dayStr))
        w.execSQL("INSERT INTO metricSeries (deviceId, day, \"key\", value) VALUES (?, ?, 'rest_estimate', 77.0)", arrayOf("noop-mood", dayStr))
        w.execSQL(
            "INSERT INTO workout (deviceId, startTs, endTs, sport, source, durationS, routePolyline) VALUES (?, ?, ?, 'run', 'manual', 1800.0, 'abc_polyline')",
            arrayOf(dev, day0 + 40_000L, day0 + 41_800L),
        )
        w.execSQL("INSERT INTO journal (deviceId, day, question, answeredYes, notes, numericValue) VALUES (?, ?, 'caffeine', 1, 'two coffees', 2.0)", arrayOf(dev, dayStr))
    }

    private fun backup(
        remote: FakeNeonRemote,
        progress: NeonProgress,
        options: NeonSyncOptions = NeonSyncOptions(),
        scoring: String = "oura-scoring-0.1.0",
        settings: String? = "{\"profile.hrMax\":190}",
    ) = runBlocking {
        NeonBackupEngine(
            local = NeonLocalStore(source), remote = remote, progress = progress, options = options,
            scoringVersion = scoring, settingsJson = { settings }, nowSeconds = { now },
            zone = java.time.ZoneId.systemDefault(),
        ).run()
    }

    private fun dump(db: WhoopDatabase, table: String, cols: String, order: String): List<List<String?>> {
        val out = ArrayList<List<String?>>()
        db.openHelper.readableDatabase.query("SELECT $cols FROM $table ORDER BY $order").use { c ->
            while (c.moveToNext()) out.add((0 until c.columnCount).map { if (c.isNull(it)) null else c.getString(it) })
        }
        return out
    }

    @Test fun backupWipeRestoreGivesTheSameRows() = runBlocking {
        val remote = FakeNeonRemote()
        val result = backup(remote, MemProgress())
        assertTrue(result.failure.toString(), result.ok)

        var applied: String? = null
        var recomputed = false
        val restored = NeonRestoreEngine(
            local = NeonLocalStore(target), remote = remote, options = NeonSyncOptions(),
            applySettings = { applied = it }, recompute = { recomputed = true },
        ).run()
        assertTrue(restored.failure.toString(), restored.ok)
        assertTrue(recomputed)
        assertEquals("{\"profile.hrMax\":190}", applied)

        val tables = listOf(
            Triple("device", "id, name, firstSeen, lastSeen", "id"),
            Triple("skinTempSample", "deviceId, ts, raw, aux1Raw, aux2Raw", "deviceId, ts"),
            Triple("spo2Sample", "deviceId, ts, red, ir", "deviceId, ts"),
            Triple("sleepSession", "deviceId, startTs, endTs, efficiency, restingHr, avgHrv, stagesJSON, userEdited, startTsAdjusted, motionJSON, sleepStateJSON, stagingSparse", "deviceId, startTs"),
            Triple("dailyMetric", "deviceId, day, totalSleepMin, efficiency, restingHr, recovery, strain, sleepHrOnly", "deviceId, day"),
            Triple("metricSeries", "deviceId, day, \"key\", value", "deviceId, day, \"key\""),
            Triple("journal", "deviceId, day, question, answeredYes, notes, numericValue", "deviceId, day, question"),
        )
        for ((t, cols, order) in tables) {
            assertTrue("$t is empty in the source", dump(source, t, cols, order).isNotEmpty())
            assertEquals("round trip differs for $t", dump(source, t, cols, order), dump(target, t, cols, order))
        }
        // Heart rate is backed up as ONE minute average, so compare against the source's per-minute averages.
        val expectedHr = ArrayList<List<String?>>()
        source.openHelper.readableDatabase.query(
            "SELECT deviceId, (ts/60)*60, CAST(ROUND(AVG(bpm)) AS INTEGER) FROM hrSample GROUP BY deviceId, ts/60 ORDER BY ts/60",
        ).use { c -> while (c.moveToNext()) expectedHr.add(listOf(c.getString(0), c.getString(1), c.getString(2))) }
        assertEquals(120, expectedHr.size)
        assertEquals(expectedHr, dump(target, "hrSample", "deviceId, ts, bpm", "deviceId, ts"))
        // The device MAC and the route line are never part of a default backup.
        assertNull(dump(target, "device", "mac", "id")[0][0])
        assertNull(dump(target, "workout", "routePolyline", "startTs")[0][0])
        assertEquals("run", dump(target, "workout", "sport", "startTs")[0][0])
    }

    @Test fun secondBackupSendsNoAppendRowsAgain() {
        val remote = FakeNeonRemote()
        val progress = MemProgress()
        backup(remote, progress)
        val hr = remote.rows(SyncRegistry.HR_SAMPLE).size
        val calls = remote.upsertCalls
        val again = backup(remote, progress)
        assertTrue(again.ok)
        assertEquals(hr, remote.rows(SyncRegistry.HR_SAMPLE).size)
        // Only the small whole/windowed tables and settings are re-sent; no heart-rate or sensor batch.
        assertTrue(remote.upsertCalls - calls <= 7)
        assertEquals(120, remote.rows(SyncRegistry.HR_SAMPLE).size)
    }

    @Test fun routeAndLocationAreOptIn() {
        val off = FakeNeonRemote()
        backup(off, MemProgress())
        val routeIndex = SyncRegistry.WORKOUT.columns.indexOfFirst { it.remote == "route_polyline" }
        assertNull(off.rows(SyncRegistry.WORKOUT)[0][routeIndex])
        assertTrue(off.rows(SyncRegistry.FIND_RING_LOCATION).isEmpty())

        val on = FakeNeonRemote()
        backup(on, MemProgress(), NeonSyncOptions(includeLocation = true))
        assertEquals("abc_polyline", on.rows(SyncRegistry.WORKOUT)[0][routeIndex])
    }

    @Test fun dailyMetricRowsCarryTheScoringVersion() {
        val remote = FakeNeonRemote()
        backup(remote, MemProgress(), scoring = "oura-scoring-0.1.0")
        val v = SyncRegistry.DAILY_METRIC.columns.indexOfFirst { it.remote == SyncRegistry.SCORING_VERSION_COLUMN }
        assertEquals("oura-scoring-0.1.0", remote.rows(SyncRegistry.DAILY_METRIC)[0][v])
    }

    @Test fun aNewScoringVersionResendsScores() {
        val remote = FakeNeonRemote()
        val progress = MemProgress()
        backup(remote, progress, scoring = "v1")
        backup(remote, progress, scoring = "v2")
        val v = SyncRegistry.DAILY_METRIC.columns.indexOfFirst { it.remote == SyncRegistry.SCORING_VERSION_COLUMN }
        assertEquals("v2", remote.rows(SyncRegistry.DAILY_METRIC)[0][v])
    }

    @Test fun aLateOffloadOfOlderSamplesIsStillBackedUp() {
        val remote = FakeNeonRemote()
        val progress = MemProgress()
        backup(remote, progress)
        // Older timestamps arrive after the cursor already passed newer ones (a ring offload catching up).
        source.openHelper.writableDatabase.execSQL("INSERT INTO hrSample (deviceId, ts, bpm, synced) VALUES (?, ?, 99, 0)", arrayOf(dev, day0 - 7200L))
        backup(remote, progress)
        assertEquals(121, remote.rows(SyncRegistry.HR_SAMPLE).size)
    }

    @Test fun aStaleCursorAfterAWipeRestartsInsteadOfSkippingRows() {
        val remote = FakeNeonRemote()
        val progress = MemProgress()
        backup(remote, progress)
        source.openHelper.writableDatabase.execSQL("DELETE FROM hrSample")
        for (m in 0 until 5) source.openHelper.writableDatabase.execSQL(
            "INSERT INTO hrSample (deviceId, ts, bpm, synced) VALUES (?, ?, 61, 0)", arrayOf(dev, day0 + 10_000L + m * 60L),
        )
        backup(remote, progress)
        assertEquals(125, remote.rows(SyncRegistry.HR_SAMPLE).size)
    }

    @Test fun anInterruptedBatchIsRepeatedNotLost() {
        val remote = FakeNeonRemote()
        remote.failUpsertAt = 3
        val progress = MemProgress()
        val first = backup(remote, progress)
        assertEquals(NeonFailureKind.NO_NETWORK, first.failure?.kind)
        assertTrue(first.failure!!.retryable)
        remote.failUpsertAt = -1
        val second = backup(remote, progress)
        assertTrue(second.ok)
        assertEquals(120, remote.rows(SyncRegistry.HR_SAMPLE).size)
        assertEquals(10, remote.rows(SyncRegistry.SKIN_TEMP_SAMPLE).size)
    }

    @Test fun anAuthFailureIsReportedAndNotRetryable() {
        val remote = FakeNeonRemote()
        remote.failUpsertAt = 1
        remote.failure = NeonFailure(NeonFailureKind.AUTH_REJECTED, 401)
        val result = backup(remote, MemProgress())
        assertEquals(NeonFailureKind.AUTH_REJECTED, result.failure?.kind)
        assertFalse(result.failure!!.retryable)
    }

    @Test fun aNewerRemoteSchemaStopsBackupAndRestore() = runBlocking {
        val remote = FakeNeonRemote().also { it.version = NeonSchema.VERSION + 1 }
        assertEquals(NeonFailureKind.SCHEMA_MISMATCH, backup(remote, MemProgress()).failure?.kind)
        val restored = NeonRestoreEngine(NeonLocalStore(target), remote, NeonSyncOptions()).run()
        assertEquals(NeonFailureKind.SCHEMA_MISMATCH, restored.failure?.kind)
        assertTrue(dump(target, "hrSample", "ts", "ts").isEmpty())
    }

    @Test fun restoringFromAnEmptyNeonSaysThereIsNoBackup() = runBlocking {
        val restored = NeonRestoreEngine(NeonLocalStore(target), FakeNeonRemote(), NeonSyncOptions()).run()
        assertEquals(NeonFailureKind.NO_BACKUP, restored.failure?.kind)
    }

    @Test fun restoreNeverOverwritesRowsThePhoneAlreadyHas() = runBlocking {
        val remote = FakeNeonRemote()
        backup(remote, MemProgress())
        val dayStr = dump(source, "dailyMetric", "day", "day")[0][0]
        target.openHelper.writableDatabase.execSQL("INSERT INTO device (id) VALUES (?)", arrayOf(dev))
        target.openHelper.writableDatabase.execSQL("INSERT INTO dailyMetric (deviceId, day, recovery) VALUES (?, ?, 99.0)", arrayOf(dev, dayStr))
        val restored = NeonRestoreEngine(NeonLocalStore(target), remote, NeonSyncOptions()).run()
        assertTrue(restored.ok)
        assertEquals("99.0", dump(target, "dailyMetric", "recovery", "day")[0][0])
    }

    @Test fun restoreInterruptedHalfwayCanBeRunAgain() = runBlocking {
        val remote = FakeNeonRemote()
        backup(remote, MemProgress())
        val flaky = object : NeonRemote by remote {
            var calls = 0
            override suspend fun pull(table: SyncTable, after: List<Any?>?, limit: Int): List<List<Any?>> {
                if (table === SyncRegistry.SLEEP_SESSION && calls++ == 0) throw NeonException(NeonFailure(NeonFailureKind.NO_NETWORK))
                return remote.pull(table, after, limit)
            }
        }
        val first = NeonRestoreEngine(NeonLocalStore(target), flaky, NeonSyncOptions()).run()
        assertEquals(NeonFailureKind.NO_NETWORK, first.failure?.kind)
        val second = NeonRestoreEngine(NeonLocalStore(target), flaky, NeonSyncOptions()).run()
        assertTrue(second.ok)
        assertEquals(120, dump(target, "hrSample", "ts", "ts").size)
        assertEquals(1, dump(target, "sleepSession", "startTs", "startTs").size)
    }

    @Test fun rawNightlyDataRoundTripsOnlyWhenOptedIn() = runBlocking {
        val w = source.openHelper.writableDatabase
        for (i in 0 until 20) w.execSQL(
            "INSERT INTO rrInterval (deviceId, ts, rrMs, seq, synced, ord, srcChannel, tsSuspect) VALUES (?, ?, ?, ?, 0, ?, 1, 0)",
            arrayOf(dev, day0 + i, 800 + i, i, i),
        )
        w.execSQL("INSERT INTO event (deviceId, ts, kind, payloadJSON, synced) VALUES (?, ?, 'wear', '{}', 0)", arrayOf(dev, day0))

        val off = FakeNeonRemote()
        backup(off, MemProgress())
        assertTrue(off.rows(SyncRegistry.RAW_BLOB).isEmpty())

        val on = FakeNeonRemote()
        assertTrue(backup(on, MemProgress(), NeonSyncOptions(includeRaw = true)).ok)
        assertEquals(2, on.rows(SyncRegistry.RAW_BLOB).size)

        val restored = NeonRestoreEngine(NeonLocalStore(target), on, NeonSyncOptions(includeRaw = true)).run()
        assertTrue(restored.failure.toString(), restored.ok)
        assertEquals(
            dump(source, "rrInterval", "deviceId, ts, rrMs, seq, ord, srcChannel, tsSuspect", "ts, seq"),
            dump(target, "rrInterval", "deviceId, ts, rrMs, seq, ord, srcChannel, tsSuspect", "ts, seq"),
        )
        assertEquals(1, dump(target, "event", "kind", "ts").size)
        assertNotNull(RawStream.byName("rr_interval"))
    }
}
