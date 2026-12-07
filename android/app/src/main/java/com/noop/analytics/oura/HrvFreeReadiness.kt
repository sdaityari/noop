package com.noop.analytics.oura

/*
 * HrvFreeReadiness.kt — a readiness ESTIMATE that uses no HRV, respiratory rate or SpO2.
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt. Pure, deterministic, DB-free. Not Charge, not
 * `ReadinessEngine`, not an Oura score: copy must call it "Readiness (est.)".
 */

/** HRV-free readiness scorer. */
object HrvFreeReadiness {

    /**
     * Method. Six contributors, each 0-100 from a [Curve] in [ScoringConfig.Readiness], combined as a
     * weighted mean over the available ones (missing drop out; weights renormalise):
     *
     *  1. previous_night: last night's [SleepScoreResult] score, passed through.
     *  2. sleep_balance: sum of slept minutes / (need x nights) over up to the last 14 nights (at least
     *     3 with data); surplus never banks above 100.
     *  3. resting_hr: last night's resting HR minus the median of up to 14 prior nights (at least 3).
     *  4. temperature: absolute skin-temperature deviation from [TempDeviation]; unavailable while that
     *     is still building a baseline.
     *  5. activity_load: acute:chronic ratio of daily HR load — mean of the last 3 days over the mean of
     *     up to 14 days (at least 5 days with data); 100 on the plateau, falling at both extremes.
     *  6. regularity: mean absolute deviation of recent sleep midpoints from their own circular mean
     *     (up to 14 nights, at least 3).
     *
     * Baselines start short (3 nights) and lengthen with data (to 14). Gating: a number needs at least
     * [ScoringConfig.Readiness.minContributors] available contributors AND previous_night among them;
     * otherwise [OuraScoreState.BUILDING_BASELINE] with "n of 4 inputs".
     *
     * Confidence is Low below 7 baseline days, Medium for 7-13, High from 14, where baselineDays is the
     * shorter of the resting-HR baseline and the sleep history (the weakest link). While no number is
     * shown the confidence is Low.
     *
     * Limits: no HRV or respiratory-rate signal exists on this ring, so this is a simpler model than
     * any HRV-based readiness by construction and must not be compared with one. All weights and curves
     * are unvalidated proposals; the score is an estimate.
     */
    fun score(input: ReadinessInput): ReadinessResult {
        val cfg = ScoringConfig.Readiness
        val base = ScoringConfig.Baseline

        val sleepNights = input.sleepHistory.mapNotNull { it.totalSleepMin }.takeLast(base.targetNights)
        val priorRhr = input.priorRestingHr.filterNotNull().takeLast(base.targetNights)

        val contributors = listOf(
            previousNight(input.previousNightScore),
            sleepBalance(sleepNights, input.sleepNeedMin),
            restingHr(input.restingHrLastNight, priorRhr),
            temperature(input.tempDeviation),
            activityLoad(input.dailyLoadHistory),
            regularity(input.sleepTimings),
        )
        val baselineDays = minOf(priorRhr.size, sleepNights.size)
        val (raw, n) = OuraScoringMath.combine(contributors)
        val prevOk = contributors.first().score != null

        if (raw == null || n < cfg.minContributors || !prevOk) {
            val note = if (!prevOk) {
                "Needs last night's sleep score; $n of ${cfg.minContributors} inputs available."
            } else {
                "$n of ${cfg.minContributors} inputs available."
            }
            return ReadinessResult(
                score = null, scoreExact = null, band = null, label = null,
                state = OuraScoreState.BUILDING_BASELINE, statusNote = note, contributors = contributors,
                confidence = ReadinessConfidence.LOW, baselineDays = baselineDays,
                availableContributors = n, requiredContributors = cfg.minContributors,
                configVersion = ScoringConfig.VERSION,
            )
        }
        val band = when {
            raw >= cfg.bandHighMin -> ReadinessBand.HIGH
            raw >= cfg.bandModerateMin -> ReadinessBand.MODERATE
            else -> ReadinessBand.LOW
        }
        val confidence = when {
            baselineDays >= base.confidenceHighFromNights -> ReadinessConfidence.HIGH
            baselineDays >= base.confidenceMediumFromNights -> ReadinessConfidence.MEDIUM
            else -> ReadinessConfidence.LOW
        }
        return ReadinessResult(
            score = Math.round(raw).toInt(), scoreExact = raw, band = band, label = ScoreLabel.forScore(raw),
            state = OuraScoreState.ESTIMATE, statusNote = "", contributors = contributors,
            confidence = confidence, baselineDays = baselineDays,
            availableContributors = n, requiredContributors = cfg.minContributors,
            configVersion = ScoringConfig.VERSION,
        )
    }

    private fun previousNight(score: Double?): Contributor {
        val w = ScoringConfig.Readiness.wPreviousNight
        return if (score == null) {
            OuraScoringMath.unscored("previous_night", OuraScoreState.NO_DATA_YET, w, "previous_night_missing", "No sleep score for last night.")
        } else {
            OuraScoringMath.scored("previous_night", score, w, "previous_night", "Last night's sleep score was ${Math.round(score)}.")
        }
    }

