package com.noop.analytics.oura

/*
 * ScoringConfig.kt — every weight and threshold the Oura on-device scorers use, in ONE place.
 *
 * Android-only, deliberately: these scorers have NO Swift twin (docs/OURA_VIEWS_SPEC.md §1.5 allows an
 * explicit "Android-only" note). If a Swift twin is added later, port this file value for value and pin
 * the two with the standalone-`swiftc` oracle described in AGENTS.md.
 *
 * Retuning rule: change numbers HERE, bump [ScoringConfig.VERSION], and re-run the tests. Scorer logic
 * must not contain a literal that belongs to a score. Every value below is an initial PROPOSAL
 * (nothing is validated against an external ground truth — there is none for this ring), which is why
 * every score built from it is labelled an estimate.
 */

/**
 * A piecewise-linear curve through ascending-x points, clamped flat outside the first and last point.
 * Used to turn a raw measurement (minutes, a ratio, bpm) into a 0-100 sub-score. Pure and immutable.
 */
class Curve(vararg points: Pair<Double, Double>) {
    private val pts: List<Pair<Double, Double>> = points.sortedBy { it.first }

    init {
        require(pts.size >= 2) { "a curve needs at least two points" }
    }

    /** The curve's value at [x]: linear between neighbouring points, flat beyond the ends. */
    fun at(x: Double): Double {
        if (x <= pts.first().first) return pts.first().second
        if (x >= pts.last().first) return pts.last().second
        for (i in 1 until pts.size) {
            val (x1, y1) = pts[i]
            if (x <= x1) {
                val (x0, y0) = pts[i - 1]
                return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
            }
        }
        return pts.last().second
    }
}

/** The single versioned home of all scoring weights and thresholds. See the file header. */
object ScoringConfig {

    /** Bump on ANY change to a number below, so a stored score can be traced to the config that made it. */
    const val VERSION: String = "oura-scoring-0.1.0"

    /** Score-to-label bands shared by every 0-100 contributor and score. */
    object Labels {
        const val optimalMin: Double = 85.0
        const val goodMin: Double = 70.0
        const val fairMin: Double = 55.0
    }

    /**
     * Baseline growth rule shared by every rolling personal baseline: start with as few as [minNights]
     * prior nights, and use more as they exist, up to [targetNights]. Confidence tiers key off the same
     * night counts.
     */
    object Baseline {
        const val minNights: Int = 3
        const val targetNights: Int = 14
        const val confidenceMediumFromNights: Int = 7
        const val confidenceHighFromNights: Int = 14
    }

    /** Plausible physiological HR range shared by every HR consumer (matches OuraIbiHr's gate). */
    object Hr {
        const val plausibleMinBpm: Int = 30
        const val plausibleMaxBpm: Int = 220
    }

    /** SleepScore: contributor weights (sum to 1.0) and sub-score curves. */
    object Sleep {
        const val defaultNeedMin: Double = 480.0

        const val wTotalSleep: Double = 0.35
        const val wEfficiency: Double = 0.10
        const val wRestfulness: Double = 0.10
        const val wRem: Double = 0.10
        const val wDeep: Double = 0.10
        const val wLatency: Double = 0.10
        const val wTiming: Double = 0.15

        /** Fewest available contributors before a number is shown. */
        const val minContributors: Int = 4

        /** An interior wake segment shorter than this is not counted as an awakening. */
        const val minAwakeningSec: Long = 60

        /** A non-wake stretch at least this long counts as sleep onset for latency. */
        const val sustainedSleepSec: Long = 600

        /** Latency is only observable if the first hypnogram segment starts this close to session start. */
        const val latencySessionStartToleranceSec: Long = 300

        /** Restfulness = these weights over (motion share, awakenings per hour); motion absent -> awakenings only. */
        const val restMotionWeight: Double = 0.5
        const val restAwakeningsWeight: Double = 0.5

        /** Asleep minutes / personal need (surplus never scores above 100). */
        val totalSleepRatio = Curve(0.50 to 0.0, 0.75 to 45.0, 0.90 to 80.0, 1.00 to 100.0)

        /** Asleep / (asleep + awake) within the ring's session, 0-1. */
        val efficiency = Curve(0.65 to 0.0, 0.80 to 50.0, 0.90 to 85.0, 0.95 to 100.0)

        /** Seconds of ring-reported motion per second asleep. */
        val motionRatio = Curve(0.00 to 100.0, 0.03 to 85.0, 0.08 to 55.0, 0.20 to 0.0)

        /** Interior awakenings per hour asleep. */
        val awakeningsPerHour = Curve(0.0 to 100.0, 1.0 to 80.0, 2.0 to 55.0, 3.0 to 30.0, 5.0 to 0.0)

        /** REM share of asleep time, percent. */
        val remPct = Curve(0.0 to 0.0, 10.0 to 50.0, 16.0 to 90.0, 20.0 to 100.0, 28.0 to 100.0, 35.0 to 80.0)

        /** Deep share of asleep time, percent. */
        val deepPct = Curve(0.0 to 0.0, 5.0 to 45.0, 10.0 to 80.0, 13.0 to 100.0, 25.0 to 100.0, 35.0 to 85.0)

