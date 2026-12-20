package com.noop.ouraviews.common

import androidx.compose.runtime.Immutable

/*
 * OuraSeries.kt — the plain data behind the shared Oura chart, plus its pure geometry helpers.
 *
 * Gaps are data: a missing value, or a step wider than [SeriesChartModel.maxStep], ends a segment. Nothing
 * here interpolates.
 */

/** One chart position. A null [y] is a known hole (no reading), never zero. */
@Immutable
data class SeriesPoint(val x: Long, val y: Double?)

/** How the shared chart draws its points. */
enum class SeriesStyle { LINE, BARS }

/** What a [TrendLine] summarises; decides its colour, dash and legend entry. */
enum class TrendKind { ACTIVITY, SLEEP, RESTING, AVERAGE }

/**
 * A horizontal average over one part of the chart (Apple-Health-style trend line): [y] is the mean of the
 * readings between [startX] and [endX] inclusive. Computed from stored readings only, never interpolated.
 * [dashed] lines are drawn full-width reference lines (e.g. resting HR); solid ones span just their stretch.
 */
@Immutable
data class TrendLine(
    val startX: Long,
    val endX: Long,
    val y: Double,
    val kind: TrendKind,
    val dashed: Boolean = false,
)

/**
 * Everything the shared chart draws. For [SeriesStyle.BARS] the point at `x` occupies `[x, x + 1)`, so
 * [xEnd] is one past the last slot; for lines [xEnd] is the last position.
 */
@Immutable
data class SeriesChartModel(
    val points: List<SeriesPoint>,
    val xStart: Long,
    val xEnd: Long,
    val style: SeriesStyle = SeriesStyle.LINE,
    val maxStep: Long = 1L,
    val shaded: List<LongRange> = emptyList(),
    val markerX: Long? = null,
    val includeZero: Boolean = false,
    val flagAbsAbove: Double? = null,
    val trendLines: List<TrendLine> = emptyList(),
) {
    val hasValues: Boolean get() = points.any { it.y != null }
}

/** Pure helpers for [SeriesChartModel]. */
object OuraSeries {

    /** Runs of points that may be joined by a stroke. [points] must be sorted by x. */
    fun segments(points: List<SeriesPoint>, maxStep: Long): List<List<SeriesPoint>> {
        val out = ArrayList<List<SeriesPoint>>()
        var run = ArrayList<SeriesPoint>()
        for (p in points) {
            val broken = p.y == null || (run.isNotEmpty() && p.x - run.last().x > maxStep)
            if (broken && run.isNotEmpty()) {
                out.add(run)
                run = ArrayList()
            }
            if (p.y != null) run.add(p)
        }
        if (run.isNotEmpty()) out.add(run)
        return out
    }

    /** The reading nearest [x] within [tolerance], or null when [x] sits in a gap. */
    fun nearest(points: List<SeriesPoint>, x: Long, tolerance: Long): SeriesPoint? =
        points.filter { it.y != null && kotlin.math.abs(it.x - x) <= tolerance }
            .minByOrNull { kotlin.math.abs(it.x - x) }

    /** The value range to plot, widened so a flat series still has height. Null when there is no value. */
    fun yBounds(values: List<Double>, includeZero: Boolean): Pair<Double, Double>? {
        if (values.isEmpty()) return null
        var lo = values.min()
        var hi = values.max()
        if (includeZero) {
            lo = minOf(lo, 0.0)
            hi = maxOf(hi, 0.0)
        }
        if (hi - lo < 1e-9) {
            if (includeZero && lo == 0.0) return 0.0 to 1.0
            lo -= 1.0
            hi += 1.0
        }
        return lo to hi
    }

    /**
     * Median per [bucketSec] bucket aligned to [originTs]. Only buckets holding a sample are returned, at
     * their start time, so an absent bucket stays a gap.
     */
    fun bucketMedians(samples: List<Pair<Long, Int>>, originTs: Long, bucketSec: Long): List<SeriesPoint> =
        samples.filter { it.first >= originTs }
            .groupBy { (it.first - originTs) / bucketSec }
            .toSortedMap()
            .map { (bucket, rows) ->
                val sorted = rows.map { it.second }.sorted()
                val mid = sorted.size / 2
                val median = if (sorted.size % 2 == 1) {
                    sorted[mid].toDouble()
                } else {
                    (sorted[mid - 1] + sorted[mid]) / 2.0
                }
                SeriesPoint(originTs + bucket * bucketSec, median)
            }
}
