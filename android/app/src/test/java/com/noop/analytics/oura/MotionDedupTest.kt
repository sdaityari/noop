package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Test

class MotionDedupTest {
    private fun row(ts: Long, sec: Int = 10, fp: String = "a") = MotionRow(ts, sec, fp)

    @Test
    fun aCopyStoredAtASlightlyDifferentSecondIsCollapsed() {
        val out = MotionDedup.collapse(listOf(row(1000), row(1007), row(1031)))
        assertEquals(listOf(1000L), out.map { it.ts })
    }

    @Test
    fun differentPayloadsAreDifferentWindowsEvenWhenClose() {
        val out = MotionDedup.collapse(listOf(row(1000, fp = "a"), row(1010, fp = "b"), row(1020, fp = "c")))
        assertEquals(3, out.size)
    }

    @Test
    fun theSamePayloadFarApartIsKept() {
        val out = MotionDedup.collapse(listOf(row(1000), row(1000 + 301)))
        assertEquals(2, out.size)
    }

    @Test
    fun onlyEverRemovesRowsAndKeepsTimeOrder() {
        val rows = listOf(row(500, fp = "x"), row(100, fp = "y"), row(104, fp = "y"), row(300, fp = "z"))
        val out = MotionDedup.collapse(rows)
        assertEquals(listOf(100L, 300L, 500L), out.map { it.ts })
        assertEquals(listOf(10, 10, 10), MotionDedup.toWindows(out).map { it.motionSeconds })
    }

    @Test
    fun aDoubledNightHalvesBackToTheTrueMotion() {
        val real = (0 until 40).map { row(it * 30L, 9, "w$it") }
        val doubled = real + real.map { it.copy(ts = it.ts + 3) }
        assertEquals(real.size, MotionDedup.collapse(doubled).size)
    }
}
