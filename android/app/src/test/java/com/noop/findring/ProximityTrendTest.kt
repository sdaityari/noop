package com.noop.findring

import org.junit.Assert.assertEquals
import org.junit.Test

class ProximityTrendTest {
    @Test fun strongerThanAverageIsCloser() {
        assertEquals(ProximityTrend.CLOSER, proximityTrend(-60, -65))
        assertEquals(ProximityTrend.CLOSER, proximityTrend(-62, -65)) // exactly +3
    }

    @Test fun weakerThanAverageIsFarther() {
        assertEquals(ProximityTrend.FARTHER, proximityTrend(-70, -65))
        assertEquals(ProximityTrend.FARTHER, proximityTrend(-68, -65)) // exactly -3
    }

    @Test fun withinThresholdIsSteady() {
        assertEquals(ProximityTrend.STEADY, proximityTrend(-65, -65))
        assertEquals(ProximityTrend.STEADY, proximityTrend(-63, -65)) // +2
        assertEquals(ProximityTrend.STEADY, proximityTrend(-67, -65)) // -2
        assertEquals(ProximityTrend.STEADY, proximityTrend(-47, -49)) // the sample screenshot
    }
}
