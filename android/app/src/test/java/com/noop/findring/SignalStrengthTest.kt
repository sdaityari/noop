package com.noop.findring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalStrengthTest {

    @Test fun bandBoundaries() {
        assertEquals(Strength.VERY_STRONG, rssiToStrength(-60))
        assertEquals(Strength.VERY_STRONG, rssiToStrength(-30))
        assertEquals(Strength.STRONG, rssiToStrength(-61))
        assertEquals(Strength.STRONG, rssiToStrength(-75))
        assertEquals(Strength.WEAK, rssiToStrength(-76))
        assertEquals(Strength.WEAK, rssiToStrength(-100))
    }

    @Test fun segmentsMatchConfig() {
        assertEquals(4, Strength.VERY_STRONG.segments)
        assertEquals(3, Strength.STRONG.segments)
        assertEquals(1, Strength.WEAK.segments)
        assertTrue(Strength.entries.all { it.segments <= FindRingConfig.BAR_SEGMENTS })
    }

    @Test fun usableRssi() {
        assertTrue(isUsableRssi(-1)); assertTrue(isUsableRssi(-127))
        assertFalse(isUsableRssi(0)); assertFalse(isUsableRssi(127)); assertFalse(isUsableRssi(-128))
    }

    @Test fun smootherEmptyIsNull() = assertNull(RssiSmoother().current())

    @Test fun smootherAveragesAndRounds() {
        val s = RssiSmoother(5)
        assertEquals(-60, s.add(-60))
        assertEquals(-60, s.add(-61)) // Math.round(-60.5) rounds half toward +infinity
    }

    @Test fun smootherWindowDropsOldest() {
        val s = RssiSmoother(5)
        repeat(5) { s.add(-90) }
        repeat(5) { s.add(-50) }
        assertEquals(-50, s.current())
    }

    @Test fun smootherIgnoresUnusable() {
        val s = RssiSmoother(5)
        s.add(-70)
        assertEquals(-70, s.add(127))
        assertEquals(-70, s.add(0))
    }

    @Test fun smootherResetClears() {
        val s = RssiSmoother(5)
        s.add(-70); s.reset()
        assertNull(s.current())
    }
}
