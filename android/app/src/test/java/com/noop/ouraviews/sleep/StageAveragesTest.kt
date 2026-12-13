package com.noop.ouraviews.sleep

import com.noop.analytics.oura.SleepSegment
import com.noop.analytics.oura.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StageAveragesTest {
    private fun night(deepMin: Int, lightMin: Int) = listOf(
        SleepSegment(0, deepMin * 60L, SleepStage.DEEP),
        SleepSegment(deepMin * 60L, (deepMin + lightMin) * 60L, SleepStage.LIGHT),
    )

    @Test fun fewerThanThreeUsableNightsGivesNoAverage() {
        assertNull(StageAverages.compute(listOf(night(60, 300), night(70, 280))))
        assertNull(StageAverages.compute(listOf(night(60, 300), night(70, 280), emptyList())))
    }

    @Test fun averagesOverUsableNightsOnly() {
        val avg = StageAverages.compute(listOf(night(60, 300), emptyList(), night(90, 330), night(30, 270)))
        assertNotNull(avg)
        assertEquals(3, avg!!.nights)
        assertEquals(60.0, avg.deepMin, 1e-9)
        assertEquals(300.0, avg.lightMin, 1e-9)
        assertEquals(0.0, avg.remMin, 1e-9)
    }

    @Test fun onlyTheNewestFourteenNightsCount() {
        val nights = List(20) { i -> if (i < 14) night(60, 300) else night(600, 300) }
        assertEquals(60.0, StageAverages.compute(nights)!!.deepMin, 1e-9)
    }

    @Test fun deltaIsRoundedAndNullWithoutAverage() {
        assertEquals(12, StageAverages.deltaMin(72.4, 60.0))
        assertEquals(-5, StageAverages.deltaMin(55.0, 60.0))
        assertNull(StageAverages.deltaMin(55.0, null))
    }
}
