package com.noop.analytics.oura

import kotlin.math.abs

/*
 * SleepScore.kt — a 0-100 on-device sleep score with seven visible contributors.
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt. Pure, deterministic, DB-free. Built ONLY on
 * the ring's own hypnogram, motion windows and prior-night timings; NOOP does not re-stage the night.
 */

/** Sleep score scorer. */
object SleepScore {

    private const val SEC_PER_MIN = 60.0

    /**
     * Method. Seven contributors, each a 0-100 sub-score from a piecewise-linear [Curve] in
     * [ScoringConfig.Sleep], combined as a weighted mean over the contributors that are available
     * (missing ones drop out and the weights renormalise):
     *
     *  1. total_sleep: asleep minutes / personal need ([SleepScoreInput.sleepNeedMin]); surplus never
     *     scores above 100.
     *  2. efficiency: asleep / (asleep + awake) inside the ring's session (NOT asleep / time in bed).
     *  3. restfulness: ring motion seconds per second asleep, blended with interior awakenings per
     *     hour asleep; if motion is unavailable (null) it falls back to awakenings alone.
     *  4. rem and 5. deep: share of asleep time; unavailable when staging is sparse.
     *  6. latency: minutes from session start to the first sustained (>= 10 min) non-wake stretch.
     *     Only observable when the hypnogram starts awake near the session start; if the ring's first
     *     segment is already sleep the latency is unknown and is NOT scored as 0.
     *  7. timing_regularity: how far tonight's sleep midpoint sits from the circular mean midpoint of
     *     up to the last 14 prior nights. Needs at least 3 prior nights (a first-ever night has
     *     [OuraScoreState.BUILDING_BASELINE] here and is scored on the other six).
     *
     * Gating: a number is returned only with at least [ScoringConfig.Sleep.minContributors] available
     * contributors; otherwise [OuraScoreState.BUILDING_BASELINE] with a [SleepScoreResult.statusNote].
     * A session with no segments, or no asleep time, is [OuraScoreState.NO_DATA_YET].
     *
     * Limits: stages are the ring's, whose accuracy NOOP cannot check; restfulness depends on
     * motion-gated windows (an empty list is read as "no motion", so an unsynced ring can look perfectly
     * still); timing uses only the user's own recent history, not an ideal bedtime. Every weight and
     * curve is an unvalidated proposal. The result is an estimate, never an Oura score.
     */
    fun score(input: SleepScoreInput): SleepScoreResult {
        val cfg = ScoringConfig.Sleep
        val sessionSec = input.sessionEndTs - input.sessionStartTs
        val segs = normalize(input)

        var asleep = 0L
        var awake = 0L
        var deep = 0L
        var rem = 0L
        var light = 0L
        for (s in segs) {
            val len = s.endTs - s.startTs
            when (s.stage) {
                SleepStage.WAKE -> awake += len
                SleepStage.LIGHT -> { light += len; asleep += len }
                SleepStage.DEEP -> { deep += len; asleep += len }
                SleepStage.REM -> { rem += len; asleep += len }
            }
        }
        if (sessionSec <= 0L || segs.isEmpty() || asleep <= 0L) {
            val note = if (segs.isEmpty() || sessionSec <= 0L) "No sleep session data." else "No sleep recorded in the session."
            return SleepScoreResult(
                score = null, scoreExact = null, label = null, state = OuraScoreState.NO_DATA_YET,
                statusNote = note, contributors = allUnscored(OuraScoreState.NO_DATA_YET, "no_sleep_data", note),
                summary = null, availableContributors = 0, configVersion = ScoringConfig.VERSION,
            )
        }

        val awakenings = countAwakenings(segs)
        val latencyMin = latencyMinutes(segs, input.sessionStartTs)
        val asleepMin = asleep / SEC_PER_MIN
        val efficiency = asleep.toDouble() / (asleep + awake)
        val summary = SleepSummary(
            totalSleepMin = asleepMin, timeInBedMin = sessionSec / SEC_PER_MIN, efficiency = efficiency,
            latencyMin = latencyMin, awakenings = awakenings, deepMin = deep / SEC_PER_MIN,
            remMin = rem / SEC_PER_MIN, lightMin = light / SEC_PER_MIN, awakeMin = awake / SEC_PER_MIN,
        )

        val contributors = listOf(
            totalSleep(asleepMin, input.sleepNeedMin),
            efficiencyContributor(efficiency),
            restfulness(input, asleep, awakenings),
            stageShare("rem", rem, asleep, cfg.wRem, cfg.remPct, input.stagingSparse),
            stageShare("deep", deep, asleep, cfg.wDeep, cfg.deepPct, input.stagingSparse),
            latencyContributor(latencyMin, segs),
            timing(input),
        )
        val (raw, n) = OuraScoringMath.combine(contributors)
        if (raw == null || n < cfg.minContributors) {
            val note = "$n of ${cfg.minContributors} inputs available."
            return SleepScoreResult(
                score = null, scoreExact = null, label = null, state = OuraScoreState.BUILDING_BASELINE,
                statusNote = note, contributors = contributors, summary = summary,
                availableContributors = n, configVersion = ScoringConfig.VERSION,
            )
        }
        return SleepScoreResult(
            score = Math.round(raw).toInt(), scoreExact = raw, label = ScoreLabel.forScore(raw),
            state = OuraScoreState.ESTIMATE, statusNote = "", contributors = contributors, summary = summary,
            availableContributors = n, configVersion = ScoringConfig.VERSION,
        )
    }

