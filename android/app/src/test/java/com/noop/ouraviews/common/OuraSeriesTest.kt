package com.noop.ouraviews.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OuraSeriesTest {

    private fun p(x: Long, y: Double?) = SeriesPoint(x, y)

    @Test
    fun segments_breakOnMissingValueAndWideStep() {
        val points = listOf(p(0, 1.0), p(1, 2.0), p(2, null), p(3, 3.0), p(7, 4.0))
        val segments = OuraSeries.segments(points, maxStep = 1)
        assertEquals(listOf(listOf(0L, 1L), listOf(3L), listOf(7L)), segments.map { s -> s.map { it.x } })
    }

    @Test
    fun nearest_isNullInsideAGap() {
        val points = listOf(p(0, 1.0), p(100, 2.0))
        assertNull(OuraSeries.nearest(points, 50, tolerance = 10))
        assertEquals(100L, OuraSeries.nearest(points, 95, tolerance = 10)?.x)
    }

    @Test
    fun yBounds_handlesEmptyFlatAndZeroAnchored() {
        assertNull(OuraSeries.yBounds(emptyList(), includeZero = false))
        assertEquals(59.0 to 61.0, OuraSeries.yBounds(listOf(60.0, 60.0), includeZero = false))
        assertEquals(-0.5 to 0.0, OuraSeries.yBounds(listOf(-0.5), includeZero = true))
        assertEquals(0.0 to 1.0, OuraSeries.yBounds(listOf(0.0), includeZero = true))
    }

    @Test
    fun bucketMedians_leaveEmptyBucketsOut() {
        val samples = listOf(10L to 50, 20L to 70, 30L to 60, 900L to 80, 901L to 90)
        val buckets = OuraSeries.bucketMedians(samples, originTs = 0, bucketSec = 300)
        assertEquals(listOf(p(0, 60.0), p(900, 85.0)), buckets)
    }
}
