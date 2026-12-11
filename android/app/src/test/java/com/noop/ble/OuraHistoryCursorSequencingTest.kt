package com.noop.ble

import com.noop.oura.OuraHistoryDrain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * History request sequencing across passes, pinned against the 2026-12-10 Ring 5 log: every pass was
 * force-stopped at the 300 s deadline with `resume cursor unchanged 0`, because nothing but a sleep burst
 * ever fed the cursor. With anchored stored samples noted (Swift parity) the next pass resumes where the
 * last one stopped instead of re-reading the oldest records.
 */
class OuraHistoryCursorSequencingTest {
    /** Simulate one deadline-stopped pass over records at the given ring times; returns the cursor to persist. */
    private fun pass(startCursor: Long, ringTimes: List<Long>, storeSamples: Boolean): Long {
        val drain = OuraHistoryDrain()
        for (rt in ringTimes) {
            drain.noteSeenRingTime(rt)                       // every record is seen
            if (storeSamples) drain.noteStoredRingTime(rt, startCursor)   // anchored stored samples only
        }
        // Deadline hit with bytes still left: the drain is force-stopped, then the cursor is judged.
        assertFalse(drain.onSummary(bytesLeft = 1_000_000, moreData = true, elapsedSeconds = 301.0))
        return drain.resumeCursorAtDrainEnd(currentCursor = startCursor, resolvesUnderAnchor = true)
    }

    @Test
    fun withoutStoredSamplesEveryPassRestartsFromCursorZero() {
        // The bug: records are seen but none is "stored" on the Android path, so the cursor never moves.
        val first = pass(0, listOf(1_869_813, 1_870_000, 1_871_000), storeSamples = false)
        assertEquals(0L, first)
        assertEquals(0L, pass(first, listOf(1_869_813, 1_870_000, 1_871_000), storeSamples = false))
    }

    @Test
    fun withStoredSamplesEachDeadlinePassResumesWhereTheLastStopped() {
        val firstRecords = listOf(1_869_813L, 1_870_500L, 1_871_200L)
        val c1 = pass(0, firstRecords, storeSamples = true)
        assertEquals(1_871_200L, c1)
        val secondRecords = listOf(1_871_300L, 1_872_000L, 1_873_400L)
        val c2 = pass(c1, secondRecords, storeSamples = true)
        assertEquals(1_873_400L, c2)
        assertTrue("cursor must only move forward", c2 > c1)
    }

    @Test
    fun theFirstRequestOfANewPassUsesThePersistedCursorNotZero() {
        // continuationCursor derives the next request from what the ring actually served.
        val drain = OuraHistoryDrain()
        drain.noteSeenRingTime(1_871_300)
        drain.noteSeenRingTime(1_872_000)
        assertEquals(1_872_001L, drain.continuationCursor(lastRequestCursor = 1_871_200))
    }

    @Test
    fun aFlatBatchEndsTheDrainInsteadOfResendingTheSameCursor() {
        val drain = OuraHistoryDrain()
        drain.noteSeenRingTime(500)
        assertEquals(501L, drain.continuationCursor(lastRequestCursor = 100))
        // The ring then returned nothing new: no progress, so the drain stops (never a retry loop).
        assertNull(drain.continuationCursor(lastRequestCursor = 501))
    }

    @Test
    fun aStoredSampleBeforeTheResumePointFlagsARebootAndResetsToAFullPull() {
        val drain = OuraHistoryDrain()
        drain.noteSeenRingTime(900)
        drain.noteStoredRingTime(900, resumeCursorAtFetchStart = 5_000)   // predates where we resumed
        assertTrue(drain.sawPreResumeData)
        assertEquals(0L, drain.resumeCursorAtDrainEnd(currentCursor = 5_000, resolvesUnderAnchor = true))
    }

    @Test
    fun anUnanchoredStoreNeverMovesTheCursor() {
        val drain = OuraHistoryDrain()
        drain.noteSeenRingTime(7_000)
        // Not stored (no anchor): the cursor stays put even though the ring time was seen.
        assertEquals(1_000L, drain.resumeCursorAtDrainEnd(currentCursor = 1_000, resolvesUnderAnchor = true))
        drain.noteStoredRingTime(7_000, 1_000)
        assertEquals(1_000L, drain.resumeCursorAtDrainEnd(currentCursor = 1_000, resolvesUnderAnchor = false))
    }
}
