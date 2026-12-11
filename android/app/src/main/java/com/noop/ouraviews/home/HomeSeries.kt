package com.noop.ouraviews.home

import com.noop.ouraviews.common.OuraSeries
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle

/*
 * HomeSeries.kt — turns loaded readings into the chart model the shared OuraSeriesChart draws. Pure.
 * A bucket without a reading is absent, and a step wider than one bucket ends the line, so a hole in the
 * data is drawn as a hole. Nothing is interpolated, filled or carried forward.
 */
object HomeSeries {

    /** Heart-rate buckets for the 24-hour curve. */
    const val HR_BUCKET_SEC = 900L

    /** Median per bucket over the range ending at [nowSec]. x is a unix second, the bucket's start. */
    fun intraday(
        samples: List<Pair<Long, Int>>,
        nowSec: Long,
        range: HomeRange,
        bucketSec: Long,
    ): SeriesChartModel {
        val start = HomeRangeFilter.windowStart(nowSec, range)
        val inWindow = HomeRangeFilter.samplesIn(samples, nowSec, range) { it.first }
        return SeriesChartModel(
            points = OuraSeries.bucketMedians(inWindow, start, bucketSec),
            xStart = start,
            xEnd = nowSec,
            style = SeriesStyle.LINE,
            maxStep = bucketSec,
        )
    }

    /** One slot per local day, oldest first. A null value is a gap. Bars occupy [x, x + 1). */
    fun daily(values: List<Double?>, bars: Boolean, includeZero: Boolean = false): SeriesChartModel =
        SeriesChartModel(
            points = values.mapIndexed { i, v -> SeriesPoint(i.toLong(), v) },
            xStart = 0L,
            xEnd = if (bars) values.size.toLong() else (values.size - 1).coerceAtLeast(1).toLong(),
            style = if (bars) SeriesStyle.BARS else SeriesStyle.LINE,
            includeZero = includeZero,
        )
}
