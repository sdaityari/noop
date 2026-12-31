package com.noop.ouraviews.coach

import com.noop.ouraviews.sleep.readSleepAcm
import com.noop.analytics.oura.ReadinessBand
import com.noop.analytics.oura.ScoreLabel
import com.noop.analytics.oura.SleepStage
import com.noop.data.WhoopRepository
import com.noop.ouraviews.sleep.ContributorUi
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraSleepStatus
import com.noop.ouraviews.sleep.OuraSleepUiState
import com.noop.ouraviews.today.OuraTodayInputs
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.OuraTodayRowsReader
import com.noop.ouraviews.today.RingStatusUi
import com.noop.ouraviews.today.TodayRingKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/*
 * OuraCoachReader.kt — builds the [OuraCoachSnapshot] the AI Coach is given about an Oura ring.
 * Android-only (no Swift twin), like the rest of ouraviews.
 *
 * It runs the SAME mappers the screens run, over the SAME reads: [OuraSleepMapper] for each night, exactly as
 * the Sleep screen builds a night, and [OuraTodayMapper] over [OuraTodayRowsReader]'s rows for Readiness, so
 * the Coach can never quote a figure the wearer cannot find on screen. Existing queries only: no new table,
 * no migration, no BLE command, no network. Each half is best-effort: a failed read drops that half and never
 * blocks a send.
 */
