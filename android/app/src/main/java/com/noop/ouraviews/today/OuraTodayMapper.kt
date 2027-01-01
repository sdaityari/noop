package com.noop.ouraviews.today

import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.Calories
import com.noop.analytics.StrainScorer
import com.noop.analytics.UserProfile
import com.noop.analytics.oura.ActivityEstimate
import com.noop.analytics.oura.ActivityEstimateResult
import com.noop.analytics.oura.ActivityInput
import com.noop.data.HrSample
import com.noop.analytics.oura.Contributor
import com.noop.analytics.oura.DailyLoad
import com.noop.analytics.oura.EstimatedHypnogram
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.HrvFreeReadiness
import com.noop.analytics.oura.ReadinessConfidence
import com.noop.analytics.oura.MetMinute
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.NightSleepTotal
import com.noop.analytics.oura.NightTiming
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ReadinessInput
import com.noop.analytics.oura.ReadinessResult
import com.noop.analytics.oura.RestingHr
import com.noop.analytics.oura.RestingHrInput
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.SleepStage
import com.noop.analytics.oura.TempDeviation
import com.noop.analytics.oura.TempDeviationInput
import com.noop.analytics.oura.TempDeviationResult
import com.noop.analytics.oura.TempNight
import com.noop.analytics.oura.TsRange
import com.noop.data.SleepSession
import com.noop.ouraviews.sleep.ContributorUi
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraSleepStatus
import com.noop.ouraviews.sleep.OuraSleepUiState
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt

/*
 * OuraTodayMapper.kt — turns already-read rows into an [OuraTodayUiState].
 *
 * Pure and deterministic: no Room, no Android, no clock (the caller passes `nowSec`). The ViewModel does
 * the reads and hands the rows in; this file runs the on-device scorers and shapes the result. Nothing is
 * invented: a signal the ring did not supply stays null and renders as "not available". The Sleep ring
 * reuses [OuraSleepMapper] so Today and the Sleep screen cannot disagree about last night. Every score is
 * an estimate.
 */

/** Rows for one render. [nights] is newest first, one per night (see [OuraSleepMapper.selectNights]). */
data class OuraTodayInputs(
    val nights: List<SleepSession>,
    /** Overnight HR for the NEWEST night's window. Empty = none banked. */
    val latestNightHr: List<HrPoint>,
    /** Motion windows for the newest night; null = motion unavailable (distinct from empty). */
    val latestNightMotion: List<MotionWindow>?,
    /** Resting HR of each night BEFORE the newest, oldest first; null = that night had too little HR. */
    val priorResting: List<Double?>,
    /** Wear-gated nightly mean skin temperature (degC) keyed by the night's wake-day key. */
    val skinTempByDay: Map<String, Double>,
    /** HR-based load of each COMPLETED day before today, oldest first. */
    val dailyLoad: List<DailyLoad>,
    /** The activity estimate for today so far; null when it could not be read. */
    val activityToday: ActivityEstimateResult?,
    /** `dailyMetric.strain` for today (0-100), or null when none is stored. */
    val strainToday: Double?,
    val utcOffsetSec: Int,
    val nowSec: Long,
    val dayKeyOf: (Long) -> String,
    val dateLabel: String,
    val needsPairing: Boolean,
    val ring: RingStatusUi,
    /** The Diagnostics "estimated hypnogram" switch, so Today builds the same sleep state as the Sleep tab. */
    val estimateStages: Boolean = false,
    /** The newest night\'s 0x72 periods. The estimate needs them, or Today and the Sleep tab stage it differently. */
    val latestNightAcm: List<AcmWindow>? = null,
    /** Estimated minutes asleep for earlier nights the ring sent no stages for, by effective start. */
    val estimatedSleepMin: Map<Long, Double> = emptyMap(),
)

object OuraTodayMapper {

    /**
     * A night older than this no longer counts as "last night": the ring has not delivered a recent one,
     * so the Sleep ring says so instead of presenting an old score as today's.
     */
    const val STALE_NIGHT_SEC: Long = 36L * 3600L

    /** How many older nights feed the temperature baseline lookup (the scorer keeps its own last 14 usable). */
    private const val TEMP_LOOKBACK_NIGHTS = 30

