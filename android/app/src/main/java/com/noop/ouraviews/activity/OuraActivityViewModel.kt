package com.noop.ouraviews.activity

import android.app.Application
import com.noop.analytics.oura.TsRange
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ui.ProfileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** State holder for the Oura activity screen. */
class OuraActivityViewModel(app: Application) : OuraDayViewModel(app) {

    /** What the screen renders. */
    val state: StateFlow<OuraActivityUiState> = screenState(
        loading = OuraActivityUiState.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraActivityUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { reader, day, _ ->
        val back = TREND_DAYS + OuraAsOf.LOOKBACK_DAYS.toInt() + 1
        val from = OuraTodayMapper.addDays(day.startTs, -back, days.zone)
        val nights = reader.nights(from, day.asOfTs)
        val daily = reader.daily(from, day.asOfTs)
        val maxHr = ProfileStore.from(getApplication()).hrMax.toDouble()
        val asOf = OuraAsOf(reader, days, nights, daily.skinTempByDay, maxHr)
        val sleepRanges = nights.map { TsRange(it.effectiveStartTs, it.endTs) }

        // Resting HR resolves as Today resolves it: the day's own night, else the latest known value.
        val (restingByDay, fallback) = asOf.restingContext(asOf.nightsAsOf(day.asOfTs))

        suspend fun estimate(ago: Int) = days.day(day.offset + ago, day.nowSec).let { d ->
            val end = if (d.isToday) d.nowSec else d.endTs
            val motion = reader.motion(d.startTs, end)
            val hr = reader.hr(d.startTs, end)
            val resting = if (d.isToday) fallback else restingByDay[days.key(d.startTs)] ?: fallback
            val result = OuraTodayMapper.activityFor(
                dayStartTs = d.startTs,
                dayEndTs = end,
                sleepRanges = sleepRanges.filter { it.startTs < end && it.endTs > d.startTs },
                motion = motion,
                hr = hr,
                restingHrBpm = resting,
                maxHrBpm = maxHr,
                met = reader.met(d.startTs, end),
            )
            Triple(result, motion, hr)
        }

        val (selected, motion, hr) = estimate(0)
        val selectedResting = if (day.isToday) fallback else restingByDay[days.key(day.startTs)] ?: fallback
        val trend = (TREND_DAYS - 1 downTo 0).map { ago ->
            val d = days.day(day.offset + ago, day.nowSec)
            ActivityTrendDay(days.label(d.startTs, "d MMM"), if (ago == 0) selected else estimate(ago).first)
        }
        OuraActivityMapper.build(
            OuraActivityInputs(
                day = day,
                nav = days.nav(day),
                estimate = selected,
                motion = motion,
                hr = hr,
                sleepRanges = sleepRanges,
                effort = daily.strainByDay[days.key(day.startTs)]
                    ?: OuraTodayMapper.effortFrom(hr, maxHr, selectedResting),
                // Today is always worked out here, so it matches Home; a past day keeps the engine's value.
                activeKcal = daily.activeKcalByDay[days.key(day.startTs)].takeUnless { day.isToday }
                    ?: OuraTodayMapper.kcalFrom(
                        hr, ProfileStore.from(getApplication()).toUserProfile(), maxHr, selectedResting,
                        (if (day.isToday) day.nowSec else day.endTs) - day.startTs,
                    ),
                trend = trend,
            ),
        )
    }

    private companion object {
        const val TREND_DAYS = 7
    }
}
