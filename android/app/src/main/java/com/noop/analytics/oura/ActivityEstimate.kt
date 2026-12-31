package com.noop.analytics.oura

import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * ActivityEstimate.kt — daytime activity from the ring's MET series, motion windows and heart rate.
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt. Pure, deterministic, DB-free. Always an
 * estimate. The ring sends no step count; the one here is estimated from its MET series.
 */

/** Motion + HR activity estimator. */
object ActivityEstimate {

    /**
     * Method.
     *  - Scope: [ActivityInput.dayStartTs, dayEndTs) minus [ActivityInput.excludedRanges] (sleep).
     *  - motionMinutes: the sum of the ring's own `motion_seconds` / 60 (never sample count x cadence).
     *  - activeMinutes: minutes of sustained effort by the ring's MET (see [boutMinutes]) Heart rate does not add to them.
     *  - hrLoad: an Edwards-style zone-weighted load in "load units" (minutes in each %HRR zone x its
     *    weight). Each HR sample covers the time to the next sample, capped, so a gap in HR is never
     *    filled. Needs restingHrBpm and maxHrBpm with a usable reserve, else null (never guessed).
     *  - inactivityBlocks: with a MET series, runs of at least the configured length below the rest MET
     *    (still and worn). Without one: gaps between consecutive motion windows of at least the configured length,
     *    clipped around excluded ranges. A gap is STILL_WORN only if enough of its 5-minute buckets hold
     *    an HR sample; otherwise UNKNOWN (the ring may have been off the finger). The day's leading and
     *    trailing stretches are not reported, because wear there cannot be known.
     *  - hrCoverage: HR-covered share of waking time, so a view can caption how much of the day the
     *    numbers rest on.
     *
     * Limits: ring daytime HR is sparse and quality-filtered; motion windows are motion-gated (a gap can
     * mean stillness or no wear); windows are treated as instants when measuring gaps. The load is on
     * its own scale and is not comparable to Effort, strain or any Oura figure. Exercise HR is
     * reported as [OuraScoreState.NOT_FROM_RING], as are steps on a day with no MET.
     */
    fun estimate(input: ActivityInput): ActivityEstimateResult {
        val cfg = ScoringConfig.Activity
        val excluded = input.excludedRanges.sortedBy { it.startTs }
        val dayRange = TsRange(input.dayStartTs, input.dayEndTs)

        val motion = input.motion
            .filter { it.ts >= dayRange.startTs && it.ts < dayRange.endTs && !inAny(it.ts, excluded) }
            .sortedBy { it.ts }
        val hr = input.hr
            .filter {
                it.ts >= dayRange.startTs && it.ts < dayRange.endTs && !inAny(it.ts, excluded) &&
                    it.bpm in ScoringConfig.Hr.plausibleMinBpm..ScoringConfig.Hr.plausibleMaxBpm
            }
            .sortedBy { it.ts }

        val wakingSec = (dayRange.endTs - dayRange.startTs) - overlapSec(dayRange, excluded)
        val met = input.met.filter { it.ts >= dayRange.startTs && it.ts < dayRange.endTs && !inAny(it.ts, excluded) }
        if (motion.isEmpty() && hr.isEmpty() && met.isEmpty()) {
            return ActivityEstimateResult(
                state = OuraScoreState.NO_DATA_YET, motionMinutes = 0.0, activeMinutes = 0,
                inactivityBlocks = emptyList(), longestStillMin = null, hrLoad = null,
                loadNote = "No motion or heart-rate data for this day.",
                zoneMinutes = List(cfg.zoneFloors.size) { 0.0 }, hrCoveredMin = 0.0, hrCoverage = 0.0,
                stepsState = OuraScoreState.NOT_FROM_RING, exerciseHrState = OuraScoreState.NOT_FROM_RING,
                configVersion = ScoringConfig.VERSION,
            )
        }

        val motionMinutes = motion.sumOf { it.motionSeconds.toLong() } / 60.0

        // Reserve for HR load / elevated minutes.
        val rest = input.restingHrBpm
        val max = input.maxHrBpm
        val reserve = if (rest != null && max != null && max - rest >= cfg.minHrReserveBpm) max - rest else null
        val loadNote = when {
            reserve != null -> ""
            rest == null && max == null -> "Resting and max HR are needed for the load; neither is set."
            rest == null -> "Resting HR is needed for the load."
            max == null -> "Max HR is needed for the load."
            else -> "Max HR must be at least ${cfg.minHrReserveBpm.toInt()} bpm above resting HR."
        }

        val zoneSec = DoubleArray(cfg.zoneFloors.size)
        var coveredSec = 0L

        // HR coverage and zones: each sample covers up to maxHrSampleGapSec, clipped to waking time.
        for (i in hr.indices) {
            val p = hr[i]
            val nextTs = if (i + 1 < hr.size) hr[i + 1].ts else Long.MAX_VALUE
            val spanEnd = minOf(p.ts + minOf(nextTs - p.ts, cfg.maxHrSampleGapSec), dayRange.endTs)
            for (piece in clip(TsRange(p.ts, spanEnd), excluded)) {
                val len = piece.endTs - piece.startTs
                coveredSec += len
                if (reserve != null) {
                    val frac = (p.bpm - rest!!) / reserve
                    val z = zoneIndex(frac)
                    if (z >= 0) zoneSec[z] += len.toDouble()
                }
            }
        }

        // Sustained effort. A set of minutes, so a row stored twice after a history re-read counts once.
        // Heart rate is left to hrLoad: counting raised-heart-rate minutes here added hours to quiet days.
        val activeMinuteSet = boutMinutes(met.filter { it.met >= cfg.activeMinuteMet }.map { it.ts / 60 }.toSet())

        // One value per minute, so a row stored twice after a history re-read counts once.
        val stepMinutes = met.associate { it.ts / 60 to it.met }.toSortedMap().map { (minute, value) ->
            minute * 60 to
                ((value - cfg.stepRestMet).coerceAtLeast(0.0) * cfg.stepsPerMetMinute).coerceAtMost(cfg.maxStepsPerMinute)
        }
        val steps = if (stepMinutes.isEmpty()) null else stepMinutes.sumOf { it.second }.roundToInt()

        val zoneMinutes = zoneSec.map { it / 60.0 }
        val hrLoad = if (reserve != null) zoneMinutes.indices.sumOf { zoneMinutes[it] * cfg.zoneWeights[it] } else null
        // The motion windows never leave a long enough gap on a ring that keeps sending them, so MET decides when it can.
        val blocks = if (met.isEmpty()) inactivity(motion, hr, excluded) else stillFromMet(met)
        val longestStill = blocks.filter { it.kind == InactivityKind.STILL_WORN }.maxOfOrNull { it.minutes }

        return ActivityEstimateResult(
            state = OuraScoreState.ESTIMATE, motionMinutes = motionMinutes,
            activeMinutes = activeMinuteSet.size, inactivityBlocks = blocks, longestStillMin = longestStill,
            hrLoad = hrLoad, loadNote = loadNote, zoneMinutes = zoneMinutes,
            hrCoveredMin = coveredSec / 60.0,
            hrCoverage = if (wakingSec > 0) (coveredSec.toDouble() / wakingSec).coerceIn(0.0, 1.0) else 0.0,
            stepsState = if (steps != null) OuraScoreState.ESTIMATE else OuraScoreState.NOT_FROM_RING,
            exerciseHrState = OuraScoreState.NOT_FROM_RING,
            configVersion = ScoringConfig.VERSION,
            steps = steps,
            stepMinutes = stepMinutes,
        )
    }

