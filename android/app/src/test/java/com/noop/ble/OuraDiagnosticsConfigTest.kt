package com.noop.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraDiagnosticsConfigTest {
    @Test
    fun defaultsAreReadOnlyEvidenceOnAndRawCaptureOff() {
        val c = OuraCadenceConfig()
        assertTrue(c.tagHistogramLogging)
        assertTrue(c.sendFlushBuffer)
        assertFalse(c.rawCapture)
        assertFalse(c.estimatedHypnogram)
    }

    @Test
    fun theEstimatedHypnogramSurvivesSanitizing() {
        assertTrue(OuraCadenceConfig(estimatedHypnogram = true).sanitized().estimatedHypnogram)
    }

    @Test
    fun sanitizingKeepsTheDiagnosticSwitches() {
        val c = OuraCadenceConfig(tagHistogramLogging = false, sendFlushBuffer = false, rawCapture = true).sanitized()
        assertFalse(c.tagHistogramLogging)
        assertFalse(c.sendFlushBuffer)
        assertTrue(c.rawCapture)
    }

    @Test
    fun flushOnFirstPassIsTheProbeWithAFlushedPassToFollow() {
        val p = OuraFlushPolicy.plan(sendFlushBuffer = true, probePending = true)
        assertEquals(OuraFlushPolicy.Plan(skipFlush = true, probePass = true), p)
    }

    @Test
    fun flushOnLaterPassesSendsFlushWithNoProbe() {
        assertEquals(
            OuraFlushPolicy.Plan(skipFlush = false, probePass = false),
            OuraFlushPolicy.plan(sendFlushBuffer = true, probePending = false),
        )
    }

    @Test
    fun flushOffNeverSendsAndNeverProbes() {
        for (pending in listOf(true, false)) {
            assertEquals(
                OuraFlushPolicy.Plan(skipFlush = true, probePass = false),
                OuraFlushPolicy.plan(sendFlushBuffer = false, probePending = pending),
            )
        }
    }
}
