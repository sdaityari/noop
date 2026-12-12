package com.noop.oura

/**
 * Decoder for the ring's `0x76 bedtime_period` record (OURA_PROTOCOL.md s6, "start/end as uint32 LE
 * ringTimestamps"). Body on the wire: the record's own ring time (the framing already strips it into
 * [OuraRecord.ringTimestamp]) then `start` (u32 LE) and `end` (u32 LE), both ring timestamps. Verified
 * against a Ring 5 capture: the decoded start/end equal the `s:` / `e:` values in the ring's own debug text.
 *
 * The ring re-emits the record while the sleep window is still open, with the same start and a growing
 * end, so the LATEST end per start is the night. This is the ring's own sleep window (time in bed), not
 * sleep stages: the ring sends no stage records on this firmware.
 *
 * Pure: no Android, no clock. Ring ticks are 100 ms (same conversion as [OuraDriver.unixSeconds]).
 */
object OuraBedtimePeriod {
    const val TAG: Int = 0x76

    /** A window longer than this is a corrupt or misaligned record, never a night. 100 ms ticks. */
    const val MAX_SPAN_TICKS: Long = 24L * 3600L * 10L

    /** Start and end as ring timestamps. */
    data class Ticks(val startRt: Long, val endRt: Long)

    /** Start and end as unix seconds. */
    data class Window(val startTs: Long, val endTs: Long)

    /** [payload] is the record body after the 4-byte ring time. Null for any other tag or an implausible record. */
    fun decode(type: Int, payload: IntArray): Ticks? {
        if (type != TAG || payload.size < 8) return null
        val start = u32(payload, 0)
        val end = u32(payload, 4)
        if (end <= start || end - start > MAX_SPAN_TICKS) return null
        return Ticks(start, end)
    }

    /** Map to unix seconds through [unixSeconds] (the driver's anchor). Null while no anchor exists. */
    fun toWindow(t: Ticks, unixSeconds: (Long) -> Long?): Window? {
        val s = unixSeconds(t.startRt) ?: return null
        val e = unixSeconds(t.endRt) ?: return null
        return if (e > s) Window(s, e) else null
    }

    private fun u32(b: IntArray, i: Int): Long =
        (b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
            ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)
}