    private fun sleepBalance(nights: List<Double>, needMin: Double): Contributor {
        val cfg = ScoringConfig.Readiness
        val min = ScoringConfig.Baseline.minNights
        if (nights.size < min) {
            return OuraScoringMath.unscored(
                "sleep_balance", OuraScoreState.BUILDING_BASELINE, cfg.wSleepBalance, "sleep_balance_building",
                "Building your sleep balance: ${nights.size} of $min nights.",
            )
        }
        val ratio = nights.sum() / (needMin * nights.size)
        val avg = nights.sum() / nights.size
        return OuraScoringMath.scored(
            "sleep_balance", cfg.sleepBalanceRatio.at(ratio), cfg.wSleepBalance, "sleep_balance",
            "Averaging ${OuraScoringMath.fmtMin(avg)} a night over ${nights.size} nights against a ${OuraScoringMath.fmtMin(needMin)} need.",
        )
    }

    private fun restingHr(last: Double?, prior: List<Double>): Contributor {
        val cfg = ScoringConfig.Readiness
        val min = ScoringConfig.Baseline.minNights
        if (last == null) {
            return OuraScoringMath.unscored("resting_hr", OuraScoreState.NO_DATA_YET, cfg.wRestingHr, "resting_hr_missing", "No resting HR for last night.")
        }
        if (prior.size < min) {
            return OuraScoringMath.unscored(
                "resting_hr", OuraScoreState.BUILDING_BASELINE, cfg.wRestingHr, "resting_hr_building",
                "Building your resting-HR baseline: ${prior.size} of $min nights.",
            )
        }
        val median = OuraScoringMath.median(prior)!!
        val delta = last - median
        val sign = if (delta >= 0) "+" else "-"
        return OuraScoringMath.scored(
            "resting_hr", cfg.restingHrDeltaBpm.at(delta), cfg.wRestingHr, "resting_hr",
            "Resting HR ${Math.round(last)} bpm, $sign${Math.round(kotlin.math.abs(delta))} vs your ${prior.size}-night median of ${Math.round(median)}.",
        )
    }

    private fun temperature(t: TempDeviationResult?): Contributor {
        val cfg = ScoringConfig.Readiness
        val dev = t?.deviationC
        if (t == null || t.state != OuraScoreState.ESTIMATE || dev == null) {
            val state = t?.state?.takeIf { it == OuraScoreState.BUILDING_BASELINE } ?: OuraScoreState.NO_DATA_YET
            val reason = if (state == OuraScoreState.BUILDING_BASELINE) {
                "Building your temperature baseline: ${t?.baselineNights ?: 0} of ${t?.nightsNeeded ?: ScoringConfig.Baseline.minNights} nights."
            } else {
                "No skin-temperature reading for last night."
            }
            return OuraScoringMath.unscored("temperature", state, cfg.wTemperature, "temperature_unavailable", reason)
        }
        val signed = if (dev >= 0) "+" else "-"
        return OuraScoringMath.scored(
            "temperature", cfg.tempAbsDevC.at(kotlin.math.abs(dev)), cfg.wTemperature, "temperature",
            "Skin temperature $signed${"%.1f".format(java.util.Locale.US, kotlin.math.abs(dev))}\u00B0C from your baseline.",
        )
    }

    private fun activityLoad(history: List<DailyLoad>): Contributor {
        val cfg = ScoringConfig.Readiness
        val base = ScoringConfig.Baseline
        val chronic = history.mapNotNull { it.load }.takeLast(base.targetNights)
        if (chronic.size < cfg.chronicMinDays) {
            return OuraScoringMath.unscored(
                "activity_load", OuraScoreState.BUILDING_BASELINE, cfg.wActivityLoad, "activity_load_building",
                "Building your activity baseline: ${chronic.size} of ${cfg.chronicMinDays} days.",
            )
        }
        val acute = chronic.takeLast(cfg.acuteDays)
        val chronicMean = chronic.sum() / chronic.size
        if (chronicMean <= 0.0) {
            return OuraScoringMath.unscored(
                "activity_load", OuraScoreState.NO_DATA_YET, cfg.wActivityLoad, "activity_load_zero",
                "No recent HR-based activity load to compare against.",
            )
        }
        val ratio = (acute.sum() / acute.size) / chronicMean
        val desc = when {
            ratio < cfg.loadLightBelow -> "lighter than"
            ratio > cfg.loadHeavyAbove -> "heavier than"
            else -> "in line with"
        }
        return OuraScoringMath.scored(
            "activity_load", cfg.loadRatio.at(ratio), cfg.wActivityLoad, "activity_load",
            "The last ${acute.size} days of activity were $desc your ${chronic.size}-day norm.",
        )
    }

    private fun regularity(timings: List<NightTiming>): Contributor {
        val cfg = ScoringConfig.Readiness
        val base = ScoringConfig.Baseline
        val recent = timings.takeLast(base.targetNights)
        if (recent.size < base.minNights) {
            return OuraScoringMath.unscored(
                "regularity", OuraScoreState.BUILDING_BASELINE, cfg.wRegularity, "regularity_building",
                "Building your sleep-regularity baseline: ${recent.size} of ${base.minNights} nights.",
            )
        }
        val dev = OuraScoringMath.meanAbsCircularDeviationMin(recent.map { OuraScoringMath.midpointMinuteOfDay(it) })!!
        return OuraScoringMath.scored(
            "regularity", cfg.regularityDeviationMin.at(dev), cfg.wRegularity, "regularity",
            "Sleep midpoint has varied by about ${Math.round(dev)} min over ${recent.size} nights.",
        )
    }
}