    /** Sort, clip to the session, drop empty/overlapping slivers. */
    private fun normalize(input: SleepScoreInput): List<SleepSegment> {
        val out = ArrayList<SleepSegment>()
        var cursor = input.sessionStartTs
        for (s in input.segments.sortedBy { it.startTs }) {
            val start = maxOf(s.startTs, cursor)
            val end = minOf(s.endTs, input.sessionEndTs)
            if (end <= start) continue
            out.add(SleepSegment(start, end, s.stage))
            cursor = end
        }
        return out
    }

    /** Wake segments with sleep on both sides, at least the configured length. */
    private fun countAwakenings(segs: List<SleepSegment>): Int {
        var n = 0
        for (i in 1 until segs.size - 1) {
            val s = segs[i]
            if (s.stage != SleepStage.WAKE) continue
            if (s.endTs - s.startTs < ScoringConfig.Sleep.minAwakeningSec) continue
            val sleepBefore = segs.subList(0, i).any { it.stage != SleepStage.WAKE }
            val sleepAfter = segs.subList(i + 1, segs.size).any { it.stage != SleepStage.WAKE }
            if (sleepBefore && sleepAfter) n++
        }
        return n
    }

    /** Minutes to the first sustained non-wake run, or null when unobservable. */
    private fun latencyMinutes(segs: List<SleepSegment>, sessionStart: Long): Double? {
        val cfg = ScoringConfig.Sleep
        val first = segs.first()
        if (first.stage != SleepStage.WAKE) return null
        if (first.startTs - sessionStart > cfg.latencySessionStartToleranceSec) return null
        var runStart = -1L
        var runEnd = -1L
        for (s in segs) {
            if (s.stage == SleepStage.WAKE) {
                runStart = -1L
                continue
            }
            if (runStart < 0L || s.startTs != runEnd) runStart = s.startTs
            runEnd = s.endTs
            if (runEnd - runStart >= cfg.sustainedSleepSec) {
                return (runStart - sessionStart) / SEC_PER_MIN
            }
        }
        return null
    }

    private fun totalSleep(asleepMin: Double, needMin: Double): Contributor {
        val cfg = ScoringConfig.Sleep
        val ratio = asleepMin / needMin
        return OuraScoringMath.scored(
            "total_sleep", cfg.totalSleepRatio.at(ratio), cfg.wTotalSleep, "total_sleep",
            "${OuraScoringMath.fmtMin(asleepMin)} asleep against a ${OuraScoringMath.fmtMin(needMin)} need.",
        )
    }

    private fun efficiencyContributor(eff: Double): Contributor {
        val cfg = ScoringConfig.Sleep
        return OuraScoringMath.scored(
            "efficiency", cfg.efficiency.at(eff), cfg.wEfficiency, "efficiency",
            "${Math.round(eff * 100)}% of the recorded session was spent asleep.",
        )
    }

