package com.noop.ouraviews.activity

import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDetailFixtures.NOW
import com.noop.ouraviews.common.OuraDetailFixtures.days
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OuraActivityMapperTest {

    private val today = days.day(0, NOW)

    private fun estimate(motion: List<MotionWindow>, hr: List<HrPoint>) = OuraTodayMapper.activityFor(
        dayStartTs = today.startTs, dayEndTs = NOW, sleepRanges = emptyList(),
        motion = motion, hr = hr, restingHrBpm = 55.0, maxHrBpm = 190.0, met = emptyList(),
    )

    private fun build(motion: List<MotionWindow>, hr: List<HrPoint>, effort: Double? = null) =
        estimate(motion, hr).let { e ->
            OuraActivityMapper.build(
                OuraActivityInputs(
                    day = today, nav = DayNavUi(), estimate = e, motion = motion, hr = hr,
                    sleepRanges = emptyList(), effort = effort, activeKcal = null,
                    trend = listOf(
                        ActivityTrendDay("yesterday", estimate(emptyList(), emptyList())),
                        ActivityTrendDay("today", e),
                    ),
                ),
            )
        }

    @Test
    fun nothingRecorded_isNoData() {
        val s = build(emptyList(), emptyList())
        assertEquals(OuraScreenStatus.NO_DATA, s.status)
        assertNull(s.day)
        assertNull(s.trend)
    }

    @Test
    fun storedEffortAloneShowsNoMovementFigures() {
        val s = build(emptyList(), emptyList(), effort = 42.4)
        assertEquals(OuraScreenStatus.READY, s.status)
        assertEquals(42, s.day!!.effort)
        assertNull(s.day!!.hrLoad)
        assertNull(s.inactivity)
        assertNull(s.hourly)
    }

    @Test
    fun missingDaysAndHoursAreGapsNotZeros() {
        val from = today.startTs + 9 * 3_600L
        val motion = (0L until 1_800L step 60).map { MotionWindow(from + it, 40) }
        val hr = (0L until 1_800L step 60).map { HrPoint(from + it, 110) }
        val s = build(motion, hr)
        assertNotNull(s.day)
        assertNull(s.trend!!.activeMinutes.points[0].y)
        assertNull(s.trend!!.hrLoad.points[0].y)
        assertNull(s.hourly!!.motion.points[0].y)
        assertNotNull(s.hourly!!.motion.points[9].y)
    }
}