    fun build(i: OuraTodayInputs): OuraTodayUiState {
        val latest = i.nights.firstOrNull()
        val fresh = latest != null && i.nowSec - latest.endTs <= STALE_NIGHT_SEC
        val activity = i.activityToday?.takeIf { it.state == OuraScoreState.ESTIMATE }
        val hasAnything = latest != null || i.strainToday != null || activity != null

        if (i.needsPairing) return shell(i, OuraTodayStatus.NOT_PAIRED)
        if (!hasAnything) return shell(i, OuraTodayStatus.NO_DATA)

        val sleepUi = sleepFor(i, latest)
        val sleepRing = sleepRing(sleepUi, fresh)

        val temp = latest?.let { tempFor(i, it) }
        // An ESTIMATED sleep score (experimental switch) does feed Readiness, at Low confidence: a ring that
        // sends no stages has no other previous-night score, so Readiness would never show a number.
        val readiness = readinessFor(i, latest, sleepRing.value.takeIf { fresh }, temp)
            .cappedIfEstimated(sleepUi?.stagesEstimated == true)

        val rings = listOf(
            sleepRing,
            readinessRing(readiness),
            activityRing(i.strainToday, i.activityToday),
        )
        return OuraTodayUiState(
            status = OuraTodayStatus.READY,
            dateLabel = i.dateLabel,
            rings = rings,
            sleepContributors = if (fresh) sleepUi?.contributors.orEmpty() else emptyList(),
            readinessContributors = readiness.contributors.map(::contributorUi),
            activityFacts = activityFacts(i.activityToday),
            stats = stats(sleepUi, temp, fresh),
            readinessConfidence = readiness.confidence.display.takeIf { readiness.state == OuraScoreState.ESTIMATE },
            ring = i.ring,
            configVersion = ScoringConfig.VERSION,
        )
    }

    // MARK: - Pieces

    private fun shell(i: OuraTodayInputs, status: OuraTodayStatus) = OuraTodayUiState(
        status = status,
        dateLabel = i.dateLabel,
        ring = i.ring,
        configVersion = ScoringConfig.VERSION,
    )

    /** The Sleep screen's own state for the newest night, so the two screens always agree. */
    private fun sleepFor(i: OuraTodayInputs, latest: SleepSession?): OuraSleepUiState? {
        if (latest == null) return null
        val s = OuraSleepMapper.build(
            OuraSleepInputs(
                nights = i.nights,
                selectedOffset = 0,
                hr = i.latestNightHr,
                motion = i.latestNightMotion,
                acm = i.latestNightAcm,
                skinTempByDay = i.skinTempByDay,
                utcOffsetSec = i.utcOffsetSec,
                dayKeyOf = i.dayKeyOf,
                dateLabelOf = { "" },
                estimateStages = i.estimateStages,
            ),
        )
        return s.takeIf { it.status == OuraSleepStatus.READY }
    }

    private fun sleepRing(sleep: OuraSleepUiState?, fresh: Boolean): TodayRingUi {
        val score = sleep?.score
        if (sleep == null || score == null || !fresh) {
            return TodayRingUi(
                kind = TodayRingKind.SLEEP, value = null, state = OuraScoreState.NO_DATA_YET, bandLabel = null,
                availableInputs = 0, requiredInputs = ScoringConfig.Sleep.minContributors, note = "",
            )
        }
        return TodayRingUi(
            kind = TodayRingKind.SLEEP, value = score.value, state = score.state, bandLabel = score.bandLabel,
            availableInputs = score.availableContributors, requiredInputs = score.requiredContributors,
            note = score.note,
        )
    }

    /** One skin-temperature deviation for the newest night, used for both the stat and the readiness input. */
    internal fun tempFor(i: OuraTodayInputs, latest: SleepSession): TempDeviationResult {
        val day = i.dayKeyOf(latest.endTs)
        val tonight = i.skinTempByDay[day]?.let { TempNight(day, it) }
        val prior = i.nights.drop(1).take(TEMP_LOOKBACK_NIGHTS).reversed().map {
            val d = i.dayKeyOf(it.endTs)
            TempNight(d, i.skinTempByDay[d])
        }
        return TempDeviation.compute(TempDeviationInput(tonight, prior))
    }

    /** A score resting on estimated sleep stages is never better than Low confidence. */
    internal fun ReadinessResult.cappedIfEstimated(estimated: Boolean): ReadinessResult =
        if (estimated) copy(confidence = ReadinessConfidence.LOW) else this