    private fun restfulness(input: SleepScoreInput, asleepSec: Long, awakenings: Int): Contributor {
        val cfg = ScoringConfig.Sleep
        val perHour = awakenings / (asleepSec / 3600.0)
        val awakeScore = cfg.awakeningsPerHour.at(perHour)
        val word = if (awakenings == 1) "awakening" else "awakenings"
        val motion = input.motion
            ?: return OuraScoringMath.scored(
                "restfulness", awakeScore, cfg.wRestfulness, "restfulness_awakenings_only",
                "$awakenings $word; no motion data from the ring.",
            )
        val motionSec = motion
            .filter { it.ts >= input.sessionStartTs && it.ts < input.sessionEndTs }
            .sumOf { it.motionSeconds.toLong() }
        val motionScore = cfg.motionRatio.at(motionSec.toDouble() / asleepSec)
        val blended = cfg.restMotionWeight * motionScore + cfg.restAwakeningsWeight * awakeScore
        val norm = cfg.restMotionWeight + cfg.restAwakeningsWeight
        return OuraScoringMath.scored(
            "restfulness", blended / norm, cfg.wRestfulness, "restfulness",
            "$awakenings $word and ${OuraScoringMath.fmtMin(motionSec / SEC_PER_MIN)} of motion while asleep.",
        )
    }

    private fun stageShare(key: String, stageSec: Long, asleepSec: Long, w: Double, curve: Curve, sparse: Boolean): Contributor {
        if (sparse) {
            return OuraScoringMath.unscored(
                key, OuraScoreState.NO_DATA_YET, w, "${key}_staging_sparse",
                "The ring's staging was too sparse to score ${key.uppercase()} this night.",
            )
        }
        val pct = stageSec.toDouble() / asleepSec * 100.0
        return OuraScoringMath.scored(
            key, curve.at(pct), w, key, "${Math.round(pct)}% of sleep was ${key.uppercase()}.",
        )
    }

    private fun latencyContributor(latencyMin: Double?, segs: List<SleepSegment>): Contributor {
        val cfg = ScoringConfig.Sleep
        if (latencyMin == null) {
            return OuraScoringMath.unscored(
                "latency", OuraScoreState.NO_DATA_YET, cfg.wLatency, "latency_unobservable",
                "The ring's session starts after sleep onset, so time to fall asleep is unknown.",
            )
        }
        return OuraScoringMath.scored(
            "latency", cfg.latencyMin.at(latencyMin), cfg.wLatency, "latency",
            "About ${Math.round(latencyMin)} min to fall asleep.",
        )
    }

    private fun timing(input: SleepScoreInput): Contributor {
        val cfg = ScoringConfig.Sleep
        val base = ScoringConfig.Baseline
        val prior = input.priorNights.takeLast(base.targetNights)
        if (prior.size < base.minNights) {
            return OuraScoringMath.unscored(
                "timing_regularity", OuraScoreState.BUILDING_BASELINE, cfg.wTiming, "timing_building",
                "Building your sleep-timing baseline: ${prior.size} of ${base.minNights} nights.",
            )
        }
        val tonightMid = OuraScoringMath.midpointMinuteOfDay(
            NightTiming(input.sessionStartTs, input.sessionEndTs, input.utcOffsetSec),
        )
        val mean = OuraScoringMath.circularMeanMin(prior.map { OuraScoringMath.midpointMinuteOfDay(it) })!!
        val diff = OuraScoringMath.circularDiffMin(tonightMid, mean)
        val dir = when {
            abs(diff) < 1.0 -> "right on"
            diff > 0 -> "later than"
            else -> "earlier than"
        }
        val reason = if (dir == "right on") {
            "Sleep midpoint was right on your recent usual."
        } else {
            "Sleep midpoint was ${Math.round(abs(diff))} min $dir your recent usual."
        }
        return OuraScoringMath.scored("timing_regularity", cfg.timingDeviationMin.at(abs(diff)), cfg.wTiming, "timing_regularity", reason)
    }

    private fun allUnscored(state: OuraScoreState, code: String, reason: String): List<Contributor> {
        val cfg = ScoringConfig.Sleep
        return listOf(
            "total_sleep" to cfg.wTotalSleep, "efficiency" to cfg.wEfficiency,
            "restfulness" to cfg.wRestfulness, "rem" to cfg.wRem, "deep" to cfg.wDeep,
            "latency" to cfg.wLatency, "timing_regularity" to cfg.wTiming,
        ).map { (k, w) -> OuraScoringMath.unscored(k, state, w, code, reason) }
    }
}
