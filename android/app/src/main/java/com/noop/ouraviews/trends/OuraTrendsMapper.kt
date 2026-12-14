package com.noop.ouraviews.trends

import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.OuraSeries
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle

/*
 * OuraTrendsMapper.kt — turns the 90-day series into the chart for the selected metric and range. Pure:
 * no clock, no repository. A day without a value stays a gap in the chart and is never interpolated.
 */

object OuraTrendsMapper {

    /** The metrics the picker offers. The SpO2 candidate only appears while its Settings toggle is on. */
    fun offered(spo2On: Boolean): List<TrendMetric> =
        TrendMetric.entries.filter { it != TrendMetric.SPO2_CANDIDATE || spo2On }

    /**
     * [dayLabel] names a day for the axis and the readout. A [metric] that is not offered (for example
     * the SpO2 candidate after the toggle was switched off) falls back to the sleep score.
     */
    fun build(
        series: OuraTrendSeries,
        metric: TrendMetric,
        range: TrendRange,
        spo2On: Boolean,
        dayLabel: (Long) -> String,
    ): OuraTrendsUiState {
        val offered = offered(spo2On)
        val shown = if (metric in offered && !metric.isIntraday) metric else TrendMetric.SLEEP_SCORE
        val hasAnything = series.days.any { day -> offered.any { day.value(it) != null } }
        if (!hasAnything) {
            return OuraTrendsUiState(OuraScreenStatus.NO_DATA, shown, range, offered)
        }

        val window = series.days.takeLast(range.days)
        val values = window.map { it.value(shown) }
        val bars = range == TrendRange.WEEK || shown == TrendMetric.TEMP_DEVIATION
        val present = values.filterNotNull()
        val lastIndex = values.indexOfLast { it != null }
        return OuraTrendsUiState(
            status = OuraScreenStatus.READY,
            metric = shown,
            range = range,
            metrics = offered,
            chart = TrendChartUi(
                chart = SeriesChartModel(
                    points = values.mapIndexed { i, v -> SeriesPoint(i.toLong(), v) },
                    xStart = 0L,
                    xEnd = if (bars) window.size.toLong() else (window.size - 1).coerceAtLeast(1).toLong(),
                    style = if (bars) SeriesStyle.BARS else SeriesStyle.LINE,
                    includeZero = shown == TrendMetric.TEMP_DEVIATION,
                ),
                dayLabels = window.map { dayLabel(it.startTs) },
                daysWithValue = present.size,
                requestedDays = range.days,
                latest = present.lastOrNull(),
                latestLabel = window.getOrNull(lastIndex)?.let { dayLabel(it.startTs) },
                average = if (present.isEmpty()) null else present.sum() / present.size,
            ),
            needsLongerRange = range == TrendRange.DAY,
        )
    }

    /** Bucket width for the intraday line on [range]; a gap wider than one bucket ends the line. */
    fun bucketSec(range: TrendRange): Long = when (range) {
        TrendRange.DAY -> 1_800L
        TrendRange.WEEK -> 7_200L
        TrendRange.MONTH -> 21_600L
        TrendRange.QUARTER -> 86_400L
    }

    /**
     * The chart for an intraday [metric] (heart rate or battery) from timestamped readings
     * ([samples] are (unix second, value)). Median per bucket; a bucket with no reading is a gap, never
     * interpolated. An empty window is still READY, so the range picker stays usable.
     */
    fun buildIntraday(
        metric: TrendMetric,
        range: TrendRange,
        samples: List<Pair<Long, Int>>,
        nowSec: Long,
        spo2On: Boolean,
    ): OuraTrendsUiState {
        val start = nowSec - range.days * 86_400L
        val bucket = bucketSec(range)
        val inWindow = samples.filter { it.first in start..nowSec }
        val points = OuraSeries.bucketMedians(inWindow, start, bucket)
        val present = points.mapNotNull { it.y }
        val last = points.lastOrNull { it.y != null }
        return OuraTrendsUiState(
            status = OuraScreenStatus.READY,
            metric = metric,
            range = range,
            metrics = offered(spo2On),
            chart = TrendChartUi(
                chart = SeriesChartModel(
                    points = points,
                    xStart = start,
                    xEnd = nowSec,
                    style = SeriesStyle.LINE,
                    maxStep = bucket,
                ),
                dayLabels = emptyList(),
                daysWithValue = present.size,
                requestedDays = range.days,
                latest = last?.y,
                latestLabel = null,
                average = if (present.isEmpty()) null else present.sum() / present.size,
                timeAxis = true,
                latestTs = last?.x,
            ),
        )
    }
}