    /**
     * The minutes of every walking-length bout: moving minutes no more than the allowed pause apart, kept when
     * there are enough of them. Here a moving minute is one at or above [ScoringConfig.Activity.activeMinuteMet]. A short pause inside a kept bout counts as part of it.
     */
    private fun boutMinutes(moving: Set<Long>): List<Long> {
        val cfg = ScoringConfig.Activity
        val bouts = ArrayList<MutableList<Long>>()
        for (m in moving.sorted()) {
            val bout = bouts.lastOrNull()
            if (bout != null && m - bout.last() <= cfg.activeBoutMaxPauseMin + 1) bout.add(m) else bouts.add(mutableListOf(m))
        }
        return bouts.filter { it.size >= cfg.activeBoutMinMinutes }.flatMap { (it.first()..it.last()).toList() }
    }

    private fun zoneIndex(frac: Double): Int {
        val floors = ScoringConfig.Activity.zoneFloors
        var z = -1
        for (i in floors.indices) if (frac >= floors[i]) z = i
        return z
    }

    /** Runs of consecutive minutes at rest by the ring's MET. A minute with no MET ends a run: wear is unknown. */
    private fun stillFromMet(met: List<MetMinute>): List<InactivityBlock> {
        val cfg = ScoringConfig.Activity
        val still = met.filter { it.met < cfg.stepRestMet }.map { it.ts / 60 }.toSortedSet()
        val runs = ArrayList<LongRange>()
        for (m in still) {
            val run = runs.lastOrNull()
            if (run != null && m == run.last + 1) runs[runs.lastIndex] = run.first..m else runs.add(m..m)
        }
        return runs.filter { it.last - it.first + 1 >= cfg.inactivityMinGapMin }
            .map { InactivityBlock(it.first * 60, (it.last + 1) * 60, InactivityKind.STILL_WORN) }
    }

