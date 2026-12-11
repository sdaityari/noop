package com.noop.ouraviews.home

import com.noop.ouraviews.today.TodayRingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAccordionTest {

    @Test
    fun startsCollapsed() {
        val s = RingAccordionState()
        assertNull(s.open)
        TodayRingKind.entries.forEach { assertFalse(s.isOpen(it)) }
        assertEquals(RingAccordionState.NONE, s.code)
    }

    @Test
    fun tappingARingOpensIt() {
        val s = RingAccordionState().onTap(TodayRingKind.SLEEP)
        assertTrue(s.isOpen(TodayRingKind.SLEEP))
        assertFalse(s.isOpen(TodayRingKind.READINESS))
        assertFalse(s.isOpen(TodayRingKind.ACTIVITY))
    }

    @Test
    fun tappingTheOpenRingCollapsesIt() {
        for (kind in TodayRingKind.entries) {
            val s = RingAccordionState().onTap(kind).onTap(kind)
            assertNull(s.open)
        }
    }

    @Test
    fun tappingAnotherRingSwitchesAndKeepsOnlyOneOpen() {
        var s = RingAccordionState().onTap(TodayRingKind.SLEEP)
        s = s.onTap(TodayRingKind.ACTIVITY)
        assertEquals(1, TodayRingKind.entries.count { s.isOpen(it) })
        assertTrue(s.isOpen(TodayRingKind.ACTIVITY))
        s = s.onTap(TodayRingKind.READINESS)
        assertEquals(1, TodayRingKind.entries.count { s.isOpen(it) })
        assertTrue(s.isOpen(TodayRingKind.READINESS))
    }

    @Test
    fun anyTapSequenceNeverOpensMoreThanOne() {
        val taps = listOf(0, 1, 1, 2, 0, 0, 2, 1, 2, 2, 0)
        var s = RingAccordionState()
        for (t in taps) {
            s = s.onTap(TodayRingKind.entries[t])
            assertTrue(TodayRingKind.entries.count { s.isOpen(it) } <= 1)
        }
    }

    @Test
    fun savedCodeRoundTripsAndBadCodesRestoreCollapsed() {
        for (kind in TodayRingKind.entries) {
            assertEquals(RingAccordionState(kind), RingAccordionState.fromCode(RingAccordionState(kind).code))
        }
        assertEquals(RingAccordionState(), RingAccordionState.fromCode(RingAccordionState.NONE))
        assertEquals(RingAccordionState(), RingAccordionState.fromCode(99))
        assertEquals(RingAccordionState(), RingAccordionState.fromCode(-7))
    }
}
