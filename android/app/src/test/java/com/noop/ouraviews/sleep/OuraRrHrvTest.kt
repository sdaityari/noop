package com.noop.ouraviews.sleep

import com.noop.data.RrInterval
import org.junit.Assert.assertEquals
import org.junit.Test

class OuraRrHrvTest {
    private val t0 = 1_800_000_000L

    private fun beats(n: Int, vararg cycle: Int) = List(n) { RrInterval("d", t0 + it, cycle[it % cycle.size]) }

    @Test
    fun alternatingBeatsGiveTheirDifferenceAsRmssd() {
        assertEquals(listOf(HrvBucket(t0, 40, 58)), OuraRrHrv.buckets(beats(200, 1000, 1040), t0))
    }

    @Test
    fun tooFewPairsGiveNoBucket() {
        assertEquals(emptyList<HrvBucket>(), OuraRrHrv.buckets(beats(20, 1000, 1040), t0))
    }

    @Test
    fun moreBeatTimeThanTheBucketHoldsIsDropped() {
        assertEquals(emptyList<HrvBucket>(), OuraRrHrv.buckets(beats(290, 1500, 1540), t0))
    }
}
