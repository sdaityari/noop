package com.noop.ouraviews.readiness

import com.noop.analytics.oura.ReadinessConfidence
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDetailFixtures.NOW
import com.noop.ouraviews.common.OuraDetailFixtures.Source
import com.noop.ouraviews.common.OuraDetailFixtures.days
import com.noop.ouraviews.common.OuraDetailFixtures.nights
import com.noop.ouraviews.common.OuraDetailFixtures.temps
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.TodayRingKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraReadinessMapperTest {

    private fun inputs(count: Int) = runBlocking {
        val n = nights(count)
        OuraAsOf(Source(n), days, n, temps(n), maxHrBpm = 190.0).inputs(days.day(0, NOW))
    }

    private fun build(count: Int) =
        OuraReadinessMapper.build(DayNavUi(), listOf(ReadinessDay("today", OuraReadinessMapper.score(inputs(count)))))

    @Test
    fun noNights_isNoData() {
        val s = build(0)
        assertEquals(OuraScreenStatus.NO_DATA, s.status)
        assertNull(s.score)
        assertTrue(s.contributors.isEmpty())
    }

    @Test
    fun scoreMatchesTheTodayRing() {
        val i = inputs(15)
        val today = OuraTodayMapper.build(i.copy(dateLabel = "today"))
        val here = build(15).score!!.value
        assertNotNull(here)
        assertEquals(today.rings.first { it.kind == TodayRingKind.READINESS }.value, here)
    }

    @Test
    fun thereIsNoHrvContributor() {
        assertFalse(build(15).contributors.any { it.key.contains("hrv", ignoreCase = true) })
    }

    @Test
    fun lowConfidenceCountsDownToMedium() {
        val score = build(4).score!!
        assertEquals(ReadinessConfidence.LOW, score.confidence)
        assertTrue(score.nightsToMedium!! > 0)
        assertNull(build(15).score!!.nightsToMedium)
    }

    @Test
    fun aDayWithoutANightIsAGapInTheTrend() {
        val result = OuraReadinessMapper.score(inputs(15))
        val s = OuraReadinessMapper.build(DayNavUi(), listOf(ReadinessDay("a", null), ReadinessDay("b", result)))
        assertNull(s.trend!!.points.first().y)
    }
}
