package com.noop.oura

/**
 * One line of the Oura RAW capture: the undecoded record bytes exactly as received, as hex. The Kotlin twin of
 * Swift `OuraRawDumpLine`; same fixed key order, so the two platforms' files are interchangeable and the
 * repo's offline reader can walk either. Diagnostic only, never scored, safe to delete.
 *
 * `bytes` is one or more packed `op, len, body...` records. The caller is responsible for never passing the
 * GetProductInfo reply (op 0x18/0x19), whose body is the ring's serial number in plain ASCII.
 */
object OuraRawDumpLine {
    const val SCHEMA = 1

    /** Ops whose frames carry the ring's serial or hardware string and must never reach the file. */
    val REDACTED_OPS: Set<Int> = setOf(0x18, 0x19)

    /** One JSONL record, no trailing newline. `deviceId` and `iso` are app-generated, so no escaping. */
    fun encode(deviceId: String, utc: Long, iso: String, bytes: IntArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append("%02x".format(b and 0xFF))
        return "{\"schema\":$SCHEMA,\"deviceId\":\"$deviceId\",\"utc\":$utc,\"iso\":\"$iso\",\"hex\":\"$sb\"}"
    }
}
