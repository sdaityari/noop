package com.noop.neonsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeonConnectionTest {
    private val url = "postgresql://noop_backup:s3cr3t-pw@ep-cool-123-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require&channel_binding=require"

    private fun valid(text: String) = (NeonConnection.parse(text) as NeonConnection.Parsed.Valid).connection

    @Test fun parsesHostAndBuildsSqlUrl() {
        val c = valid(url)
        assertEquals("ep-cool-123-pooler.us-east-2.aws.neon.tech", c.host)
        assertEquals("https://ep-cool-123-pooler.us-east-2.aws.neon.tech/sql", c.sqlUrl)
        assertEquals("neondb", c.database)
        assertEquals("noop_backup", c.user)
    }

    @Test fun toleratesAPastedPsqlCommand() {
        assertEquals("neondb", valid("psql '$url'").database)
    }

    @Test fun toStringNeverContainsThePassword() {
        assertFalse(valid(url).toString().contains("s3cr3t"))
    }

    @Test fun rejectsNonNeonHostsSoThePasswordCannotGoElsewhere() {
        val p = NeonConnection.parse("postgresql://u:p@evil.example.com/db") as NeonConnection.Parsed.Invalid
        assertEquals(NeonConnection.Problem.NOT_A_NEON_HOST, p.problem)
        val look = NeonConnection.parse("postgresql://u:p@x.neon.tech.evil.com/db") as NeonConnection.Parsed.Invalid
        assertEquals(NeonConnection.Problem.NOT_A_NEON_HOST, look.problem)
    }

    @Test fun rejectsEmptyAndMalformed() {
        assertEquals(NeonConnection.Problem.EMPTY, (NeonConnection.parse("  ") as NeonConnection.Parsed.Invalid).problem)
        assertEquals(NeonConnection.Problem.NOT_A_CONNECTION_STRING, (NeonConnection.parse("hello") as NeonConnection.Parsed.Invalid).problem)
    }

    @Test fun namespaceIsStableAndSecretFree() {
        val a = valid(url).namespace
        assertEquals(a, valid(url).namespace)
        assertFalse(a.contains("s3cr3t"))
        assertTrue(a.length == 12)
        assertFalse(a == valid(url.replace("neondb", "other")).namespace)
    }
}
