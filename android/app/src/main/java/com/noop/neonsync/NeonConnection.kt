package com.noop.neonsync

import java.security.MessageDigest

/**
 * A validated Neon connection string. The full string (it contains the database password) is kept
 * only in memory here and in EncryptedSharedPreferences by [NeonSyncSettings]; it is never logged,
 * never part of [toString], and sent only to the Neon host over HTTPS.
 */
class NeonConnection private constructor(
    /** Normalised `postgresql://user:password@host/db?sslmode=require`. Secret. */
    internal val raw: String,
    val host: String,
    val database: String,
    val user: String,
) {
    /** Neon's SQL-over-HTTP endpoint for this compute. */
    val sqlUrl: String get() = "https://$host/sql"

    /** Stable, non-secret id of this destination, used to scope sync progress. */
    val namespace: String get() = sha256Hex("$host/$database/$user").take(12)

    override fun toString(): String = "NeonConnection(host=$host, database=$database)"

    enum class Problem { EMPTY, NOT_A_CONNECTION_STRING, NOT_A_NEON_HOST }

    sealed interface Parsed {
        data class Valid(val connection: NeonConnection) : Parsed
        data class Invalid(val problem: Problem) : Parsed
    }

    companion object {
        // Tolerates a pasted `psql 'postgresql://...'` command: only the URL token is used.
        private val URL_TOKEN = Regex("""postgres(?:ql)?://[^\s'"]+""")
        private val PARTS = Regex(
            """^postgres(?:ql)?://([^:@/\s]+):([^@\s]+)@([^/:?\s]+)(?::\d+)?/([^?\s]+)(?:\?.*)?$""",
        )

        fun parse(text: String): Parsed {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return Parsed.Invalid(Problem.EMPTY)
            val token = URL_TOKEN.find(trimmed)?.value ?: return Parsed.Invalid(Problem.NOT_A_CONNECTION_STRING)
            val m = PARTS.matchEntire(token) ?: return Parsed.Invalid(Problem.NOT_A_CONNECTION_STRING)
            val user = m.groupValues[1]
            val password = m.groupValues[2]
            val host = m.groupValues[3].lowercase()
            val database = m.groupValues[4]
            if (!host.endsWith(".neon.tech")) return Parsed.Invalid(Problem.NOT_A_NEON_HOST)
            val raw = "postgresql://$user:$password@$host/$database?sslmode=require"
            return Parsed.Valid(NeonConnection(raw, host, database, user))
        }

        private fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