    private fun inactivity(motion: List<MotionWindow>, hr: List<HrPoint>, excluded: List<TsRange>): List<InactivityBlock> {
        val cfg = ScoringConfig.Activity
        val minGapSec = cfg.inactivityMinGapMin * 60L
        val out = ArrayList<InactivityBlock>()
        for (i in 0 until motion.size - 1) {
            val gap = TsRange(motion[i].ts, motion[i + 1].ts)
            if (gap.endTs - gap.startTs < minGapSec) continue
            for (piece in clip(gap, excluded)) {
                if (piece.endTs - piece.startTs < minGapSec) continue
                val buckets = ceil((piece.endTs - piece.startTs).toDouble() / cfg.hrCoverageBucketSec).toInt()
                val covered = hr
                    .filter { it.ts >= piece.startTs && it.ts < piece.endTs }
                    .map { (it.ts - piece.startTs) / cfg.hrCoverageBucketSec }
                    .toSet().size
                val kind = if (covered.toDouble() / buckets >= cfg.stillMinHrCoverage) InactivityKind.STILL_WORN else InactivityKind.UNKNOWN
                out.add(InactivityBlock(piece.startTs, piece.endTs, kind))
            }
        }
        return out
    }

    private fun inAny(ts: Long, ranges: List<TsRange>): Boolean = ranges.any { ts >= it.startTs && ts < it.endTs }

    private fun overlapSec(r: TsRange, excluded: List<TsRange>): Long =
        excluded.sumOf { maxOf(0L, minOf(r.endTs, it.endTs) - maxOf(r.startTs, it.startTs)) }

    /** [r] with every excluded range cut out; pieces come back in time order. */
    private fun clip(r: TsRange, excluded: List<TsRange>): List<TsRange> {
        var pieces = listOf(r)
        for (x in excluded) {
            pieces = pieces.flatMap { p ->
                if (x.endTs <= p.startTs || x.startTs >= p.endTs) {
                    listOf(p)
                } else {
                    buildList {
                        if (x.startTs > p.startTs) add(TsRange(p.startTs, x.startTs))
                        if (x.endTs < p.endTs) add(TsRange(x.endTs, p.endTs))
                    }
                }
            }
        }
        return pieces.filter { it.endTs > it.startTs }
    }
}
