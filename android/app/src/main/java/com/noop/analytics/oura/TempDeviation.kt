package com.noop.analytics.oura

/*
 * TempDeviation.kt — nightly finger skin temperature versus a rolling personal baseline.
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt. Pure, deterministic, DB-free.
 */

/** Nightly skin-temperature deviation scorer. */
object TempDeviation {

    private const val F_PER_C = 9.0 / 5.0

    /**
     * Tonight's mean skin temperature minus the MEDIAN of the last up-to-[ScoringConfig.Baseline.targetNights]
     * prior usable nights (tonight excluded), reported in degrees C and F.
     *
     * Method: the baseline starts as soon as [ScoringConfig.Baseline.minNights] prior nights exist and
     * lengthens as more accumulate, up to the target. Below the minimum the result is
     * [OuraScoreState.BUILDING_BASELINE] with the nights-so-far count and no deviation. The deviation in
     * F is the C deviation x 1.8 (a difference, so no +32). Status uses the neutral thresholds in
     * [ScoringConfig.Temp]; it makes no health claim.
     *
     * Limits: finger skin temperature is only comparable across the same ring, and a nightly mean is
     * only as good as the wear gating that produced it (caller's job). Nights outside the plausible
     * range are ignored, as are nights with no reading; nothing is interpolated. A short baseline
     * (3-13 nights) is flagged via [TempDeviationResult.baselineIsShort].
     */
    fun compute(input: TempDeviationInput): TempDeviationResult {
        val cfg = ScoringConfig.Temp
        val base = ScoringConfig.Baseline

        fun ok(v: Double?): Double? = v?.takeIf { it in cfg.plausibleMinC..cfg.plausibleMaxC }

        val prior = input.priorNights.mapNotNull { ok(it.meanC) }.takeLast(base.targetNights)
        val tonightC = ok(input.tonight?.meanC)

        if (tonightC == null) {
            return TempDeviationResult(
                state = OuraScoreState.NO_DATA_YET, status = TempStatus.NO_DATA,
                tonightC = null, tonightF = null, baselineC = null, baselineF = null,
                deviationC = null, deviationF = null,
                baselineNights = prior.size, nightsNeeded = base.minNights,
                baselineIsShort = prior.size < base.targetNights,
                configVersion = ScoringConfig.VERSION,
            )
        }
        if (prior.size < base.minNights) {
            return TempDeviationResult(
                state = OuraScoreState.BUILDING_BASELINE, status = TempStatus.BUILDING_BASELINE,
                tonightC = tonightC, tonightF = toF(tonightC), baselineC = null, baselineF = null,
                deviationC = null, deviationF = null,
                baselineNights = prior.size, nightsNeeded = base.minNights, baselineIsShort = true,
                configVersion = ScoringConfig.VERSION,
            )
        }
        val baseline = OuraScoringMath.median(prior)!!
        val dev = tonightC - baseline
        val status = when {
            kotlin.math.abs(dev) <= cfg.nearBaselineC -> TempStatus.NEAR_BASELINE
            dev > 0 && dev <= cfg.notableC -> TempStatus.SLIGHTLY_ABOVE
            dev < 0 && -dev <= cfg.notableC -> TempStatus.SLIGHTLY_BELOW
            dev > 0 -> TempStatus.ABOVE
            else -> TempStatus.BELOW
        }
        return TempDeviationResult(
            state = OuraScoreState.ESTIMATE, status = status,
            tonightC = tonightC, tonightF = toF(tonightC),
            baselineC = baseline, baselineF = toF(baseline),
            deviationC = dev, deviationF = dev * F_PER_C,
            baselineNights = prior.size, nightsNeeded = base.minNights,
            baselineIsShort = prior.size < base.targetNights,
            configVersion = ScoringConfig.VERSION,
        )
    }

    private fun toF(c: Double): Double = c * F_PER_C + 32.0
}
