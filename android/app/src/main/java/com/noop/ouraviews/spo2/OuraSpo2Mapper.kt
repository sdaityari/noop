package com.noop.ouraviews.spo2

import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle
import kotlin.math.roundToInt

/*
 * OuraSpo2Mapper.kt — shapes the stored nightly candidate into the strip. Pure. The candidate is read as
 * stored (already a rounded per-night mean); nothing is recomputed, smoothed or filled across a gap.
 */

/** One calendar day to show: its key in the stored series and its start time for labelling. */
data class Spo2Day(val key: String, val startTs: Long)

object OuraSpo2Mapper {

    /** Nights shown in the strip. */
    const val STRIP_NIGHTS = 14

    /** [days] is oldest first; [byDay] maps a day key to the stored candidate percent. */
    fun build(
        enabled: Boolean,
        days: List<Spo2Day>,
        byDay: Map<String, Double>,
        dayLabel: (Long) -> String,
    ): OuraSpo2UiState {
        if (!enabled) return OuraSpo2UiState.Disabled
        val nights = days.map { Spo2NightUi(dayLabel(it.startTs), byDay[it.key]?.roundToInt()) }
        val withValue = nights.count { it.percent != null }
        if (withValue == 0) return OuraSpo2UiState(Spo2Status.NO_DATA, nights = nights)
        val lastIndex = nights.indexOfLast { it.percent != null }
        return OuraSpo2UiState(
            status = Spo2Status.READY,
            latestPercent = nights[lastIndex].percent,
            latestLabel = nights[lastIndex].dayLabel,
            nights = nights,
            chart = SeriesChartModel(
                points = nights.mapIndexed { i, n -> SeriesPoint(i.toLong(), n.percent?.toDouble()) },
                xStart = 0L,
                xEnd = (nights.size - 1).coerceAtLeast(1).toLong(),
                style = SeriesStyle.LINE,
            ),
            nightsWithValue = withValue,
        )
    }
}
