package com.noop.ouraviews.home

import com.noop.ouraviews.trends.OuraTrendLoad
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.TrendDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraHomeMapperTest {

    private val now = 1_800_000_000L

    /** 90 oldest-first days; the last one is today. */
    private fun series(block: (Int) -> TrendDay) =
        OuraTrendLoad.Ready(OuraTrendSeries(List(90) { block(it) }))

    private val full = series { i ->
        TrendDay("d$i", now - (89 - i) * 86_400L, sleepScore = 80.0, readiness = 70.0, restingHr = 55.0,
            tempDevC = 0.2, timeAsleepMin = 420.0, spo2Pct = 96.4)
    }

    private fun extras(
        hr: List<Pair<Long, Int>> = listOf(now - 600 to 64),
        battery: List<Pair<Long, Int>> = listOf(now - 600 to 71),
        kcal: Map<String, Double> = mapOf("d89" to 1844.4),
    ) = HomeExtrasLoad.Ready(
        HomeExtras(now, "d89", hr, battery, kcal, mapOf("d88" to 34.1, "d89" to 34.4), now - 300 to 63),
    )

    private fun build(
        range: HomeRange = HomeRange.D7,
        spo2On: Boolean = true,
        series: OuraTrendLoad = full,
        extras: HomeExtrasLoad = extras(),
        live: Int? = null,
    ) = OuraHomeMapper.build(OuraHomeInputs(range, spo2On, live, series, extras))

    @Test
    fun alwaysReturnsTheSixTrendsInOrder() {
        assertEquals(HomeTrendMetric.entries, build().trends.map { it.metric })
        assertEquals(HomeTrendMetric.entries, build(series = OuraTrendLoad.Loading, extras = HomeExtrasLoad.Loading).trends.map { it.metric })
    }

    @Test
    fun rangeChangesOnlyRefilter() {
        val w = build(HomeRange.D7).trend(HomeTrendMetric.SLEEP)!!
        val m = build(HomeRange.D30).trend(HomeTrendMetric.SLEEP)!!
        assertEquals(7, w.requestedDays)
        assertEquals(7, w.chart!!.points.size)
        assertEquals(30, m.requestedDays)
        assertEquals(30, m.chart!!.points.size)
    }

    @Test
    fun nightlyMetricsHaveNo24hTrendButHeartRateAndBatteryDo() {
        val h = build(HomeRange.H24)
        for (m in listOf(HomeTrendMetric.SPO2, HomeTrendMetric.CALORIES, HomeTrendMetric.TEMP_DEVIATION, HomeTrendMetric.SLEEP)) {
            assertEquals(m.name, HomeTrendStatus.NEEDS_LONGER_RANGE, h.trend(m)!!.status)
            assertNull(m.name, h.trend(m)!!.chart)
        }
        assertEquals(HomeTrendStatus.READY, h.trend(HomeTrendMetric.HEART_RATE)!!.status)
        assertEquals(false, h.trend(HomeTrendMetric.HEART_RATE)!!.showsResting)
        assertEquals(HomeTrendStatus.READY, h.trend(HomeTrendMetric.BATTERY)!!.status)
    }

    @Test
    fun heartRateTrendIsRestingOnLongerRanges() {
        val t = build(HomeRange.D30).trend(HomeTrendMetric.HEART_RATE)!!
        assertTrue(t.showsResting)
        assertEquals(55.0, t.latest!!, 0.0)
    }

    @Test
    fun gapsStayGapsAndCountsAreHonest() {
        val gappy = series { i ->
            TrendDay("d$i", now - (89 - i) * 86_400L, sleepScore = if (i % 2 == 0) 80.0 else null)
        }
        val t = build(HomeRange.D30, series = gappy).trend(HomeTrendMetric.SLEEP)!!
        val chart = t.chart!!
        assertEquals(chart.points.count { it.y != null }, t.daysWithValue)
        assertTrue(chart.points.any { it.y == null })
        assertEquals(30, t.dayStartTs.size)
    }

    @Test
    fun emptyRangeIsNoDataNotAFlatLine() {
        val none = series { i -> TrendDay("d$i", now - (89 - i) * 86_400L) }
        val t = build(HomeRange.D7, series = none).trend(HomeTrendMetric.SLEEP)!!
        assertEquals(HomeTrendStatus.NO_DATA, t.status)
        assertNull(t.latest)
    }

    @Test
    fun spo2IsOffInSettingsWhenTheToggleIsOffAndNeverCarriesAValue() {
        val s = build(spo2On = false)
        assertEquals(HomeSpo2Availability.OFF, s.spo2.availability)
        assertNull(s.spo2.percent)
        assertEquals(HomeTrendStatus.OFF_IN_SETTINGS, s.trend(HomeTrendMetric.SPO2)!!.status)
    }

    @Test
    fun spo2TileUsesTheNewestNightAndIsNoDataWhenThereIsNone() {
        val on = build()
        assertEquals(HomeSpo2Availability.AVAILABLE, on.spo2.availability)
        assertEquals(96, on.spo2.percent)
        val none = series { i -> TrendDay("d$i", now - (89 - i) * 86_400L, sleepScore = 80.0) }
        assertEquals(HomeSpo2Availability.NO_DATA, build(series = none).spo2.availability)
    }

    @Test
    fun caloriesAreOnlyWhatIsStoredAndNullOtherwise() {
        assertEquals(1844, build().kcalToday)
        assertNull(build(extras = extras(kcal = emptyMap())).kcalToday)
        val t = build(HomeRange.D7, extras = extras(kcal = emptyMap())).trend(HomeTrendMetric.CALORIES)!!
        assertEquals(HomeTrendStatus.NO_DATA, t.status)
    }

    @Test
    fun noSleepDataStillBuildsTheRestOfTheHome() {
        val noSleep = series { i ->
            TrendDay("d$i", now - (89 - i) * 86_400L, tempDevC = null, sleepScore = null, restingHr = null, spo2Pct = null)
        }
        val s = build(series = noSleep)
        assertEquals(HomeTrendStatus.NO_DATA, s.trend(HomeTrendMetric.SLEEP)!!.status)
        assertEquals(HomeTrendStatus.READY, s.trend(HomeTrendMetric.BATTERY)!!.status)
        assertNull(s.restingHr)
        assertEquals(63, s.lastBpm)
    }

    @Test
    fun loadingAndFailedAreNotMistakenForEmpty() {
        val loading = build(series = OuraTrendLoad.Loading, extras = HomeExtrasLoad.Loading)
        assertEquals(HomeTrendStatus.LOADING, loading.trend(HomeTrendMetric.SLEEP)!!.status)
        assertEquals(HomeTrendStatus.LOADING, loading.trend(HomeTrendMetric.BATTERY)!!.status)
        assertEquals(HomeSpo2Availability.LOADING, loading.spo2.availability)
        val failed = build(series = OuraTrendLoad.Failed, extras = HomeExtrasLoad.Failed)
        assertEquals(HomeTrendStatus.FAILED, failed.trend(HomeTrendMetric.SLEEP)!!.status)
        assertEquals(HomeTrendStatus.FAILED, failed.trend(HomeTrendMetric.BATTERY)!!.status)
    }

    @Test
    fun liveRateIsKeptSeparateFromTheLastBankedOne() {
        val s = build(live = 72)
        assertEquals(72, s.liveBpm)
        assertEquals(63, s.lastBpm)
        assertNotNull(s.lastBpmTs)
        assertNull(build().liveBpm)
    }

    @Test
    fun restingHeartRateTileIsTheNewestNightWithAValue() {
        val s = series { i ->
            TrendDay("d$i", now - (89 - i) * 86_400L, restingHr = if (i == 88) 52.4 else null)
        }
        val r = build(series = s).restingHr!!
        assertEquals(52, r.bpm)
        assertEquals(now - 86_400L, r.dayStartTs)
    }

    @Test
    fun skinTempAbsoluteIsTheNewestStoredNight() {
        assertEquals(34.4, build().skinTempAbsC!!, 0.0)
    }
}
