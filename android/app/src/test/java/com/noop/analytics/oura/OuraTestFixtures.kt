package com.noop.analytics.oura

/**
 * Synthetic nights shared by the Oura scorer tests. Timestamps are unix seconds; T0 is 2026-01-01
 * 00:00:00 UTC, and "tonight" means a night starting 23:00 UTC on day 0.
 */
internal object OuraFixtures {
    const val DAY = 86_400L
    const val T0 = 1_767_225_600L

    private val W = SleepStage.WAKE
    private val L = SleepStage.LIGHT
    private val D = SleepStage.DEEP
    private val R = SleepStage.REM

    /** Seconds from midnight for hour [h] and minute [m]. */
    fun hm(h: Int, m: Int = 0): Long = h * 3600L + m * 60L

    /** The usual night start: 23:00 on day 0. */
    val TONIGHT_START: Long = T0 + hm(23)

    /** 8 h in bed; 464 min asleep (80 deep, 100 REM); 10 min latency; 2 interior awakenings. */
    val GOOD: List<Pair<SleepStage, Int>> = listOf(
        W to 10, L to 40, D to 40, L to 30, R to 20, L to 25, D to 30, L to 20, W to 3, L to 25,
        R to 30, L to 30, D to 10, L to 25, R to 25, L to 35, W to 3, L to 30, R to 25, L to 24,
    )

    /** 4.5 h in bed; 250 min asleep; 20 min latency; no interior awakening. */
    val SHORT: List<Pair<SleepStage, Int>> = listOf(
        W to 20, L to 60, D to 40, L to 30, R to 15, L to 45, D to 15, L to 20, R to 20, L to 5,
    )

    /** 7.3 h in bed; 305 min asleep; ten interior awakenings of 12 min; almost no deep or REM. */
    val FRAGMENTED: List<Pair<SleepStage, Int>> =
        listOf(W to 15) + List(10) { listOf(L to 28, W to 12) }.flatten() + listOf(R to 10, L to 15)

    /** Contiguous segments laid end to end from [startTs]. */
    fun segments(startTs: Long, parts: List<Pair<SleepStage, Int>>): List<SleepSegment> {
        var t = startTs
        return parts.map { (stage, min) ->
            val seg = SleepSegment(t, t + min * 60L, stage)
            t += min * 60L
            seg
        }
    }

    /** A sleep-score input from [parts], with the session spanning exactly the segments. */
    fun sleepInput(
        parts: List<Pair<SleepStage, Int>>,
        startTs: Long = TONIGHT_START,
        motion: List<MotionWindow>? = lightMotion(startTs),
        offsetSec: Int = 0,
        priors: List<NightTiming> = regularPriors(7),
        sparse: Boolean = false,
        needMin: Double = 480.0,
    ): SleepScoreInput {
        val segs = segments(startTs, parts)
        return SleepScoreInput(
            sessionStartTs = startTs, sessionEndTs = segs.last().endTs, utcOffsetSec = offsetSec,
            segments = segs, motion = motion, stagingSparse = sparse, sleepNeedMin = needMin, priorNights = priors,
        )
    }

    /** [count] motion windows [stepSec] apart from 30 min after [startTs], each [motionSec] long. */
    fun motion(startTs: Long, count: Int, stepSec: Long, motionSec: Int): List<MotionWindow> =
        List(count) { MotionWindow(startTs + 1800L + it * stepSec, motionSec) }

    /** ~5 minutes of motion across the night. */
    fun lightMotion(startTs: Long): List<MotionWindow> = motion(startTs, 10, 1800L, 30)

    /** [n] earlier nights, oldest first, each 23:00 + [jitterMin] to +8 h, ending the night before tonight. */
    fun regularPriors(n: Int, jitterMin: List<Int> = emptyList(), offsetSec: Int = 0): List<NightTiming> =
        (n downTo 1).mapIndexed { i, k ->
            val start = TONIGHT_START - k * DAY + (jitterMin.getOrElse(i) { 0 }) * 60L
            NightTiming(start, start + 8 * 3600L, offsetSec)
        }

    /** HR samples every [stepSec] over [startTs, endTs) with bpm from [bpmAt]. */
    fun hrSeries(startTs: Long, endTs: Long, stepSec: Long, bpmAt: (Long) -> Int): List<HrPoint> {
        val out = ArrayList<HrPoint>()
        var t = startTs
        while (t < endTs) {
            out.add(HrPoint(t, bpmAt(t)))
            t += stepSec
        }
        return out
    }

    /** One value per night for [n] nights. */
    fun nights(n: Int, v: Double): List<Double?> = List(n) { v }

    /** [n] sleep totals of [min] minutes. */
    fun sleepTotals(n: Int, min: Double): List<NightSleepTotal> = List(n) { NightSleepTotal("d$it", min) }

    /** [n] daily loads of [load]. */
    fun loads(n: Int, load: Double): List<DailyLoad> = List(n) { DailyLoad("d$it", load) }

    /** A readiness input with healthy defaults for [n] nights of history; override what a test needs. */
    fun readinessInput(
        n: Int = 14,
        previous: Double? = 90.0,
        sleepMin: Double = 480.0,
        rhrLast: Double? = 52.0,
        rhrPrior: Double = 52.0,
        tempDevC: Double? = 0.1,
        load: Double = 100.0,
        timingN: Int = n,
    ): ReadinessInput = ReadinessInput(
        previousNightScore = previous,
        sleepHistory = sleepTotals(n, sleepMin),
        restingHrLastNight = rhrLast,
        priorRestingHr = nights(n, rhrPrior),
        tempDeviation = tempDevC?.let { tempResult(it) },
        dailyLoadHistory = loads(n, load),
        sleepTimings = regularPriors(timingN),
    )

    /** A finished [TempDeviationResult] with deviation [devC]. */
    fun tempResult(devC: Double): TempDeviationResult = TempDeviation.compute(
        TempDeviationInput(
            TempNight("t", 34.0 + devC),
            List(14) { TempNight("p$it", 34.0) },
        ),
    )
}
