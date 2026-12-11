package com.noop.ouraviews.home

/*
 * HomeRange.kt — the one range the whole trend stack on Today shares (24h / 7d / 30d), and the pure
 * window arithmetic behind it. Changing the range only re-filters what is already loaded.
 */

/**
 * [seconds] is the look-back for time-stamped series. [dailyDays] is how many local days a per-day series
 * shows, 0 when the range is too short for one (a nightly value has no 24-hour trend). [bucketSec] is the
 * bucket width for the ring's battery readings.
 */
enum class HomeRange(val seconds: Long, val dailyDays: Int, val bucketSec: Long) {
    H24(24L * 3_600L, 0, 1_800L),
    D7(7L * 86_400L, 7, 7_200L),
    D30(30L * 86_400L, 30, 21_600L),
}

object HomeRangeFilter {

    /** First second shown for [range] when the clock reads [nowSec]. */
    fun windowStart(nowSec: Long, range: HomeRange): Long = nowSec - range.seconds

    /** The samples whose time lies in [windowStart, nowSec], both ends included. Order is kept. */
    fun <T> samplesIn(samples: List<T>, nowSec: Long, range: HomeRange, tsOf: (T) -> Long): List<T> {
        val from = windowStart(nowSec, range)
        return samples.filter { tsOf(it) in from..nowSec }
    }

    /** The newest [HomeRange.dailyDays] entries of an oldest-first per-day list; empty for [HomeRange.H24]. */
    fun <T> dailyIn(days: List<T>, range: HomeRange): List<T> =
        if (range.dailyDays <= 0) emptyList() else days.takeLast(range.dailyDays)
}
