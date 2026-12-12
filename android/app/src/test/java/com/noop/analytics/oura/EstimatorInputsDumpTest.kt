package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatorInputsDumpTest {
    @Test
    fun theDumpCarriesCountsPerEpochAndNoIdentifiers() {
        val s = 1_800_000_000L
        val hr = listOf(HrPoint(s + 10, 60), HrPoint(s + 20, 64), HrPoint(s + 310, 70))
        val raw = listOf(MotionRow(s + 5, 8, "p"), MotionRow(s + 9, 8, "p"))
        val col = listOf(MotionWindow(s + 5, 8))
        val j = EstimatorInputsDump.json(s, s + 600, hr, raw, col, "LL")
        assertTrue(j.contains("\"hrCountPerEpoch\":[2, 1]"))
        assertTrue(j.contains("\"motionSecPerEpochRaw\":[16, 0]"))
        assertTrue(j.contains("\"motionSecPerEpochDedup\":[8, 0]"))
        assertTrue(j.contains("\"motionRowsRaw\":2,\"motionRowsAfterDedup\":1"))
        assertTrue(j.contains("\"stages\":\"LL\""))
        assertTrue(!j.contains("deviceId"))
    }

    @Test
    fun letters() {
        val segs = listOf(
            SleepSegment(0, 600, SleepStage.WAKE),
            SleepSegment(600, 1200, SleepStage.REM),
        )
        assertEquals("WWRR", EstimatorInputsDump.stageLetters(segs))
    }
}