internal class OuraCoachReader(
    private val repo: WhoopRepository,
    maxHrBpm: Int,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {

    private val rowsReader = OuraTodayRowsReader(repo, zone, { maxHrBpm }, nowSec)

    /** Null only when neither half could be read; an empty ring still yields a snapshot that says so. */
    suspend fun snapshot(deviceId: String, estimateStages: Boolean): OuraCoachSnapshot? {
        val now = nowSec()
        val utcOffsetSec = zone.getOffset(now * 1000L) / 1000
        val nights = runCatching { readNights(deviceId, now, estimateStages) }
        val readiness = runCatching { readReadiness(deviceId, estimateStages) }
        if (nights.isFailure && readiness.isFailure) return null
        return OuraCoachSnapshot(
            nights = nights.getOrDefault(emptyList()),
            readiness = readiness.getOrNull(),
            utcOffsetSec = utcOffsetSec,
        )
    }

    /**
     * The newest [OuraCoachContext.MAX_NIGHTS] nights, each built the way the Sleep screen builds the night
     * at that offset: the full night list for the timing baselines, that night's own HR and motion, and the
     * 120-day skin-temperature lookback the Sleep screen uses.
     */
    private suspend fun readNights(deviceId: String, now: Long, estimateStages: Boolean): List<OuraCoachNight> {
        val dayKeyOf = rowsReader.dayKeyOf
        val from = now - SLEEP_LOOKBACK_DAYS * SEC_PER_DAY
        val sessions = repo.sleepSessionsForDevice(deviceId, from, now, limit = SESSION_LIMIT)
        val nights = OuraSleepMapper.selectNights(sessions, dayKeyOf)
        if (nights.isEmpty()) return emptyList()
        val skinTempByDay = rowsReader.readDailyMetrics(deviceId, from, now).skinTempByDay

        return nights.take(OuraCoachContext.MAX_NIGHTS).indices.mapNotNull { offset ->
            val night = nights[offset]
            val ui = OuraSleepMapper.build(
                OuraSleepInputs(
                    nights = nights,
                    selectedOffset = offset,
                    hr = rowsReader.readHr(deviceId, night.effectiveStartTs, night.endTs),
                    motion = rowsReader.readMotionNight(deviceId, night),
                    acm = readSleepAcm(repo, deviceId, night),
                    skinTempByDay = skinTempByDay,
                    utcOffsetSec = zone.getOffset(night.endTs * 1000L) / 1000,
                    dayKeyOf = dayKeyOf,
                    dateLabelOf = ::dateLabel,
                    rawSessionCount = sessions.size,
                    estimateStages = estimateStages,
                ),
            )
            if (ui.status == OuraSleepStatus.READY) toNight(ui) else null
        }
    }

    /** Readiness (est.) exactly as the Today screen builds it, from the Today screen's own rows. */
    private suspend fun readReadiness(deviceId: String, estimateStages: Boolean): OuraCoachReadiness? {
        val r = rowsReader.load(deviceId)
        val today = OuraTodayMapper.build(
            OuraTodayInputs(
                nights = r.nights,
                latestNightHr = r.latestNightHr,
                latestNightMotion = r.latestNightMotion,
                latestNightAcm = r.latestNightAcm,
                estimatedSleepMin = r.estimatedSleepMin,
                priorResting = r.priorResting,
                skinTempByDay = r.skinTempByDay,
                dailyLoad = r.dailyLoad,
                activityToday = r.activityToday,
                strainToday = r.strainToday,
                utcOffsetSec = r.utcOffsetSec,
                nowSec = r.nowSec,
                dayKeyOf = rowsReader.dayKeyOf,
                dateLabel = r.dateLabel,
                needsPairing = false,
                ring = RingStatusUi(),
                estimateStages = estimateStages,
            ),
        )
        val ring = today.ring(TodayRingKind.READINESS) ?: return null
        val band = ReadinessBand.values().firstOrNull { it.display == ring.bandLabel }
        return OuraCoachReadiness(
            score = ring.value,
            band = ring.bandLabel,
            tier = when (band) {
                ReadinessBand.LOW -> OuraCoachTier.LOW
                ReadinessBand.MODERATE -> OuraCoachTier.MODERATE
                ReadinessBand.HIGH -> OuraCoachTier.HIGH
                null -> null
            },
            confidence = today.readinessConfidence,
            note = ring.note,
            contributors = today.readinessContributors.map(::contributor),
        )
    }

    private fun toNight(ui: OuraSleepUiState): OuraCoachNight {
        val summary = ui.summary
        val stages = ui.stages
        val hr = ui.hr
        val bandLabel = ui.score?.bandLabel
        return OuraCoachNight(
            dayLabel = ui.selector.dateLabel,
            score = ui.score?.value,
            band = bandLabel,
            scoreBelowGood = bandLabel == ScoreLabel.FAIR.display || bandLabel == ScoreLabel.PAY_ATTENTION.display,
            stagesEstimated = ui.stagesEstimated,
            asleepMin = summary?.totalSleepMin,
            inBedMin = summary?.timeInBedMin,
            efficiencyPct = summary?.efficiencyPercent,
            latencyMin = summary?.latencyMin,
            awakenings = summary?.awakenings,
            awakeMin = stages?.awakeMin?.roundToInt(),
            lightMin = stages?.lightMin?.roundToInt(),
            deepMin = stages?.deepMin?.roundToInt(),
            remMin = stages?.remMin?.roundToInt(),
            restingBpm = hr?.restingBpm,
            lowestBpm = hr?.lowestBpm,
            tempDeviationC = ui.skinTemp?.deviationC,
            contributors = ui.contributors.map(::contributor),
            onsetTs = stages?.onsetTs,
            wakeTs = stages?.wakeTs,
            segments = stages?.segments.orEmpty().map { OuraCoachSegment(it.startTs, it.endTs, stageLetter(it.stage)) },
        )
    }

    private fun contributor(c: ContributorUi) = OuraCoachContributor(c.key, c.score, c.bandLabel, c.reason)

    /** Locale-fixed like every other figure in the coach prompt, so the same night reads the same everywhere. */
    private fun dateLabel(wakeTs: Long): String =
        SimpleDateFormat("EEE d MMM", Locale.US).apply { timeZone = zone }.format(Date(wakeTs * 1000L))

    private fun stageLetter(stage: SleepStage): Char = when (stage) {
        SleepStage.WAKE -> 'W'
        SleepStage.LIGHT -> 'L'
        SleepStage.DEEP -> 'D'
        SleepStage.REM -> 'R'
    }

    private companion object {
        const val SEC_PER_DAY = 86_400L
        /** The Sleep screen's lookback, so a night's timing baselines match the screen. */
        const val SLEEP_LOOKBACK_DAYS = 120L
        const val SESSION_LIMIT = 500
    }
}
