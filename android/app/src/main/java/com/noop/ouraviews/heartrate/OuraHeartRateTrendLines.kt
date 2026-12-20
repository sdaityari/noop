package com.noop.ouraviews.heartrate

import com.noop.analytics.oura.MotionWindow
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.TrendKind
import com.noop.ouraviews.common.TrendLine

/*
 * OuraHeartRateTrendLines.kt — pure shaping of the horizontal average lines drawn over the heart-rate charts.
 *
 * Day view: one line per pocket of probable activity (HR level shifts, boosted by ring motion when banked),
 * one line for the longest sleep, and a dashed resting-HR reference. Not every reading belongs to a line.
 * 7/30/90-day view: averages of the nightly resting HR per week / month block.
 * Every value is a mean of stored readings; nothing is interpolated.
 */
object OuraHeartRateTrendLines {

    /** A 5-minute bucket with at least this many seconds of ring motion counts as moving. */
    const val ACTIVE_MOTION_SEC = 60

    /** Fewer HR buckets than this in a stretch is too thin to average. */
    const val MIN_BUCKETS = 3

    /** Awake time is cut where the HR level shifts by at least this many bpm between neighbouring stretches. */
    const val SPLIT_BPM = 9.0

    /** A pocket is active when its mean sits this far above the awake 40th percentile ... */
    const val ACTIVE_ABOVE_BASE = 10.0

    /** ... or this far when most of its buckets also carry ring motion. */
    const val ACTIVE_ABOVE_BASE_WITH_MOTION = 4.0

    /** Share of a pocket's buckets that must carry motion for the lower bar to apply. */
    const val MOTION_SHARE = 0.5

    /** At most this many activity lines, longest first, so a busy day stays readable. */
    const val MAX_ACTIVITY_LINES = 8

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
        out += activityPockets(awake, bucketSec, motion, dayStart, dayEnd)

        // Resting HR: full-width dashed reference.
        if (restingBpm != null) {
            out += TrendLine(dayStart, dayEnd, restingBpm.toDouble(), TrendKind.RESTING, dashed = true)
        }
        return out
    }

    /**
     * Pockets of probable activity outside sleep. Awake buckets are cut into contiguous runs, each run is split
     * wherever the HR level shifts ([SPLIT_BPM], binary segmentation), and a stretch is kept when its mean is well
     * above the day's awake baseline, or moderately above it with the ring reporting motion. Stretches that fail
     * are left without a line, so coverage is partial on purpose.
     */
    private fun activityPockets(
        awake: List<SeriesPoint>,
        bucketSec: Long,
        motion: List<MotionWindow>,
        dayStart: Long,
        dayEnd: Long,
    ): List<TrendLine> {
        if (awake.size < MIN_BUCKETS) return emptyList()
        val base = awake.mapNotNull { it.y }.sorted().let { it[(it.size * 2) / 5] }
        val moving: Set<Long> = motion.filter { it.ts >= dayStart && it.ts < dayEnd }
            .groupBy { dayStart + ((it.ts - dayStart) / bucketSec) * bucketSec }
            .filterValues { w -> w.sumOf { it.motionSeconds } >= ACTIVE_MOTION_SEC }
            .keys
        val runs = ArrayList<MutableList<SeriesPoint>>()
        for (p in awake) {
            val last = runs.lastOrNull()?.last()
            if (last == null || p.x - last.x > 2 * bucketSec) runs.add(ArrayList())
            runs.last().add(p)
        }
        val out = ArrayList<TrendLine>()
        for (run in runs) {
            for (seg in splitByLevel(run.map { it.y!! }, 0, run.size)) {
                if (seg.last - seg.first + 1 < MIN_BUCKETS) continue
                val pts = run.subList(seg.first, seg.last + 1)
                val mean = pts.mean()
                val share = pts.count { it.x in moving }.toDouble() / pts.size
                val active = mean >= base + ACTIVE_ABOVE_BASE ||
                    (share >= MOTION_SHARE && mean >= base + ACTIVE_ABOVE_BASE_WITH_MOTION)
                if (active) out += TrendLine(pts.first().x, pts.last().x + bucketSec, mean, TrendKind.ACTIVITY)
            }
        }
        return out.sortedByDescending { it.endX - it.startX }.take(MAX_ACTIVITY_LINES).sortedBy { it.startX }
    }

    /** Inclusive index ranges of [v] with roughly constant level, cut greedily at the largest mean shift. */
    internal fun splitByLevel(v: List<Double>, from: Int, to: Int): List<IntRange> {
        val n = to - from
        if (n < 2 * MIN_BUCKETS) return listOf(from until to)
        var bestK = -1
        var bestScore = 0.0
        var sumL = 0.0
        val total = (from until to).sumOf { v[it] }
        for (k in from + 1 until to) {
            sumL += v[k - 1]
            val nl = k - from
            val nr = to - k
            if (nl < MIN_BUCKETS || nr < MIN_BUCKETS) continue
            val diff = kotlin.math.abs(sumL / nl - (total - sumL) / nr)
            if (diff > bestScore) { bestScore = diff; bestK = k }
        }
        if (bestK < 0 || bestScore < SPLIT_BPM) return listOf(from until to)
        return splitByLevel(v, from, bestK) + splitByLevel(v, bestK, to)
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
