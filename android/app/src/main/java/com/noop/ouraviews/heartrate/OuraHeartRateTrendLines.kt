package com.noop.ouraviews.heartrate

import com.noop.analytics.oura.MotionWindow
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.TrendKind
import com.noop.ouraviews.common.TrendLine

/*
 * OuraHeartRateTrendLines.kt — pure shaping of the horizontal average lines drawn over the heart-rate charts.
 *
 * Day view: one line per sustained active stretch (motion, or elevated HR when the ring banked no motion),
 * one line for the longest sleep, and a dashed resting-HR reference. Not every reading belongs to a line.
 * 7/30/90-day view: averages of the nightly resting HR per week / month block.
 * Every value is a mean of stored readings; nothing is interpolated.
 */
object OuraHeartRateTrendLines {

    /** A 5-minute bucket with at least this many seconds of ring motion counts as active. */
    const val ACTIVE_MOTION_SEC = 60

    /** With no motion rows at all, a bucket this far above resting HR counts as active. */
    const val ACTIVE_HR_ABOVE_RESTING = 25.0

    /** Fewer HR buckets than this in a stretch is too thin to average. */
    const val MIN_BUCKETS = 3

    /** Gaps of up to this many non-active buckets (10 min) are bridged inside one active stretch. */
    const val BRIDGE_BUCKETS = 2

    /** At most this many activity lines, longest first, so a busy day stays readable. */
    const val MAX_ACTIVITY_LINES = 6

    fun forDay(
        points: List<SeriesPoint>,
        bucketSec: Long,
        sleepRanges: List<LongRange>,
        motion: List<MotionWindow>,
        restingBpm: Int?,
        dayStart: Long,
        dayEnd: Long,
    ): List<TrendLine> {
        val withValue = points.filter { it.y != null }
        if (withValue.isEmpty()) return emptyList()
        val out = ArrayList<TrendLine>()

        // Sleep: the longest stretch of the day, as a single line.
        val sleep = sleepRanges.maxByOrNull { it.last - it.first }
        val sleepBuckets = sleep?.let { r -> withValue.filter { it.x >= r.first && it.x <= r.last } }.orEmpty()
        if (sleep != null && sleepBuckets.size >= MIN_BUCKETS) {
            out += TrendLine(sleep.first, sleep.last, sleepBuckets.mean(), TrendKind.SLEEP)
        }

        // Activity: sustained runs outside sleep.
        val awake = withValue.filter { p -> sleepRanges.none { p.x >= it.first && p.x <= it.last } }
        val active = activeBuckets(awake, bucketSec, motion, restingBpm, dayStart, dayEnd)
        out += activityRuns(awake, active, bucketSec)

        // Resting HR: full-width dashed reference.
        if (restingBpm != null) {
            out += TrendLine(dayStart, dayEnd, restingBpm.toDouble(), TrendKind.RESTING, dashed = true)
        }
        return out
    }

    /** x (bucket start) of every awake bucket that counts as active. */
    private fun activeBuckets(
        awake: List<SeriesPoint>,
        bucketSec: Long,
        motion: List<MotionWindow>,
        restingBpm: Int?,
        dayStart: Long,
        dayEnd: Long,
    ): Set<Long> {
        val inDay = motion.filter { it.ts >= dayStart && it.ts < dayEnd }
        if (inDay.isNotEmpty()) {
            val perBucket = inDay.groupBy { dayStart + ((it.ts - dayStart) / bucketSec) * bucketSec }
                .mapValues { (_, w) -> w.sumOf { it.motionSeconds } }
            return awake.map { it.x }.filter { (perBucket[it] ?: 0) >= ACTIVE_MOTION_SEC }.toSet()
        }
        // No motion banked: fall back to HR well above resting (or above the day's lower quartile).
        val base = restingBpm?.toDouble() ?: awake.mapNotNull { it.y }.sorted().let { v ->
            if (v.isEmpty()) return emptySet() else v[v.size / 4]
        }
        return awake.filter { (it.y ?: 0.0) >= base + ACTIVE_HR_ABOVE_RESTING }.map { it.x }.toSet()
    }

    private fun activityRuns(awake: List<SeriesPoint>, active: Set<Long>, bucketSec: Long): List<TrendLine> {
        if (active.isEmpty()) return emptyList()
        val runs = ArrayList<MutableList<SeriesPoint>>()
        var current: MutableList<SeriesPoint>? = null
        var lastActiveX = Long.MIN_VALUE
        for (p in awake) {
            if (p.x !in active) continue
            val gapBuckets = if (current == null) Long.MAX_VALUE else (p.x - lastActiveX) / bucketSec - 1
            if (current == null || gapBuckets > BRIDGE_BUCKETS) {
                current = ArrayList()
                runs.add(current)
            }
            current.add(p)
            lastActiveX = p.x
        }
        return runs
            .filter { it.size >= MIN_BUCKETS }
            .sortedByDescending { it.last().x - it.first().x }
            .take(MAX_ACTIVITY_LINES)
            .sortedBy { it.first().x }
            .map { TrendLine(it.first().x, it.last().x + bucketSec, it.mean(), TrendKind.ACTIVITY) }
    }

    /**
     * Resting-HR averages over a 7/30/90-day trend. [values] is oldest first (index = x). The window is cut into
     * blocks of [blockDays] counted back from the newest day; a block needs [MIN_BLOCK_VALUES] nights to draw.
     */
    fun forTrend(values: List<Double?>, range: RestingRange): List<TrendLine> {
        if (values.isEmpty()) return emptyList()
        val block = when (range) {
            RestingRange.WEEK -> 7
            RestingRange.MONTH -> 7
            RestingRange.QUARTER -> 30
        }
        val out = ArrayList<TrendLine>()
        var end = values.size - 1
        while (end >= 0) {
            val start = maxOf(0, end - block + 1)
            val inBlock = (start..end).mapNotNull { values[it] }
            if (inBlock.size >= MIN_BLOCK_VALUES) {
                out += TrendLine(start.toLong(), end.toLong(), inBlock.average(), TrendKind.AVERAGE)
            }
            end = start - 1
        }
        return out.sortedBy { it.startX }
    }

    const val MIN_BLOCK_VALUES = 3

    private fun List<SeriesPoint>.mean(): Double = mapNotNull { it.y }.average()
}
