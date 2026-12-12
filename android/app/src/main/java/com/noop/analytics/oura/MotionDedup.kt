package com.noop.analytics.oura

/** One stored 0x47 motion row: its anchored time, motion seconds, and the row's full payload text. */
data class MotionRow(val ts: Long, val seconds: Int, val fingerprint: String)

/**
 * Collapse repeated copies of the SAME 0x47 window. The event table keys a row on (device, ts, kind), so a
 * history re-read that anchors the same ring record to a slightly different second (a different 0x42 anchor)
 * stores a second row for it, and the copies would be summed as extra motion. Two rows count as one window
 * when their payloads are identical (orientation, motion seconds, the three axis means and both intensities,
 * a tuple that is near-unique for real windows) and they lie within [toleranceSec] of each other; the earliest
 * is kept. Only ever removes rows, so it can only lower measured motion. Pure.
 */
object MotionDedup {
    const val DEFAULT_TOLERANCE_SEC: Long = 300L

    fun collapse(rows: List<MotionRow>, toleranceSec: Long = DEFAULT_TOLERANCE_SEC): List<MotionRow> {
        val lastKept = HashMap<String, Long>()
        val out = ArrayList<MotionRow>(rows.size)
        for (r in rows.sortedBy { it.ts }) {
            val prev = lastKept[r.fingerprint]
            if (prev != null && r.ts - prev <= toleranceSec) continue
            lastKept[r.fingerprint] = r.ts
            out.add(r)
        }
        return out
    }

    fun toWindows(rows: List<MotionRow>): List<MotionWindow> = rows.map { MotionWindow(it.ts, it.seconds) }
}