    internal fun readinessFor(
        i: OuraTodayInputs,
        latest: SleepSession?,
        previousNightScore: Int?,
        temp: TempDeviationResult?,
    ): ReadinessResult {
        val target = ScoringConfig.Baseline.targetNights
        // Oldest first and INCLUDING the newest night, as the scorer's contract says.
        val window = i.nights.take(target + 1).reversed()
        val restingLast = latest?.let { restingFor(it, i.latestNightHr) }
        return HrvFreeReadiness.score(
            ReadinessInput(
                previousNightScore = previousNightScore?.toDouble(),
                sleepHistory = window.map { NightSleepTotal(i.dayKeyOf(it.endTs), historySleepMin(i, it)) },
                restingHrLastNight = restingLast,
                priorRestingHr = i.priorResting,
                tempDeviation = temp,
                dailyLoadHistory = i.dailyLoad,
                sleepTimings = window.map { NightTiming(it.effectiveStartTs, it.endTs, i.utcOffsetSec) },
            ),
        )
    }

    private fun readinessRing(r: ReadinessResult) = TodayRingUi(
        kind = TodayRingKind.READINESS,
        value = r.score,
        state = r.state,
        bandLabel = r.band?.display,
        availableInputs = r.availableContributors,
        requiredInputs = r.requiredContributors,
        note = r.statusNote,
    )

    /**
     * Activity ring = Effort (HR-based): `dailyMetric.strain` on its own 0-100 scale. There is no goal fill
     * and no Oura-style activity score; a day with no stored Effort is
     * scored from its heart rate ([effortFrom]), and with too little of that the ring is "no data yet".
     */
    private fun activityRing(strain: Double?, activity: ActivityEstimateResult?): TodayRingUi {
        val value = strain?.coerceIn(0.0, 100.0)?.roundToInt()
        return TodayRingUi(
            kind = TodayRingKind.ACTIVITY,
            value = value,
            state = if (value != null) OuraScoreState.ESTIMATE else OuraScoreState.NO_DATA_YET,
            bandLabel = null,
            availableInputs = 0,
            requiredInputs = 0,
            note = activity?.loadNote.orEmpty(),
        )
    }

    private fun activityFacts(a: ActivityEstimateResult?): List<ActivityFactUi> {
        val ok = a != null && a.state == OuraScoreState.ESTIMATE
        fun fact(key: ActivityFactKey, v: Double?) = ActivityFactUi(
            key = key,
            value = if (ok) v else null,
            state = if (ok && v != null) OuraScoreState.ESTIMATE else OuraScoreState.NO_DATA_YET,
        )
        return listOf(
            fact(ActivityFactKey.STEPS, a?.steps?.toDouble()),
            fact(ActivityFactKey.MOTION_MINUTES, a?.motionMinutes),
            fact(ActivityFactKey.ACTIVE_MINUTES, a?.activeMinutes?.toDouble()),
            fact(ActivityFactKey.LONGEST_STILL_MINUTES, a?.longestStillMin),
            fact(ActivityFactKey.HR_COVERAGE_PERCENT, a?.hrCoverage?.let { it * 100.0 }),
        )
    }

    private fun stats(sleep: OuraSleepUiState?, temp: TempDeviationResult?, fresh: Boolean): TodayStatsUi {
        val hr = sleep?.hr.takeIf { fresh }
        val t = temp.takeIf { fresh }
        return TodayStatsUi(
            lowestBpm = hr?.lowestBpm,
            lowestState = hr?.state ?: OuraScoreState.NO_DATA_YET,
            tempDeviationC = t?.deviationC,
            tempState = t?.state ?: OuraScoreState.NO_DATA_YET,
            tempBaselineNights = t?.baselineNights ?: 0,
            tempNightsNeeded = t?.nightsNeeded ?: ScoringConfig.Baseline.minNights,
            timeAsleepMin = sleep?.summary?.totalSleepMin.takeIf { fresh },
        )
    }

    private fun contributorUi(c: Contributor) = ContributorUi(
        key = c.key,
        score = c.score?.roundToInt(),
        bandLabel = c.label?.display,
        state = c.state,
        reasonCode = c.reasonCode,
        reason = c.reason,
        weightPercent = (c.weight * 100.0).roundToInt(),
    )

    // MARK: - Helpers the ViewModel calls while it reads (so raw HR never has to be held for every night)

