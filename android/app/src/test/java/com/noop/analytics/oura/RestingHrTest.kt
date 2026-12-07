package com.noop.analytics.oura

import com.noop.analytics.oura.OuraFixtures.T0
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestingHrTest {

    private val start = T0
    private val end = T0 + 8 * 3600L          // 96 five-minute buckets
    private val bucket = ScoringConfig.RestingHr.bucketSec

    /** One sample a minute: [base] bpm everywhere, [dip] bpm inside buckets dipFrom..dipTo. */
    private fun night(base: Int, dip: Int, dipFrom: Int, dipTo: Int): List<HrPoint> =
        OuraFixtures.hrSeries(start, end, 60) { t ->
            val b = ((t - start) / bucket).toInt()
            if (b in dipFrom..dipTo) dip else base
        }

    @Test
    fun goodNight_sustainedDipSetsRestingAndLowest() {
        val r = RestingHr.compute(RestingHrInput(start, end, night(60, 50, 40, 52)))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(50.0, r.lowestHr!!, 1e-9)
        assertEquals(50.0, r.restingHr!!, 1e-9)
        assertEquals(start + 40 * bucket, r.lowestHrTs)            // earliest bucket wins a tie
        // The winning 30-minute window starts two buckets early: 4 of its 6 buckets are at 50, so its median is 50.
        assertEquals(start + 38 * bucket, r.restingHrStartTs)
        assertEquals(1.0, r.coverage, 1e-9)
        assertEquals(96, r.totalBuckets)
        assertEquals("", r.note)
        assertEquals(ScoringConfig.VERSION, r.configVersion)
    }

    @Test
    fun aLoneShortDip_isLowestButNotResting() {
        val r = RestingHr.compute(RestingHrInput(start, end, night(60, 45, 30, 30)))
        assertEquals(45.0, r.lowestHr!!, 1e-9)
        assertEquals(60.0, r.restingHr!!, 1e-9)      // one 5-minute bucket is not sustained
    }

    @Test
    fun aSingleNoisySample_cannotBeTheMinimum() {
        val hr = night(58, 58, 0, 0).toMutableList()
        val i = hr.indexOfFirst { it.ts >= start + 70 * bucket }
        hr[i] = HrPoint(hr[i].ts, 35)                              // spike in a bucket of five samples
        val r = RestingHr.compute(RestingHrInput(start, end, hr))
        assertEquals(58.0, r.lowestHr!!, 1e-9)
        assertEquals(58.0, r.restingHr!!, 1e-9)
    }

    @Test
    fun thinCoverage_reportsNothingAndSaysWhy() {
        val sparse = night(55, 55, 0, 0).filter { ((it.ts - start) / bucket) % 5 < 2 }   // 2 of every 5 buckets
        val r = RestingHr.compute(RestingHrInput(start, end, sparse))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
        assertNull(r.restingHr)
        assertNull(r.lowestHr)
        assertTrue(r.coverage < ScoringConfig.RestingHr.minCoverage)
        assertTrue(r.note.contains("coverage"))
    }

    @Test
    fun gapsAreNotInterpolated_fourOfSixBucketsIsEnough() {
        // Buckets present 4 on, 2 off, repeating: coverage 2/3, every 30-minute run has 4 or 5 present.
        val gappy = night(60, 60, 0, 0).filter { ((it.ts - start) / bucket) % 6 < 4 }
        val r = RestingHr.compute(RestingHrInput(start, end, gappy))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(60.0, r.restingHr!!, 1e-9)
        assertTrue(r.coverage in 0.6..0.7)
    }

    @Test
    fun coveragePassesButNoSustainedRun_givesLowestOnly() {
        // 50% of buckets, alternating: every 6-bucket run holds only 3.
        val alt = night(60, 60, 0, 0).filter { ((it.ts - start) / bucket) % 2 == 0L }
        val r = RestingHr.compute(RestingHrInput(start, end, alt))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertNotNull(r.lowestHr)
        assertNull(r.restingHr)
        assertNull(r.restingHrStartTs)
        assertTrue(r.note.isNotEmpty())
    }

    @Test
    fun implausibleAndOutOfWindowSamplesAreDropped() {
        val hr = night(60, 60, 0, 0) + listOf(
            HrPoint(start + 100, 10), HrPoint(start + 200, 250), HrPoint(start - 600, 40), HrPoint(end + 600, 40),
        )
        val r = RestingHr.compute(RestingHrInput(start, end, hr))
        assertEquals(60.0, r.lowestHr!!, 1e-9)
    }

    @Test
    fun missingData_isNoData() {
        val none = RestingHr.compute(RestingHrInput(start, end, emptyList()))
        assertEquals(OuraScoreState.NO_DATA_YET, none.state)
        assertNull(none.restingHr)
        val badWindow = RestingHr.compute(RestingHrInput(end, start, night(60, 60, 0, 0)))
        assertEquals(OuraScoreState.NO_DATA_YET, badWindow.state)
        assertEquals(0, badWindow.totalBuckets)
    }

    @Test
    fun shortNight_usesItsOwnBucketCount() {
        val e = start + 4 * 3600L      // 48 buckets, fully covered
        val hr = OuraFixtures.hrSeries(start, e, 60) { 62 }
        val r = RestingHr.compute(RestingHrInput(start, e, hr))
        assertEquals(48, r.totalBuckets)
        assertEquals(62.0, r.restingHr!!, 1e-9)
    }
}
