package com.noop.ouraviews.heartrate

import com.noop.analytics.oura.HrPoint
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.OuraSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OuraHeartRateMapperTest {

    private val start = 20_000L * 86_400L
    private val past = OuraDay(offset = 1, startTs = start, endTs = start + 86_400L, nowSec = start + 100_000L)

    private fun inputs(hr: List<HrPoint>) = OuraHeartRateInputs(
        day = past,
        nav = DayNavUi(),
        dayHr = hr,
        sleepRanges = emptyList(),
        night = null,
        nightHr = emptyList(),
        range = RestingRange.WEEK,
        restingDays = List(7) { RestingDay("d$it", null) },
    )

    @Test
    fun noHeartRate_isNoData() {
        val s = OuraHeartRateMapper.build(inputs(emptyList()))
        assertEquals(OuraScreenStatus.NO_DATA, s.status)
        assertNull(s.day)
        assertNull(s.last)
    }

    @Test
    fun aHoleInTheDayStaysAHole() {
        val hr = (0L until 600L step 60).map { HrPoint(start + it, 60) } +
            (3_600L until 4_200L step 60).map { HrPoint(start + it, 70) }
        val day = OuraHeartRateMapper.build(inputs(hr)).day!!
        assertEquals(4, day.chart.points.size)
        assertEquals(2, OuraSeries.segments(day.chart.points, day.chart.maxStep).size)
        assertEquals(60, day.minBpm)
        assertEquals(70, day.maxBpm)
    }

    @Test
    fun implausibleBeatsAreIgnored() {
        val s = OuraHeartRateMapper.build(inputs(listOf(HrPoint(start, 0), HrPoint(start + 1, 400))))
        assertNull(s.day)
        assertNull(s.last)
    }

    @Test
    fun liveBeat_needsTodayConnectedAndWorn() {
        assertEquals(60, OuraHeartRateMapper.liveBpm(true, true, true, 60))
        assertNull(OuraHeartRateMapper.liveBpm(false, true, true, 60))
        assertNull(OuraHeartRateMapper.liveBpm(true, false, true, 60))
        assertNull(OuraHeartRateMapper.liveBpm(true, true, false, 60))
        assertNull(OuraHeartRateMapper.liveBpm(true, true, true, null))
        assertNull(OuraHeartRateMapper.liveBpm(true, true, true, 0))
    }
}
