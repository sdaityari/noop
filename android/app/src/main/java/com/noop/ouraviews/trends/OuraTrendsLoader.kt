package com.noop.ouraviews.trends

import com.noop.data.WhoopRepository
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraDays
import com.noop.ouraviews.common.OuraRingReader
import com.noop.ouraviews.readiness.OuraReadinessMapper
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraSleepStatus
import com.noop.ouraviews.temperature.OuraTemperatureInputs
import com.noop.ouraviews.temperature.OuraTemperatureMapper
import com.noop.ouraviews.temperature.TempRange
import com.noop.ouraviews.today.OuraTodayMapper

/*
 * OuraTrendsLoader.kt — reads the last 90 days once and scores each day with the SAME functions the Sleep,
 * Readiness and Temperature screens call (OuraSleepMapper.build, OuraReadinessMapper.score,
 * OuraTemperatureMapper.build, OuraTodayMapper.restingFor), so a chart point and the screen it summarises
 * cannot disagree. Nothing is stored and no table or migration is added: history is recomputed, as the
 * Readiness screen's own trend is.
 *
 * The Trends and Insights screens share this one loader.
 */

object OuraTrendsLoader {

    /** The metricSeries key the Oura nightly Blood Oxygen candidate is written under. */
    const val SPO2_CANDIDATE_KEY = "spo2_candidate"

    suspend fun load(
        reader: OuraRingReader,
        repo: WhoopRepository,
        deviceId: String,
        days: OuraDays,
        day: OuraDay,
        maxHrBpm: Double,
        estimateStages: Boolean = false,
    ): OuraTrendSeries {
        val span = TrendRange.QUARTER.days
        val oldest = OuraTodayMapper.addDays(day.startTs, -(span - 1), days.zone)
        // Same lookback the Readiness screen reads, so the oldest day still has its baseline nights.
        val from = OuraTodayMapper.addDays(oldest, -OuraAsOf.LOOKBACK_DAYS.toInt(), days.zone)

        val nights = reader.nights(from, day.asOfTs).filter { it.endTs <= day.asOfTs }
        val skin = reader.daily(from, day.asOfTs).skinTempByDay
        val asOf = OuraAsOf(reader, days, nights, skin, maxHrBpm, estimateStages)
        val nightByKey = nights.associateBy { days.key(it.endTs) }

        // Deviation per day from the Temperature screen's own mapper (its 90-day line, oldest first).
        val tempPoints = OuraTemperatureMapper.build(
            OuraTemperatureInputs(
                day = day,
                days = days,
                nav = days.nav(day),
                nights = nights,
                skinTempByDay = skin,
                range = TempRange.QUARTER,
            ),
        ).trend?.chart?.points.orEmpty()

        val spo2ByDay = repo.metricSeriesComputedUnion(deviceId, SPO2_CANDIDATE_KEY, days.key(oldest), days.key(day.startTs))
            .associate { it.day to it.value }

        val out = ArrayList<TrendDay>(span)
        for (ago in span - 1 downTo 0) {
            val d = days.day(day.offset + ago, day.nowSec)
            val key = days.key(d.startTs)
            val night = nightByKey[key]

            var sleepScore: Double? = null
            var timeAsleep: Double? = null
            var resting: Double? = null
            if (night != null) {
                val hr = reader.hr(night.effectiveStartTs, night.endTs)
                val motion = reader.motion(night.effectiveStartTs, night.endTs).ifEmpty { null }
                val ui = OuraSleepMapper.build(
                    OuraSleepInputs(
                        nights = nights.drop(nights.indexOf(night)),
                        selectedOffset = 0,
                        hr = hr,
                        motion = motion,
                        acm = reader.acm(night),
                        skinTempByDay = skin,
                        utcOffsetSec = days.zone.getOffset(night.endTs * 1000L) / 1000,
                        dayKeyOf = days::key,
                        dateLabelOf = { "" },
                        estimateStages = estimateStages,
                    ),
                )
                if (ui.status == OuraSleepStatus.READY) {
                    sleepScore = ui.score?.value?.toDouble()
                    timeAsleep = ui.summary?.totalSleepMin?.toDouble()
                }
                resting = OuraTodayMapper.restingFor(night, hr)
            }

            // A past day without its own night is a gap, never a repeat of the day before. Today is always
            // scored so a stale ring shows what is missing, exactly as the Readiness screen does.
            val scorable = d.isToday || days.nightFor(asOf.nightsAsOf(d.asOfTs), d) != null
            val readiness = if (scorable) {
                OuraReadinessMapper.score(asOf.inputs(d))?.score?.toDouble()
            } else {
                null
            }

            out.add(
                TrendDay(
                    key = key,
                    startTs = d.startTs,
                    sleepScore = sleepScore,
                    readiness = readiness,
                    restingHr = resting,
                    tempDevC = tempPoints.getOrNull(span - 1 - ago)?.y,
                    timeAsleepMin = timeAsleep,
                    spo2Pct = spo2ByDay[key],
                ),
            )
        }
        return OuraTrendSeries(out)
    }
}
