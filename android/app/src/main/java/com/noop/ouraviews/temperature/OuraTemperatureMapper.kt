package com.noop.ouraviews.temperature

import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.TempDeviation
import com.noop.analytics.oura.TempDeviationInput
import com.noop.analytics.oura.TempDeviationResult
import com.noop.analytics.oura.TempNight
import com.noop.data.SleepSession
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraDays
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle
import com.noop.ouraviews.today.OuraTodayMapper

/*
 * OuraTemperatureMapper.kt — nightly deviations from [TempDeviation], with the same baseline window Today
 * uses, so the two screens cannot show different numbers for one night.
 */

data class OuraTemperatureInputs(
    val day: OuraDay,
    val days: OuraDays,
    val nav: DayNavUi,
    /** Newest first, one per night, none ending after the selected day. */
    val nights: List<SleepSession>,
    val skinTempByDay: Map<String, Double>,
    val range: TempRange,
)

object OuraTemperatureMapper {

    const val BAR_DAYS = 14

    fun build(i: OuraTemperatureInputs): OuraTemperatureUiState {
        val night = i.days.nightFor(i.nights, i.day)
        val tonight = night?.let { result(i, it) }
        val bars = series(i, BAR_DAYS, SeriesStyle.BARS)
        val trend = series(i, i.range.days, SeriesStyle.LINE)
        val hasAny = i.nights.any { i.skinTempByDay.containsKey(i.days.key(it.endTs)) }
        return OuraTemperatureUiState(
            status = if (hasAny) OuraScreenStatus.READY else OuraScreenStatus.NO_DATA,
            nav = i.nav,
            tonight = tonight?.let {
                TonightTempUi(
                    state = it.state,
                    status = it.status,
                    deviationC = it.deviationC,
                    absoluteC = it.tonightC,
                    baselineNights = it.baselineNights,
                    minNights = it.nightsNeeded,
                    targetNights = ScoringConfig.Baseline.targetNights,
                )
            },
            bars = bars,
            trend = trend,
            range = i.range,
        )
    }

    /** One night against the nights before it: the newest 14 earlier sessions inside Today's lookback. */
    private fun result(i: OuraTemperatureInputs, night: SleepSession): TempDeviationResult {
        val index = i.nights.indexOfFirst { it === night }
        val from = night.endTs - OuraAsOf.LOOKBACK_DAYS * OuraDays.SEC_PER_DAY
        val prior = i.nights.drop(index + 1)
            .filter { it.effectiveStartTs >= from }
            .take(OuraAsOf.NIGHTS - 1)
            .reversed()
            .map {
                val d = i.days.key(it.endTs)
                TempNight(d, i.skinTempByDay[d])
            }
        val key = i.days.key(night.endTs)
        return TempDeviation.compute(TempDeviationInput(i.skinTempByDay[key]?.let { TempNight(key, it) }, prior))
    }

    private fun series(i: OuraTemperatureInputs, count: Int, style: SeriesStyle): TempSeriesUi {
        val byKey = i.nights.associateBy { i.days.key(it.endTs) }
        val starts = (count - 1 downTo 0).map { OuraTodayMapper.addDays(i.day.startTs, -it, i.days.zone) }
        val points = starts.mapIndexed { index, start ->
            val dev = byKey[i.days.key(start)]?.let { result(i, it).deviationC }
            SeriesPoint(index.toLong(), dev)
        }
        return TempSeriesUi(
            chart = SeriesChartModel(
                points = points,
                xStart = 0L,
                xEnd = if (style == SeriesStyle.BARS) count.toLong() else count - 1L,
                style = style,
                includeZero = true,
                flagAbsAbove = ScoringConfig.Temp.notableC,
            ),
            dayLabels = starts.map { i.days.label(it, "d MMM") },
            nightsWithValue = points.count { it.y != null },
        )
    }
}
