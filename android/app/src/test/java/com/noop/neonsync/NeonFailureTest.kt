package com.noop.neonsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeonFailureTest {
    @Test fun http401And403AreAuthAndNotRetried() {
        assertEquals(NeonFailureKind.AUTH_REJECTED, NeonFailure.http(401, null, null).kind)
        assertEquals(NeonFailureKind.AUTH_REJECTED, NeonFailure.http(403, null, null).kind)
        assertFalse(NeonFailure.http(401, null, null).retryable)
    }

    @Test fun passwordFailureIsAuthEvenOnA400() {
        assertEquals(NeonFailureKind.AUTH_REJECTED, NeonFailure.http(400, "28P01", null).kind)
        assertEquals(NeonFailureKind.AUTH_REJECTED, NeonFailure.http(400, null, "password authentication failed for user").kind)
    }

    @Test fun insufficientPrivilegeIsItsOwnKind() {
        assertEquals(NeonFailureKind.PERMISSION_DENIED, NeonFailure.http(400, "42501", null).kind)
    }

    @Test fun serverErrorsAndThrottlingRetry() {
        for (s in listOf(408, 429, 500, 502, 503, 504)) assertTrue(NeonFailure.http(s, null, null).retryable)
        assertFalse(NeonFailure.http(400, "42601", null).retryable)
    }

    @Test fun encodingKeepsOnlyKindStatusAndFiveCharCode() {
        val f = NeonFailure.http(400, "23505", "duplicate key value violates unique constraint secret-detail")
        val text = f.encode()
        assertFalse(text.contains("secret-detail"))
        assertEquals(f, NeonFailure.decode(text))
        assertNull(NeonFailure.decode("garbage"))
        assertNull(NeonFailure.decode(null))
        assertNull(NeonFailure.decode("REJECTED|400|not a code")?.pgCode)
    }

    @Test fun networkFailuresRetry() {
        assertTrue(NeonFailure(NeonFailureKind.NO_NETWORK).retryable)
        assertFalse(NeonFailure(NeonFailureKind.SCHEMA_MISMATCH).retryable)
    }
}
