package com.noop.ouraviews.insights

import com.noop.ouraviews.trends.TrendDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/*
 * Pins OuraCorrelationStats to the same arithmetic and cut-offs as the private helpers in
 * ui/InsightsScreen.kt (pearson, significanceThreshold, strengthWord). The expected r below was worked out
 * independently of the Kotlin code.
 */
class OuraCorrelationTest {

    private val xs = listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0)
    private val ys = listOf(2.0, 1.0, 4.0, 3.0, 7.0, 5.0, 8.0, 9.0, 6.0, 10.0)

    @Test
    fun pearson_matchesTheWorkedValue() {
        val c = OuraCorrelationStats.pearson(xs.zip(ys))!!
        assertEquals(0.8787878787878788, c.r, 1e-12)
        assertEquals(10, c.n)
    }

    @Test
    fun pearson_flipsSignWhenOneSideIsReversed() {
        val c = OuraCorrelationStats.pearson(xs.zip(ys.map { -it }))!!
        assertEquals(-0.8787878787878788, c.r, 1e-12)
    }

    @Test
    fun pearson_needsThreePairsAndSomeVariation() {
        assertNull(OuraCorrelationStats.pearson(listOf(1.0 to 1.0, 2.0 to 2.0)))
        assertNull(OuraCorrelationStats.pearson(listOf(1.0 to 5.0, 2.0 to 5.0, 3.0 to 5.0)))
    }

    @Test
    fun significanceThreshold_isTwoOverRootN() {
        assertEquals(1.1, OuraCorrelationStats.significanceThreshold(3), 0.0)
        assertEquals(1.0, OuraCorrelationStats.significanceThreshold(4), 1e-12)
        assertEquals(0.5, OuraCorrelationStats.significanceThreshold(16), 1e-12)
        assertEquals(0.2, OuraCorrelationStats.significanceThreshold(100), 1e-12)
    }

    @Test
    fun strength_usesTheScreensBandEdges() {
        assertEquals(CorrelationStrength.NONE, OuraCorrelationStats.strength(0.09))
        assertEquals(CorrelationStrength.WEAK, OuraCorrelationStats.strength(-0.1))
        assertEquals(CorrelationStrength.WEAK, OuraCorrelationStats.strength(0.29))
        assertEquals(CorrelationStrength.MODERATE, OuraCorrelationStats.strength(0.3))
        assertEquals(CorrelationStrength.STRONG, OuraCorrelationStats.strength(-0.5))
        assertEquals(CorrelationStrength.VERY_STRONG, OuraCorrelationStats.strength(0.7))
    }

    @Test
    fun pairs_lookOneDayAheadAndSkipGaps() {
        val days = listOf(
            TrendDay("a", 0, sleepScore = 1.0, readiness = 10.0),
            TrendDay("b", 1, sleepScore = 2.0, readiness = null),
            TrendDay("c", 2, sleepScore = null, readiness = 30.0),
            TrendDay("d", 3, sleepScore = 4.0, readiness = 40.0),
        )
        val pairs = OuraCorrelationStats.pairs(days, 1, { it.sleepScore }, { it.readiness })
        // a->b: b has no readiness. b->c: pairs 2.0 with 30.0. c->d: c has no score.
        assertEquals(listOf(2.0 to 30.0), pairs)
    }
}
