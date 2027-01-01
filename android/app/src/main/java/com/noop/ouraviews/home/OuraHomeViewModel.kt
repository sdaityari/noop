package com.noop.ouraviews.home

import android.app.Application
import java.util.TimeZone
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraRrHrv
import com.noop.ouraviews.sleep.OuraHrvMapper
import com.noop.data.OuraStreamMapping
import com.noop.analytics.AnalyticsEngine
import androidx.lifecycle.viewModelScope
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraRingReader
import com.noop.ouraviews.trends.OuraTrendLoad
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.OuraTrendsLoader
import com.noop.ui.NoopPrefs
import com.noop.ui.ProfileStore
import com.noop.ui.RingHealthData
import com.noop.analytics.oura.RingStress
import com.noop.widget.RingsWidgetRefresh
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.noop.analytics.oura.HrPoint
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.readSleepAcm
import com.noop.ouraviews.today.OuraTodayRowsReader

/**
 * State holder for the "Right now" tiles and the trend stack on Today. Reads through the existing
 * repository only: no new query, table or migration, and nothing here opens a connection or sends a command.
 *
 * The per-day series is the Trends screen's own loader, so the two cannot disagree. It scores 90 days, so
 * the result is kept for [TREND_TTL_SEC] and reused across resumes; a pull-to-sync forces a fresh one.
 * Picking a range never reloads: it only re-filters what is already in memory.
 */
class OuraHomeViewModel(app: Application) : OuraDayViewModel(app) {

    private val range = MutableStateFlow(HomeRange.D7)
    private val forceTrends = AtomicBoolean(false)

    private class CachedSeries(
        val deviceId: String,
        val dayStartTs: Long,
        val loadedAtSec: Long,
        val series: OuraTrendSeries,
    )

    private var cached: CachedSeries? = null

    fun selectRange(value: HomeRange) {
        range.value = value
    }

    /** Re-read on resume; [force] also drops the cached 90-day series (pull-to-sync). */
    fun refreshHome(force: Boolean = false) {
        if (force) forceTrends.set(true)
        refresh()
    }

