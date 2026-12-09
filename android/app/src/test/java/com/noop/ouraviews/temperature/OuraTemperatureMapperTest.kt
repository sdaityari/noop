package com.noop.ouraviews.temperature

import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.common.OuraDetailFixtures.NOW
import com.noop.ouraviews.common.OuraDetailFixtures.days
import com.noop.ouraviews.common.OuraDetailFixtures.nights
import com.noop.ouraviews.common.OuraDetailFixtures.temps
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayInputs
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.RingStatusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OuraTemperatureMapperTest {

    private val today = days.day(0, NOW)

    private fun build(count: Int, skin: Map<String, Double> = temps(nights(count))) = OuraTemperatureMapper.build(
        OuraTemperatureInputs(today, days, days.nav(today), nights(count), skin, TempRange.MONTH),
    )

    @Test
    fun noReadings_isNoData() {
        assertEquals(OuraScreenStatus.NO_DATA, build(5, emptyMap()).status)
    }

    @Test
    fun fewNights_buildTheBaselineWithoutANumber() {
        val tonight = build(3).tonight!!
        assertEquals(OuraScoreState.BUILDING_BASELINE, tonight.state)
        assertNull(tonight.deviationC)
        assertEquals(2, tonight.baselineNights)
        assertEquals(3, tonight.minNights)
        assertEquals(14, tonight.targetNights)
    }

    @Test
    fun tonightMatchesToday() {
        val n = nights(20)
        val skin = temps(n)
        val inputs = OuraTodayInputs(
            nights = n.take(15), latestNightHr = emptyList(), latestNightMotion = null,
            priorResting = emptyList(), skinTempByDay = skin, dailyLoad = emptyList(), activityToday = null,
            strainToday = null, utcOffsetSec = 0, nowSec = NOW, dayKeyOf = days::key, dateLabel = "",
            needsPairing = false, ring = RingStatusUi(),
        )
        val expected = OuraTodayMapper.tempFor(inputs, n.first()).deviationC
        assertNotNull(expected)
        assertEquals(expected!!, build(20, skin).tonight!!.deviationC!!, 1e-9)
    }

    @Test
    fun aNightWithoutAReadingIsAGapInTheBars() {
        val n = nights(20)
        val skin = temps(n) - days.key(n[2].endTs)
        val bars = build(20, skin).bars!!
        assertEquals(OuraTemperatureMapper.BAR_DAYS, bars.chart.points.size)
        assertNull(bars.chart.points[OuraTemperatureMapper.BAR_DAYS - 3].y)
    }
}