    /** A night's minutes for the sleep balance: the ring's stages, else the same estimate the Sleep tab shows. */
    private fun historySleepMin(i: OuraTodayInputs, night: SleepSession): Double? {
        totalSleepMin(night)?.let { return it }
        if (!i.estimateStages) return null
        return if (night.effectiveStartTs == i.nights.firstOrNull()?.effectiveStartTs) {
            estimatedTotalSleepMin(night, i.latestNightHr, i.latestNightMotion, i.latestNightAcm)
        } else {
            i.estimatedSleepMin[night.effectiveStartTs]
        }
    }

    /** Minutes asleep by the on-phone estimate; null when there is too little heart rate to estimate. */
    fun estimatedTotalSleepMin(
        night: SleepSession,
        hr: List<HrPoint>,
        motion: List<MotionWindow>?,
        acm: List<AcmWindow>?,
    ): Double? = EstimatedHypnogram.estimate(night.effectiveStartTs, night.endTs, hr, motion, acm)
        ?.segments
        ?.filter { it.stage != SleepStage.WAKE }
        ?.sumOf { it.endTs - it.startTs }
        ?.let { it / 60.0 }

    /** Minutes asleep read off the ring's own hypnogram; null when the night has no usable segments. */
    fun totalSleepMin(night: SleepSession): Double? {
        val segs = OuraSleepMapper.hypnogram(night, night.effectiveStartTs, night.endTs)
        if (segs.isEmpty()) return null
        return segs.filter { it.stage != SleepStage.WAKE }.sumOf { it.endTs - it.startTs } / 60.0
    }

    /** Resting HR of one night: the scorer's lowest sustained value, null when HR coverage is too thin. */
    fun restingFor(night: SleepSession, hr: List<HrPoint>): Double? =
        RestingHr.compute(RestingHrInput(night.effectiveStartTs, night.endTs, hr)).restingHr

    /** Effort worked out from [hr] with the engine's scorer, for a day with no stored value; null when too thin. */
    fun effortFrom(hr: List<HrPoint>, maxHrBpm: Double, restingHrBpm: Double?): Double? = StrainScorer.strain(
        hr = hr.map { HrSample(deviceId = "", ts = it.ts, bpm = it.bpm) },
        maxHR = maxHrBpm,
        restingHR = restingHrBpm ?: StrainScorer.defaultRestingHR,
    )

    /**
     * Calories so far in a day: resting energy for all [elapsedSec] (the body burns it whether or not the ring
     * read a heart rate) plus the engine's heart-rate energy above it. Null with no HR, whose absence would
     * leave nothing to say about the day.
     */
    fun kcalFrom(hr: List<HrPoint>, profile: UserProfile, maxHrBpm: Double, restingHrBpm: Double?, elapsedSec: Long): Double? {
        val samples = hr.map { HrSample(deviceId = "", ts = it.ts, bpm = it.bpm) }
        val e = Calories.estimateDayEnergy(samples, profile, maxHrBpm, restingHrBpm)
        if (e.observedSeconds <= 0.0) return null
        return e.restingKcal / e.observedSeconds * elapsedSec + e.activeKcal
    }

    /** The activity estimate for [dayStartTs, dayEndTs) with the sleep sessions left out. */
    fun activityFor(
        dayStartTs: Long,
        dayEndTs: Long,
        sleepRanges: List<TsRange>,
        motion: List<MotionWindow>,
        hr: List<HrPoint>,
        restingHrBpm: Double?,
        maxHrBpm: Double?,
        met: List<MetMinute>,
    ): ActivityEstimateResult = ActivityEstimate.estimate(
        ActivityInput(
            dayStartTs = dayStartTs,
            dayEndTs = dayEndTs,
            excludedRanges = sleepRanges,
            motion = motion,
            hr = hr,
            restingHrBpm = restingHrBpm,
            maxHrBpm = maxHrBpm,
            met = met,
        ),
    )

    /** Local midnight at or before [ts]. */
    fun localDayStart(ts: Long, zone: TimeZone): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = ts * 1000L
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis / 1000L
    }

    /** Local midnight [days] days after the midnight at [dayStartTs] (DST-safe, unlike adding 86 400 s). */
    fun addDays(dayStartTs: Long, days: Int, zone: TimeZone): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = dayStartTs * 1000L
        c.add(Calendar.DAY_OF_YEAR, days)
        return c.timeInMillis / 1000L
    }
}
