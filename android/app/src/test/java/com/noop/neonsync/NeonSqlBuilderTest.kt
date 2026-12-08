package com.noop.neonsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeonSqlBuilderTest {

    @Test fun createTableHasCompositePrimaryKey() {
        val sql = NeonSqlBuilder.createTable(SyncRegistry.HR_SAMPLE)
        assertTrue(sql.startsWith("CREATE TABLE IF NOT EXISTS noop.hr_sample"))
        assertTrue(sql.contains("device_id text NOT NULL"))
        assertTrue(sql.contains("ts bigint NOT NULL"))
        assertTrue(sql.contains("PRIMARY KEY (device_id, ts)"))
    }

    @Test fun upsertIsOneIdempotentStatementWithOneParameter() {
        val sql = NeonSqlBuilder.upsert(SyncRegistry.HR_SAMPLE)
        assertEquals(
            "INSERT INTO noop.hr_sample (device_id, ts, bpm) " +
                "SELECT x.device_id, x.ts, x.bpm FROM jsonb_to_recordset(\$1::jsonb) AS x(device_id text, ts bigint, bpm integer) " +
                "ON CONFLICT (device_id, ts) DO UPDATE SET bpm = EXCLUDED.bpm",
            sql,
        )
        assertFalse(sql.contains("\$2"))
    }

    @Test fun rawBlobDecodesBase64OnUpload() {
        val sql = NeonSqlBuilder.upsert(SyncRegistry.RAW_BLOB)
        assertTrue(sql.contains("decode(x.payload, 'base64')"))
        assertTrue(sql.contains("payload text"))
    }

    @Test fun pullIsKeysetPagedInKeyOrder() {
        val first = NeonSqlBuilder.pull(SyncRegistry.HR_SAMPLE, hasAfter = false, limit = 500)
        assertEquals("SELECT device_id, ts, bpm FROM noop.hr_sample ORDER BY device_id, ts LIMIT 500", first)
        val next = NeonSqlBuilder.pull(SyncRegistry.HR_SAMPLE, hasAfter = true, limit = 500)
        assertTrue(next.contains("WHERE (device_id, ts) > (\$1::text, \$2::bigint)"))
    }

    @Test fun dailyMetricCarriesTheScoringVersionAsLastColumn() {
        val columns = SyncRegistry.DAILY_METRIC.columns
        assertEquals(SyncRegistry.SCORING_VERSION_COLUMN, columns.last().remote)
        assertTrue(columns.last().remoteOnly)
    }

    @Test fun registryInvariants() {
        for (table in SyncRegistry.ALL) {
            val names = table.columns.map { it.remote }
            assertEquals("duplicate column in ${table.remote}", names.size, names.toSet().size)
            val localOnly = table.columns.dropWhile { !it.remoteOnly }
            assertTrue("remote-only columns must come last in ${table.remote}", localOnly.all { it.remoteOnly })
            assertTrue(table.keys.none { it.remoteOnly })
            assertTrue(table.keys.isNotEmpty())
        }
    }

    @Test fun noSecretOrExcludedColumnIsEverMirrored() {
        val forbidden = listOf("mac", "key", "auth", "secret", "token", "password", "installkey")
        for (table in SyncRegistry.ALL) for (c in table.columns) {
            val lower = c.local.lowercase() + " " + c.remote.lowercase()
            for (f in forbidden) {
                // `key` is the metricSeries series name, mapped to series_key; it is not a credential.
                if (f == "key" && table === SyncRegistry.METRIC_SERIES) continue
                assertFalse("${table.remote}.${c.remote} looks like a secret", lower.contains(f))
            }
        }
        val mirrored = SyncRegistry.ALL.map { it.remote }.toSet()
        assertFalse("ppg_hr_sample" in mirrored)
        assertFalse("step_sample" in mirrored)
    }

    @Test fun onlyTheRoutePolylineIsLocationSensitive() {
        val sensitive = SyncRegistry.ALL.flatMap { t -> t.columns.filter { it.locationSensitive }.map { "${t.remote}.${it.remote}" } }
        assertEquals(listOf("workout.route_polyline"), sensitive)
        assertEquals(OptIn.LOCATION, SyncRegistry.FIND_RING_LOCATION.optIn)
        assertEquals(OptIn.RAW, SyncRegistry.RAW_BLOB.optIn)
    }

    @Test fun schemaStatementsCoverEveryTable() {
        assertEquals(SyncRegistry.ALL.size, NeonSchema.statements().size)
    }
}
