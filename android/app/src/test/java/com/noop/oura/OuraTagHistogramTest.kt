package com.noop.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraTagHistogramTest {
    private fun p(vararg b: Int) = intArrayOf(*b)

    @Test
    fun countsEachTagAndSeparatesDecodedFromUndecoded() {
        val h = OuraTagHistogram()
        repeat(3) { h.observe(0x50, 100L + it, p(1, 2, 3, 4), eventCount = 1) }
        h.observe(0x6A, 200L, p(9, 8, 7), eventCount = 0)
        h.observe(0x6A, 201L, p(9, 8, 7, 6), eventCount = 0)

        assertEquals(5, h.total)
        assertEquals(3, h.entry(0x50)!!.count)
        assertFalse(h.entry(0x50)!!.undecoded)
        assertTrue(h.entry(0x6A)!!.undecoded)
        assertEquals(listOf(0x6A), h.undecodedTags().map { it.tag })
        assertEquals(3, h.entry(0x6A)!!.minLen)
        assertEquals(4, h.entry(0x6A)!!.maxLen)
        assertEquals(listOf(3, 4), h.entry(0x6A)!!.distinctLengths)
    }

    @Test
    fun ringTimeRangeAndPerTagRange() {
        val h = OuraTagHistogram()
        h.observe(0x41, 500L, p(), 1)
        h.observe(0x41, 300L, p(), 1)
        h.observe(0x42, 900L, p(), 1)
        assertEquals(300L, h.minRingTs)
        assertEquals(900L, h.maxRingTs)
        assertEquals(500L, h.entry(0x41)!!.firstRingTs)
        assertEquals(300L, h.entry(0x41)!!.lastRingTs)
    }

    @Test
    fun undecodedSamplesAreCappedAndTruncated() {
        val h = OuraTagHistogram()
        repeat(10) { h.observe(0x77, it.toLong(), IntArray(40) { i -> i }, 0) }
        val e = h.entry(0x77)!!
        assertEquals(OuraTagHistogram.MAX_SAMPLES, e.hexSamples.size)
        // 24 bytes of the 40, then a '+' marking the truncation.
        assertEquals(24 * 2 + 1, e.hexSamples[0].length)
        assertTrue(e.hexSamples[0].endsWith("+"))
    }

    @Test
    fun decodedRecordsAreNeverSampled() {
        val h = OuraTagHistogram()
        h.observe(0x50, 1L, p(1, 2, 3), 2)
        assertTrue(h.entry(0x50)!!.hexSamples.isEmpty())
    }

    @Test
    fun distinctTagsAreBoundedAndTheOverflowIsCounted() {
        val h = OuraTagHistogram()
        // Start above 0x19 so the redacted product-info ops are not in the range.
        for (t in 0x20 until 0x20 + OuraTagHistogram.MAX_TAGS + 5) h.observe(t, t.toLong(), p(), 1)
        assertEquals(OuraTagHistogram.MAX_TAGS, h.tags().size)
        assertEquals(5, h.untrackedRecords)
        assertEquals(OuraTagHistogram.MAX_TAGS + 5, h.total)
        assertTrue(h.summaryLine().endsWith("+5 records in untracked tags"))
    }

    @Test
    fun lengthsPerTagAreBounded() {
        val h = OuraTagHistogram()
        for (n in 0 until 30) h.observe(0x50, n.toLong(), IntArray(n), 1)
        assertEquals(OuraTagHistogram.MAX_LENGTHS, h.entry(0x50)!!.distinctLengths.size)
        assertEquals(29, h.entry(0x50)!!.maxLen)
    }

    @Test
    fun summaryLineFormat() {
        val h = OuraTagHistogram()
        assertEquals("no records", h.summaryLine())
        repeat(2) { h.observe(0x50, it.toLong(), p(1, 2, 3, 4), 1) }
        h.observe(0x6A, 5L, p(1), 0)
        h.observe(0x6A, 6L, p(1, 2), 0)
        assertEquals("0x50 x2 len4 ok | 0x6A x2 len1-2 UNDECODED", h.summaryLine())
    }

    @Test
    fun undecodedDetailLine() {
        val h = OuraTagHistogram()
        h.observe(0x6A, 10L, p(0xAB, 0xCD), 0)
        assertEquals(
            listOf("tag 0x6A x1 lengths=[2] ringTs=10..10 sample=abcd"),
            h.undecodedDetailLines(),
        )
    }

    @Test
    fun resetClearsEverything() {
        val h = OuraTagHistogram()
        h.observe(0x50, 1L, p(1), 1)
        h.reset()
        assertEquals(0, h.total)
        assertEquals(-1L, h.minRingTs)
        assertTrue(h.tags().isEmpty())
        assertEquals("no records", h.summaryLine())
        assertEquals(null, h.entry(0x50))
    }

    @Test
    fun passStatsLine() {
        val h = OuraTagHistogram()
        h.observe(0x50, 100L, p(1), 1)
        h.observe(0x50, 400L, p(1), 1)
        val s = OuraPassStats().apply { startCursor = 90L; flushSent = true }
        s.onSummary(255, 1000L)
        s.onSummary(10, 0L)
        s.onStored(300L)
        s.onStored(200L)
        assertEquals(2, s.summaries)
        assertEquals(265, s.eventsReceived)
        assertEquals(
            "Oura: pass detail - cursor 90, batches 2, events_received 265, bytes_left 1000 -> 0, " +
                "flush=sent, records 2, seen ring-time 100..400, stored up to 300",
            s.line(h),
        )
    }

    @Test
    fun rawDumpLineIsByteStable() {
        assertEquals(
            "{\"schema\":1,\"deviceId\":\"oura-x\",\"utc\":1796645546,\"iso\":\"2026-12-07T10:12:26Z\"," +
                "\"hex\":\"50020a0bff\"}",
            OuraRawDumpLine.encode("oura-x", 1796645546L, "2026-12-07T10:12:26Z", intArrayOf(0x50, 0x02, 0x0A, 0x0B, 0xFF)),
        )
    }

    @Test
    fun productInfoRepliesAreNeverCountedOrSampled() {
        val h = OuraTagHistogram()
        h.observe(0x19, 858797312L, intArrayOf(0x38, 0x30, 0x5f), eventCount = 0)
        h.observe(0x18, 1L, intArrayOf(0x38), eventCount = 0)
        h.observe(0x50, 100L, p(1), eventCount = 1)
        assertEquals(1, h.total)
        assertEquals(null, h.entry(0x19))
        assertEquals(null, h.entry(0x18))
        assertTrue(h.undecodedDetailLines().isEmpty())
        assertEquals("0x50 x1 len1 ok", h.summaryLine())
        assertEquals(100L, h.minRingTs)
        assertEquals(100L, h.maxRingTs)
    }

    @Test
    fun productInfoOpsAreRedacted() {
        assertNotNull(OuraRawDumpLine.REDACTED_OPS)
        assertTrue(0x18 in OuraRawDumpLine.REDACTED_OPS && 0x19 in OuraRawDumpLine.REDACTED_OPS)
        assertFalse(0x5D in OuraRawDumpLine.REDACTED_OPS)
    }
}
