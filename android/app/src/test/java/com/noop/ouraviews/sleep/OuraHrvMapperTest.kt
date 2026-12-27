package com.noop.ouraviews.sleep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OuraHrvMapperTest {
    // UTC day key, same shape as AnalyticsEngine.dayString for offset 0.
    private val dayKey: (Long) -> String = { ts ->
        java.time.Instant.ofEpochSecond(ts).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
    }
    private val t0 = java.time.LocalDateTime.of(2026, 12, 11, 1, 0).toEpochSecond(java.time.ZoneOffset.UTC)

    private fun run(start: Long, vararg rmssd: Int) =
        rmssd.mapIndexed { i, r -> HrvBucket(start + i * 300L, r, 60 + i % 3) }

    @Test fun parsesPayloadAndRejectsMissingOrZeroFields() {
        assertEquals(HrvBucket(10, 42, 61), OuraHrvMapper.parse(10, """{"hr_bpm":61,"pair_index":0,"rmssd_ms":42}"""))
        assertNull(OuraHrvMapper.parse(10, """{"hr_bpm":61}"""))
        assertNull(OuraHrvMapper.parse(10, """{"hr_bpm":0,"rmssd_ms":40}"""))
        assertNull(OuraHrvMapper.parse(10, "not json"))
    }

    @Test fun averagesRangeAndBoundsOfAWholeNight() {
        val n = OuraHrvMapper.nights(run(t0, 30, 40, 50, 60), dayKey).single()
        assertEquals("2026-12-11", n.dayKey)
        assertEquals(45, n.avgRmssdMs)
        assertEquals(30, n.minRmssdMs)
        assertEquals(60, n.maxRmssdMs)
        assertEquals(4, n.count)
        assertEquals(t0, n.startTs)
        assertEquals(t0 + 4 * 300L, n.endTs)
    }

    @Test fun aRunCrossingMidnightBelongsToTheWakeDay() {
        val evening = java.time.LocalDateTime.of(2026, 12, 10, 23, 30).toEpochSecond(java.time.ZoneOffset.UTC)
        val n = OuraHrvMapper.nights(run(evening, *IntArray(12) { 40 + it }), dayKey)
        assertEquals(listOf("2026-12-11"), n.map { it.dayKey })
        assertEquals(12, n.single().count)
    }

    @Test fun strayDaytimeBucketIsDroppedAsASeparateRun() {
        val stray = HrvBucket(t0 + 10 * 3_600L, 31, 79)
        val n = OuraHrvMapper.nights(run(t0, 40, 50, 60, 70) + stray, dayKey).single()
        assertEquals(4, n.count)
        assertEquals(55, n.avgRmssdMs)
    }

    @Test fun tooFewBucketsIsNotANight() {
        assertEquals(emptyList<OuraHrvNight>(), OuraHrvMapper.nights(run(t0, 40, 50), dayKey))
    }

    @Test fun newestFirstAndLookupByDay() {
        val d1 = run(t0, 40, 40, 40)
        val d2 = run(t0 + 86_400L, 60, 60, 60)
        val n = OuraHrvMapper.nights(d1 + d2, dayKey)
        assertEquals(listOf("2026-12-12", "2026-12-11"), n.map { it.dayKey })
        assertEquals(60, OuraHrvMapper.forDay(n, "2026-12-12")!!.avgRmssdMs)
        assertNull(OuraHrvMapper.forDay(n, "2026-12-01"))
    }

    @Test fun duplicateTimestampsCountOnce() {
        val rows = run(t0, 40, 50, 60)
        assertEquals(3, OuraHrvMapper.nights(rows + rows, dayKey).single().count)
    }

    @Test fun clipDropsBucketsOutsideTheSleepWindowAndRecomputes() {
        val n = OuraHrvMapper.nights(run(t0, 30, 40, 50, 80, 90), dayKey).single().copy(computed = true)
        val c = OuraHrvMapper.clip(n, t0, t0 + 3 * 300L)!!
        assertEquals(3, c.count)
        assertEquals(40, c.avgRmssdMs)
        assertEquals(50, c.maxRmssdMs)
        assertEquals(t0 + 3 * 300L, c.endTs)
        assertEquals(true, c.computed)
        assertNull(OuraHrvMapper.clip(n, t0, t0 + 2 * 300L))
    }
}

