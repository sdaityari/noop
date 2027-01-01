package com.noop.ouraviews.today

import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.OuraScoreState
import com.noop.data.SleepSession
import com.noop.ouraviews.sleep.OuraSleepMapper
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraTodayMapperTest {

    private val day = 86_400L
    private val dayKeyOf: (Long) -> String = { (it / day).toString() }

    /** A night waking at 07:00 on [wakeDay] (a day number), eight hours long, with a 15-minute awake lead-in. */
    private fun night(wakeDay: Long): SleepSession {
        val end = wakeDay * day + 7 * 3600
        val start = end - 8 * 3600
        val parts = ArrayList<String>()
        fun add(from: Long, to: Long, stage: String) {
            if (to > from) parts.add("""{"start":$from,"end":$to,"stage":"$stage"}""")
        }
        var t = start
        add(t, t + 15 * 60, "wake")
        t += 15 * 60
        val cycle = listOf("light" to 40, "deep" to 30, "light" to 25, "rem" to 20)
        var i = 0
        while (t < end) {
            val (stage, min) = cycle[i % cycle.size]
            val to = minOf(t + min * 60L, end)
            add(t, to, stage)
            t = to
            i++
        }
        return SleepSession(
            deviceId = "oura-test", startTs = start, endTs = end,
            stagesJSON = parts.joinToString(prefix = "[", postfix = "]", separator = ","),
        )
    }

    private fun hrFor(n: SleepSession): List<HrPoint> {
        val out = ArrayList<HrPoint>()
        var ts = n.effectiveStartTs
        var i = 0
        while (ts < n.endTs) {
            out.add(HrPoint(ts, 55 + (i % 10)))
            ts += 60
            i++
        }
        return out
    }

    private val ring = RingStatusUi(link = RingLinkUi.CONNECTED, batteryPct = 80, batteryIsLive = true)

    private fun inputs(
        nights: List<SleepSession>,
        nowSec: Long,
        needsPairing: Boolean = false,
        strain: Double? = null,
    ) = OuraTodayInputs(
        nights = nights,
        latestNightHr = nights.firstOrNull()?.let(::hrFor).orEmpty(),
        latestNightMotion = null,
        priorResting = emptyList(),
        skinTempByDay = emptyMap(),
        dailyLoad = emptyList(),
        activityToday = null,
        strainToday = strain,
        utcOffsetSec = 0,
        nowSec = nowSec,
        dayKeyOf = dayKeyOf,
        dateLabel = "today",
        needsPairing = needsPairing,
        ring = ring,
    )

    private val noonOnDay20 = 20 * day + 12 * 3600

    // MARK: - status

    @Test
    fun noRows_isNoData_andShowsNoRings() {
        val s = OuraTodayMapper.build(inputs(emptyList(), noonOnDay20))
        assertEquals(OuraTodayStatus.NO_DATA, s.status)
        assertTrue(s.rings.isEmpty())
        assertEquals(ring, s.ring)
    }

    @Test
    fun needsPairing_winsOverData() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20, needsPairing = true))
        assertEquals(OuraTodayStatus.NOT_PAIRED, s.status)
        assertTrue(s.rings.isEmpty())
    }

    // MARK: - rings

    @Test
    fun freshNight_sleepRingMatchesTheSleepScreen() {
        val nights = listOf(night(20))
        val today = OuraTodayMapper.build(inputs(nights, noonOnDay20))
        val sleep = OuraSleepMapper.build(
            com.noop.ouraviews.sleep.OuraSleepInputs(
                nights = nights, selectedOffset = 0, hr = hrFor(nights[0]), motion = null,
                skinTempByDay = emptyMap(), utcOffsetSec = 0, dayKeyOf = dayKeyOf, dateLabelOf = { "" },
            ),
        )
        val ring = today.ring(TodayRingKind.SLEEP)
        assertNotNull(ring)
        assertEquals(sleep.score?.value, ring!!.value)
        assertEquals(OuraScoreState.ESTIMATE, ring.state)
        assertTrue(ring.isEstimate)
        assertEquals(sleep.contributors.size, today.sleepContributors.size)
    }

    @Test
    fun staleNight_isNotPresentedAsLastNight() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), 20 * day + 7 * 3600 + OuraTodayMapper.STALE_NIGHT_SEC + 60))
        val sleep = s.ring(TodayRingKind.SLEEP)!!
        assertNull(sleep.value)
        assertEquals(OuraScoreState.NO_DATA_YET, sleep.state)
        assertTrue(s.sleepContributors.isEmpty())
        assertNull(s.stats!!.lowestBpm)
        assertNull(s.stats!!.timeAsleepMin)
    }

    @Test
    fun oneNightOnly_readinessIsBuildingNotInvented() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20))
        val readiness = s.ring(TodayRingKind.READINESS)!!
        assertNull(readiness.value)
        assertEquals(OuraScoreState.BUILDING_BASELINE, readiness.state)
        assertNull(s.readinessConfidence)
    }

    @Test
    fun activityRing_isStoredEffort_orNoData() {
        val withStrain = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20, strain = 41.6))
        assertEquals(42, withStrain.ring(TodayRingKind.ACTIVITY)!!.value)
        assertEquals(OuraScoreState.ESTIMATE, withStrain.ring(TodayRingKind.ACTIVITY)!!.state)

        val clamped = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20, strain = 140.0))
        assertEquals(100, clamped.ring(TodayRingKind.ACTIVITY)!!.value)

        val none = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20))
        assertNull(none.ring(TodayRingKind.ACTIVITY)!!.value)
        assertEquals(OuraScoreState.NO_DATA_YET, none.ring(TodayRingKind.ACTIVITY)!!.state)
    }

    @Test
    fun strainAlone_isEnoughForAReadyScreen() {
        val s = OuraTodayMapper.build(inputs(emptyList(), noonOnDay20, strain = 12.0))
        assertEquals(OuraTodayStatus.READY, s.status)
        assertEquals(OuraScoreState.NO_DATA_YET, s.ring(TodayRingKind.SLEEP)!!.state)
    }

    // MARK: - stats and never-fabricated signals

    @Test
    fun stats_comeFromTheNightAndNothingIsFabricated() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20))
        val stats = s.stats!!
        assertEquals(465, stats.timeAsleepMin) // 8 h in bed minus the 15-minute awake lead-in
        assertNotNull(stats.lowestBpm)
        assertNull(stats.tempDeviationC)
        assertEquals(OuraScoreState.BUILDING_BASELINE, stats.tempState)
    }

    @Test
    fun activityFacts_areNoDataWithoutAnEstimate() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20))
        assertEquals(ActivityFactKey.entries.size, s.activityFacts.size)
        assertTrue(s.activityFacts.all { it.value == null && it.state == OuraScoreState.NO_DATA_YET })
    }

    @Test
    fun everyRing_isLabelledAnEstimate() {
        val s = OuraTodayMapper.build(inputs(listOf(night(20)), noonOnDay20, strain = 30.0))
        assertEquals(3, s.rings.size)
        assertTrue(s.rings.all { it.isEstimate })
        assertEquals(listOf(TodayRingKind.SLEEP, TodayRingKind.READINESS, TodayRingKind.ACTIVITY), s.rings.map { it.kind })
    }

    @Test
    fun estimatedNight_timeAsleepMatchesTheSleepScreen_includingAcm() {
        val bare = night(20).copy(stagesJSON = null)
        val nights = listOf(bare)
        // Still all night, except one hour of large movement that only the 0x72 stream reports.
        val acm = (0 until 8 * 120).map { k ->
            AcmWindow(bare.startTs + k * 30L, if (k / 10 in 30..41) 100_000 else 85)
        }
        fun todayMin(rows: List<AcmWindow>?) = OuraTodayMapper.build(
            inputs(nights, noonOnDay20).copy(estimateStages = true, latestNightAcm = rows),
        ).stats!!.timeAsleepMin!!
        val sleep = OuraSleepMapper.build(
            com.noop.ouraviews.sleep.OuraSleepInputs(
                nights = nights, selectedOffset = 0, hr = hrFor(bare), motion = null, acm = acm,
                skinTempByDay = emptyMap(), utcOffsetSec = 0, dayKeyOf = dayKeyOf, dateLabelOf = { "" },
                estimateStages = true,
            ),
        )
        assertEquals(sleep.summary!!.totalSleepMin.toDouble(), todayMin(acm).toDouble(), 0.5)
        assertTrue(todayMin(acm) < todayMin(null))
    }

    @Test
    fun estimatedNights_fillTheSleepBalance() {
        val nights = listOf(night(20), night(19), night(18)).map { it.copy(stagesJSON = null) }
        val prior = nights.drop(1).associate {
            it.effectiveStartTs to OuraTodayMapper.estimatedTotalSleepMin(it, hrFor(it), null, null)!!
        }
        fun balance(estimate: Boolean, totals: Map<Long, Double>) = com.noop.ouraviews.readiness.OuraReadinessMapper.score(
            inputs(nights, noonOnDay20).copy(estimateStages = estimate, estimatedSleepMin = totals),
        )!!.contributors.first { it.key == "sleep_balance" }.score
        assertNotNull(balance(true, prior))
        assertNull(balance(true, emptyMap()))
        assertNull(balance(false, prior))
    }

    // MARK: - helpers

    @Test
    fun totalSleepMin_excludesWake_andIsNullWithoutSegments() {
        assertEquals(465.0, OuraTodayMapper.totalSleepMin(night(20))!!, 1e-9)
        val bare = SleepSession("oura-test", 0, 8 * 3600)
        assertNull(OuraTodayMapper.totalSleepMin(bare))
    }

    @Test
    fun addDays_isCalendarSafeAcrossDst() {
        val ny = TimeZone.getTimeZone("America/New_York")
        // 2026-11-01 00:00 EDT; the clocks go back that night, so the next local midnight is 25 h later.
        val start = OuraTodayMapper.localDayStart(1_793_505_600L, ny)
        val next = OuraTodayMapper.addDays(start, 1, ny)
        assertEquals(25L * 3600L, next - start)
        assertFalse(start == next)
    }

    @Test
    fun kcalFrom_countsRestingEnergyForTheWholeSpan_notOnlyTheCoveredPart() {
        val profile = com.noop.analytics.UserProfile()
        val hr = List(60) { com.noop.analytics.oura.HrPoint(1_000L + it * 60L, 60) }
        fun kcal(sec: Long) = OuraTodayMapper.kcalFrom(hr, profile, 185.0, 55.0, sec)!!
        assertEquals(kcal(3_600L) * 12, kcal(43_200L), 1e-6)
        assertNull(OuraTodayMapper.kcalFrom(emptyList(), profile, 185.0, 55.0, 43_200L))
    }
}