    private val series: StateFlow<OuraTrendLoad> = screenState(
        loading = OuraTrendLoad.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraTrendLoad.Failed },
        withChip = { s, _ -> s },
    ) { reader, day, _ -> OuraTrendLoad.Ready(trendSeries(reader, day)) }

    private val extras: StateFlow<HomeExtrasLoad> = screenState(
        loading = HomeExtrasLoad.Loading,
        extra = MutableStateFlow(Unit),
        failed = { HomeExtrasLoad.Failed },
        withChip = { s, _ -> s },
    ) { reader, day, _ -> HomeExtrasLoad.Ready(readExtras(reader, day)) }

    private class Stress(val loading: Boolean, val result: RingStress.Result?)

    /** Read apart from the tiles: it goes through several nights of beats and must not hold them up. */
    private val stress: StateFlow<Stress> = screenState(
        loading = Stress(true, null),
        extra = MutableStateFlow(Unit),
        failed = { Stress(false, null) },
        withChip = { s, _ -> s },
    ) { _, day, _ ->
        val result = RingHealthData.stressNow(
            noop.repository, deviceId(), day.nowSec,
            com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
        )
        RingsWidgetRefresh.publishStress(getApplication<Application>(), result?.score)
        Stress(false, result)
    }

    /**
     * Heart rate from the connected ring, only while its live stream is running. Observed, never requested:
     * this ViewModel does not start or stop the stream.
     */
    private val liveBpm: StateFlow<Int?> = noop.ble.state
        .map { s -> if (s.streamingLiveHR) s.heartRate?.takeIf { it > 0 } else null }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val spo2On: StateFlow<Boolean> = NoopPrefs.spo2CandidateDisplayFlow(app)
        .stateIn(viewModelScope, SharingStarted.Eagerly, NoopPrefs.spo2CandidateDisplay(app))

    /** What the tiles and trends render. */
    val state: StateFlow<OuraHomeUiState> = combine(series, extras, range, spo2On, liveBpm) { s, e, r, on, live ->
        OuraHomeMapper.build(OuraHomeInputs(range = r, spo2On = on, liveBpm = live, series = s, extras = e))
    }.combine(stress) { ui, s -> ui.copy(stress = s.result, stressLoading = s.loading) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraHomeUiState.Loading)

    private fun deviceId(): String = noop.sourceCoordinator.activeDeviceId.value ?: noop.activeDeviceId

    private suspend fun trendSeries(reader: OuraRingReader, day: OuraDay): OuraTrendSeries {
        val id = deviceId()
        val force = forceTrends.get()
        cached
            ?.takeIf { !force && it.deviceId == id && it.dayStartTs == day.startTs && day.nowSec - it.loadedAtSec < TREND_TTL_SEC }
            ?.let { return it.series }
        val loaded = OuraTrendsLoader.load(
            reader = reader,
            repo = noop.repository,
            deviceId = id,
            days = days,
            day = day,
            maxHrBpm = ProfileStore.from(getApplication()).hrMax.toDouble(),
            estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
        )
        cached = CachedSeries(id, day.startTs, day.nowSec, loaded)
        // Cleared only after a successful load, so a load that was cancelled mid-way does not lose the request.
        if (force) forceTrends.compareAndSet(true, false)
        return loaded
    }

    private suspend fun readExtras(reader: OuraRingReader, day: OuraDay): HomeExtras {
        val id = deviceId()
        val now = day.nowSec
        val monthAgo = now - HomeRange.D30.seconds
        val daily = reader.daily(monthAgo, now)
        // Today's calories are worked out here: the engine's stored value is often missing, and covers only
        // the time with heart rate. Resting HR is the newest night's, as on the Activity screen.
        val todayHr = reader.hr(day.startTs, minOf(now, day.endTs))
        val profileStore = ProfileStore.from(getApplication())
        val maxHr = profileStore.hrMax.toDouble()
        val nights = reader.nights(OuraTodayMapper.addDays(day.startTs, -OuraAsOf.LOOKBACK_DAYS.toInt(), days.zone), day.asOfTs)
        val asOf = OuraAsOf(reader, days, nights, emptyMap(), maxHr)
        val resting = asOf.restingContext(asOf.nightsAsOf(day.asOfTs)).second
        val kcalToday = OuraTodayMapper.kcalFrom(
            todayHr, profileStore.toUserProfile(), maxHr, resting, minOf(now, day.endTs) - day.startTs,
        )
        val todayKey = days.key(day.startTs)
        return HomeExtras(
            nowSec = now,
            todayKey = todayKey,
            hr24 = reader.hr(now - HomeRange.H24.seconds, now).map { it.ts to it.bpm },
            battery = noop.repository.batterySamples(id, monthAgo, now, limit = BATTERY_LIMIT)
                .mapNotNull { row -> row.soc?.let { row.ts to it.roundToInt().coerceIn(0, 100) } },
            kcalByDay = daily.activeKcalByDay + listOfNotNull(kcalToday?.let { todayKey to it }),
            skinTempByDay = daily.skinTempByDay,
            lastHr = noop.repository.latestHr(id)?.let { it.ts to it.bpm },
            hrv = readLastNightHrv(reader, id, now),
        )
    }

    /** HRV of the newest night, or null when that night is too old to be "last night" or has no HRV. */
    private suspend fun readLastNightHrv(reader: OuraRingReader, deviceId: String, now: Long): HomeHrvUi? {
        val zone = TimeZone.getDefault()
        val dayKeyOf: (Long) -> String =
            { ts -> AnalyticsEngine.dayString(ts, zone.getOffset(ts * 1000L) / 1000L) }
        val sessions = noop.repository.sleepSessionsForDevice(deviceId, now - HomeRange.D30.seconds, now)
        val night = OuraSleepMapper.selectNights(sessions, dayKeyOf).firstOrNull() ?: return null
        if (now - night.endTs > OuraTodayMapper.STALE_NIGHT_SEC) return null
        val buckets = noop.repository.eventsByKind(
            deviceId, OuraStreamMapping.EVENT_HRV,
            night.effectiveStartTs - HRV_MARGIN_SEC, night.endTs + HRV_MARGIN_SEC, limit = HRV_LIMIT,
        ).mapNotNull { OuraHrvMapper.parse(it.ts, it.payloadJSON) }
        // Same window as the Sleep screen's card: an estimated night can end before the ring's window does.
        val shownEnd = OuraSleepMapper.build(
            OuraSleepInputs(
                nights = listOf(night),
                selectedOffset = 0,
                hr = reader.hr(night.effectiveStartTs, night.endTs).map { HrPoint(it.ts, it.bpm) },
                motion = OuraTodayRowsReader(noop.repository, zone, { 0 }, { now }).readMotionNight(deviceId, night),
                acm = readSleepAcm(noop.repository, deviceId, night),
                skinTempByDay = emptyMap(),
                utcOffsetSec = zone.getOffset(night.endTs * 1000L) / 1000,
                dayKeyOf = dayKeyOf,
                dateLabelOf = { "" },
                estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
            ),
        ).stages?.wakeTs ?: night.endTs
        return OuraRrHrv.nightFor(
            noop.repository, deviceId, night, OuraHrvMapper.nights(buckets, dayKeyOf), dayKeyOf, shownEnd,
        )?.let { HomeHrvUi(it.avgRmssdMs, it.computed) }
    }

    private companion object {
        const val HRV_MARGIN_SEC = 6 * 3_600L
        const val HRV_LIMIT = 2_000
        /** How long a scored 90-day series is reused before a resume rebuilds it. */
        const val TREND_TTL_SEC = 600L
        const val BATTERY_LIMIT = 60_000
    }
}