        /** Minutes from session start to sustained sleep. */
        val latencyMin = Curve(
            0.0 to 90.0, 5.0 to 100.0, 20.0 to 100.0, 30.0 to 85.0, 45.0 to 60.0, 60.0 to 35.0, 90.0 to 0.0,
        )

        /** Minutes the sleep midpoint sits from the personal circular-mean midpoint of prior nights. */
        val timingDeviationMin = Curve(30.0 to 100.0, 60.0 to 80.0, 120.0 to 40.0, 180.0 to 0.0)
    }

    /** TempDeviation: neutral status thresholds (degrees C, absolute deviation). */
    object Temp {
        const val nearBaselineC: Double = 0.3
        const val notableC: Double = 0.8

        /** Mean nightly finger skin temperature outside this range is treated as a bad reading. */
        const val plausibleMinC: Double = 15.0
        const val plausibleMaxC: Double = 45.0
    }

    /** RestingHr: the overnight bucket method. */
    object RestingHr {
        const val bucketSec: Long = 300
        const val minCoverage: Double = 0.5

        /** A "sustained" low is the lowest median over this many consecutive buckets (6 x 5 min = 30 min). */
        const val sustainedBuckets: Int = 6

        /** ...of which at least this many must hold data (gaps are never interpolated). */
        const val minBucketsInSustainedWindow: Int = 4
    }

    /** ActivityEstimate: motion + HR only. */
    object Activity {
        /**
         * A minute is active when the ring's MET for it reaches this. Set against one labelled session (two
         * 5-minute walks with a stroller read mostly 2.3-7.4; driving and taking photos stayed under 2.0 in a
         * row). 0x47 motion_seconds cannot do this: it read as high while driving as while walking.
         */
        const val activeMinuteMet: Double = 2.0

        /**
         * Steps estimate, per minute: (MET - rest) x slope, capped. Fitted to ONE day (30 Dec 2026) against
         * a Garmin watch worn outdoors, 12:00-20:00. Unvalidated: it has no held-out day, and any effort
         * raises MET, walking or not.
         */
        const val stepRestMet: Double = 1.5
        const val stepsPerMetMinute: Double = 27.0
        const val maxStepsPerMinute: Double = 130.0

        /** Such minutes count only in a bout holding at least this many of them... */
        const val activeBoutMinMinutes: Int = 5

        /** ...where a pause of at most this many minutes (window jitter, a road crossing) does not end it. */
        const val activeBoutMaxPauseMin: Int = 1

        /** One HR sample is taken to cover the time to the next sample, capped here. */
        const val maxHrSampleGapSec: Long = 300


        /** Heart-rate reserve needs max above resting by at least this, else load is not computed. */
        const val minHrReserveBpm: Double = 10.0

        /** Edwards-style zone floors (fraction of HR reserve) and their weights (load units per minute). */
        val zoneFloors: List<Double> = listOf(0.5, 0.6, 0.7, 0.8, 0.9)
        val zoneWeights: List<Double> = listOf(1.0, 2.0, 3.0, 4.0, 5.0)

        /** A gap between motion windows at least this long is an inactivity block. */
        const val inactivityMinGapMin: Int = 10

        /** A gap is "still while worn" only if this share of its 5-min buckets holds an HR sample. */
        const val stillMinHrCoverage: Double = 0.5
        const val hrCoverageBucketSec: Long = 300
    }

    /** HrvFreeReadiness: weights (sum to 1.0), curves and gating. */
    object Readiness {
        const val wPreviousNight: Double = 0.25
        const val wSleepBalance: Double = 0.15
        const val wRestingHr: Double = 0.20
        const val wTemperature: Double = 0.10
        const val wActivityLoad: Double = 0.20
        const val wRegularity: Double = 0.10

        /** A number is shown only with this many contributors AND the previous-night score among them. */
        const val minContributors: Int = 4

        const val bandHighMin: Double = 80.0
        const val bandModerateMin: Double = 60.0

        /** Sleep balance: sum(slept) / (need x nights), over up to Baseline.targetNights nights. */
        val sleepBalanceRatio = Curve(0.65 to 0.0, 0.80 to 40.0, 0.90 to 75.0, 1.00 to 100.0)

        /** Resting HR: last night minus the median of prior nights, bpm (negative = lower). */
        val restingHrDeltaBpm = Curve(-1.0 to 100.0, 3.0 to 60.0, 8.0 to 0.0)

        /** Absolute skin-temperature deviation, degrees C. */
        val tempAbsDevC = Curve(0.2 to 100.0, 0.6 to 65.0, 1.0 to 0.0)

        /** Acute:chronic load ratio; 100 on the plateau, falling to 0 at both extremes. */
        val loadRatio = Curve(0.4 to 0.0, 0.8 to 100.0, 1.3 to 100.0, 2.0 to 0.0)
        const val acuteDays: Int = 3
        const val chronicMinDays: Int = 5

        /** Wording only: ratios outside [loadLightBelow, loadHeavyAbove] read "lighter" / "heavier" than usual. */
        const val loadLightBelow: Double = 0.8
        const val loadHeavyAbove: Double = 1.3

        /** Mean absolute circular deviation (minutes) of recent sleep midpoints from their own mean. */
        val regularityDeviationMin = Curve(20.0 to 100.0, 45.0 to 85.0, 90.0 to 50.0, 150.0 to 0.0)
    }
}
