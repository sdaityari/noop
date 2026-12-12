package com.noop.ouraviews.today

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.noop.NoopApplication
import com.noop.analytics.AnalyticsEngine
import com.noop.analytics.oura.DailyLoad
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionDedup
import com.noop.analytics.oura.MotionRow
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.TsRange
import com.noop.ble.OuraLiveSource
import com.noop.data.BatterySample
import com.noop.data.OuraStreamMapping
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.oura.OuraWearState
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ui.ProfileStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The live ring signals the screen shows beside the banked rows. Injected so the source of each is one
 * place (the source coordinator) and nothing here ever opens a connection of its own.
 */
internal class RingSignals(
    val batteryPct: StateFlow<Int?>,
    val wear: StateFlow<OuraWearState?>,
    val link: StateFlow<OuraLiveSource.LinkPhase>,
    val needsPairing: StateFlow<String?>,
    /** Asks the active ring's own source to reconnect. A no-op when no ring is the live source. */
    val reconnect: () -> Unit,
)

/**
 * State holder for the Oura Today screen. Reads through the existing [WhoopRepository] only (no new
 * queries, no new tables, no migration), hands the rows to [OuraTodayMapper], and exposes one immutable
 * [OuraTodayUiState]. The Composable never sees a repository.
 *
 * Reads follow the registry's ACTIVE device id (the ring's own id, `oura-...`) and the NOOP-computed
 * `-noop` sibling for daily metrics, never a raw BLE address. Nothing here touches the network and no BLE
 * command is sent: pulling to sync re-reads the database and, only if the ring's link is down, asks the
 * ring's own source to reconnect (the ring fetches its history by itself on a timer).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OuraTodayViewModel internal constructor(
    app: Application,
    private val repo: WhoopRepository,
    private val activeDeviceId: StateFlow<String?>,
    private val fallbackDeviceId: () -> String,
    private val signals: RingSignals,
    private val maxHrBpm: () -> Int,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, app as NoopApplication)

    private constructor(app: Application, noop: NoopApplication) : this(
        app = app,
        repo = noop.repository,
        activeDeviceId = noop.sourceCoordinator.activeDeviceId,
        fallbackDeviceId = { noop.activeDeviceId },
        signals = RingSignals(
            batteryPct = noop.sourceCoordinator.ouraBatteryPct,
            wear = noop.sourceCoordinator.ouraWearState,
            link = noop.sourceCoordinator.ouraLinkPhase,
            needsPairing = noop.sourceCoordinator.ouraNeedsPairing,
            reconnect = { noop.sourceCoordinator.reconnectActiveRing() },
        ),
        maxHrBpm = { ProfileStore.from(app).hrMax },
    )

    private val reload = MutableStateFlow(0)
    private val pulling = MutableStateFlow(false)

    /** Everything read from the database for one render, before the live ring signals are laid over it. */
    private class Rows(
        val nights: List<SleepSession>,
        val latestNightHr: List<HrPoint>,
        val latestNightMotion: List<MotionWindow>?,
        val priorResting: List<Double?>,
        val skinTempByDay: Map<String, Double>,
        val dailyLoad: List<DailyLoad>,
        val activityToday: com.noop.analytics.oura.ActivityEstimateResult?,
        val strainToday: Double?,
        val utcOffsetSec: Int,
        val nowSec: Long,
        val dateLabel: String,
        val lastDataTs: Long?,
        val bankedBattery: BatterySample?,
    )

    private val rows: StateFlow<Rows?> = combine(activeDeviceId, reload) { id, _ -> id ?: fallbackDeviceId() }
        .mapLatest { load(it) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private class Live(
        val link: RingLinkUi,
        val batteryPct: Int?,
        val wear: RingWearUi,
        val needsPairing: Boolean,
    )

    private val live: StateFlow<Live> = combine(
        signals.link, signals.batteryPct, signals.wear, signals.needsPairing,
    ) { link, battery, wear, pairing ->
        Live(
            link = when (link) {
                OuraLiveSource.LinkPhase.DISCONNECTED -> RingLinkUi.DISCONNECTED
                OuraLiveSource.LinkPhase.CONNECTING, OuraLiveSource.LinkPhase.AUTHENTICATING -> RingLinkUi.CONNECTING
                OuraLiveSource.LinkPhase.AUTHENTICATED -> RingLinkUi.CONNECTED
            },
            batteryPct = battery,
            wear = when (wear) {
                OuraWearState.WORN -> RingWearUi.WORN
                OuraWearState.CHARGING -> RingWearUi.CHARGING
                OuraWearState.OFF -> RingWearUi.OFF
                OuraWearState.UNKNOWN, null -> RingWearUi.UNKNOWN
            },
            needsPairing = pairing != null,
        )
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000),
        Live(RingLinkUi.DISCONNECTED, null, RingWearUi.UNKNOWN, false),
    )

    /** What the screen renders. */
    val state: StateFlow<OuraTodayUiState> = combine(rows, live, pulling) { r, l, pull ->
        if (r == null) {
            OuraTodayUiState.Loading
        } else {
            OuraTodayMapper.build(inputs(r, l, pull))
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraTodayUiState.Loading)

    /** Re-read from the repository (called on resume). */
    fun refresh() = reload.update { it + 1 }

    /**
     * Pull-to-sync. There is no manual history fetch for the ring (it pulls its own history every few
     * minutes), so this re-reads what has been banked and, only when the link is fully down, asks the
     * ring's own source to reconnect. It never reconnects a live link and never sends a command.
     */
    fun pullToSync() {
        pulling.value = true
        if (signals.link.value == OuraLiveSource.LinkPhase.DISCONNECTED) signals.reconnect()
        reload.update { it + 1 }
        viewModelScope.launch {
            delay(PULL_INDICATOR_MS)
            pulling.value = false
        }
    }

    private fun inputs(r: Rows, l: Live, pull: Boolean): OuraTodayInputs {
        val liveBattery = l.batteryPct
        val banked = r.bankedBattery
        val bankedPct = banked?.soc?.toInt()?.coerceIn(0, 100)
        val ring = RingStatusUi(
            link = l.link,
            batteryPct = liveBattery ?: bankedPct,
            batteryIsLive = liveBattery != null,
            batteryTs = if (liveBattery != null) null else banked?.ts,
            charging = l.wear == RingWearUi.CHARGING || (liveBattery == null && banked?.charging == true),
            wear = l.wear,
            lastDataTs = r.lastDataTs,
            syncing = pull || l.link == RingLinkUi.CONNECTING,
        )
        return OuraTodayInputs(
            nights = r.nights,
            latestNightHr = r.latestNightHr,
            latestNightMotion = r.latestNightMotion,
            priorResting = r.priorResting,
            skinTempByDay = r.skinTempByDay,
            dailyLoad = r.dailyLoad,
            activityToday = r.activityToday,
            strainToday = r.strainToday,
            utcOffsetSec = r.utcOffsetSec,
            nowSec = r.nowSec,
            dayKeyOf = dayKeyOf,
            dateLabel = r.dateLabel,
            needsPairing = l.needsPairing,
            ring = ring,
            estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
        )
    }

    private val dayKeyOf: (Long) -> String =
        { ts -> AnalyticsEngine.dayString(ts, zone.getOffset(ts * 1000L) / 1000L) }

    private suspend fun load(deviceId: String): Rows? = try {
        val now = nowSec()
        val todayStart = OuraTodayMapper.localDayStart(now, zone)
        val from = now - LOOKBACK_DAYS * SEC_PER_DAY

        val sessions = repo.sleepSessionsForDevice(deviceId, from, now, limit = SESSION_LIMIT)
        val nights = OuraSleepMapper.selectNights(sessions, dayKeyOf).take(NIGHTS_NEEDED)
        val latest = nights.firstOrNull()

        val latestHr = latest?.let { readHr(deviceId, it.effectiveStartTs, it.endTs) }.orEmpty()
        val latestMotion = latest?.let { readMotionNight(deviceId, it) }

        // Resting HR per night, one night at a time so no more than one night of raw HR is ever held.
        val restingByDay = HashMap<String, Double>()
        val priorResting = nights.drop(1).take(PRIOR_NIGHTS).reversed().map { n ->
            val rest = OuraTodayMapper.restingFor(n, readHr(deviceId, n.effectiveStartTs, n.endTs))
            if (rest != null) restingByDay[dayKeyOf(n.endTs)] = rest
            rest
        }
        val latestResting = latest?.let { OuraTodayMapper.restingFor(it, latestHr) }
        if (latest != null && latestResting != null) restingByDay[dayKeyOf(latest.endTs)] = latestResting
        val fallbackResting = latestResting ?: priorResting.lastOrNull { it != null }

        val metrics = readDailyMetrics(deviceId, from, now)
        val maxHr = maxHrBpm().toDouble()
        val sleepRanges = nights.map { TsRange(it.effectiveStartTs, it.endTs) }

        val dailyLoad = (LOAD_DAYS downTo 1).map { back ->
            val start = OuraTodayMapper.addDays(todayStart, -back, zone)
            val end = OuraTodayMapper.addDays(start, 1, zone)
            val day = dayKeyOf(start)
            val est = OuraTodayMapper.activityFor(
                dayStartTs = start,
                dayEndTs = end,
                sleepRanges = overlapping(sleepRanges, start, end),
                motion = readMotionWindows(deviceId, start, end),
                hr = readHr(deviceId, start, end),
                restingHrBpm = restingByDay[day] ?: fallbackResting,
                maxHrBpm = maxHr,
            )
            DailyLoad(day, est.hrLoad)
        }

        val activityToday = OuraTodayMapper.activityFor(
            dayStartTs = todayStart,
            dayEndTs = now,
            sleepRanges = overlapping(sleepRanges, todayStart, now),
            motion = readMotionWindows(deviceId, todayStart, now),
            hr = readHr(deviceId, todayStart, now),
            restingHrBpm = fallbackResting,
            maxHrBpm = maxHr,
        )

        Rows(
            nights = nights,
            latestNightHr = latestHr,
            latestNightMotion = latestMotion,
            priorResting = priorResting,
            skinTempByDay = metrics.skinTempByDay,
            dailyLoad = dailyLoad,
            activityToday = activityToday,
            strainToday = metrics.strainByDay[dayKeyOf(now)],
            utcOffsetSec = zone.getOffset(now * 1000L) / 1000,
            nowSec = now,
            dateLabel = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).apply { timeZone = zone }
                .format(Date(now * 1000L)),
            lastDataTs = repo.latestHrSampleTs(deviceId),
            bankedBattery = repo.latestBattery(deviceId),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A failed read must not look like an empty ring. Keep the previous render and leave a log line.
        Log.w(TAG, "Oura today read failed", e)
        rows.value
    }

    private fun overlapping(ranges: List<TsRange>, start: Long, end: Long): List<TsRange> =
        ranges.filter { it.startTs < end && it.endTs > start }

    private suspend fun readHr(deviceId: String, from: Long, to: Long): List<HrPoint> =
        repo.hrSamplesForDevice(deviceId, from, to, limit = HR_LIMIT).map { HrPoint(it.ts, it.bpm) }

    private suspend fun readMotionWindows(deviceId: String, from: Long, to: Long): List<MotionWindow> =
        repo.events(deviceId, from, to)
            .asSequence()
            .filter { it.kind == OuraStreamMapping.EVENT_MOTION }
            .mapNotNull { row ->
                val seconds = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (seconds < 0) null else MotionRow(row.ts, seconds, row.payloadJSON)
            }
            .toList()
            .let { MotionDedup.toWindows(MotionDedup.collapse(it)) }

    /** Null (unavailable) when no window exists, so an empty read is not scored as a perfectly still night. */
    private suspend fun readMotionNight(deviceId: String, night: SleepSession): List<MotionWindow>? =
        readMotionWindows(deviceId, night.effectiveStartTs, night.endTs).ifEmpty { null }

    private class DayMetrics(val skinTempByDay: Map<String, Double>, val strainByDay: Map<String, Double>)

    /** Daily metrics for the ring's own id and its computed sibling; the sibling wins where both have a value. */
    private suspend fun readDailyMetrics(deviceId: String, from: Long, to: Long): DayMetrics {
        val fromDay = dayKeyOf(from)
        val toDay = dayKeyOf(to)
        val skin = HashMap<String, Double>()
        val strain = HashMap<String, Double>()
        // Includes my-whoop-noop, where the engine banks scores if the ring was not active at launch.
        for (id in listOf(deviceId) + repo.computedSourceIds(deviceId).asReversed()) {
            for (m in repo.dailyMetrics(id, fromDay, toDay)) {
                m.skinTempC?.let { skin[m.day] = it }
                m.strain?.let { strain[m.day] = it }
            }
        }
        return DayMetrics(skin, strain)
    }

    private companion object {
        const val TAG = "OuraTodayVM"
        const val SEC_PER_DAY = 86_400L
        const val LOOKBACK_DAYS = 45L
        const val SESSION_LIMIT = 200
        const val HR_LIMIT = 250_000
        /** Newest night plus the 14 prior nights the baselines can use. */
        const val PRIOR_NIGHTS = 14
        const val NIGHTS_NEEDED = PRIOR_NIGHTS + 1
        /** Completed days of HR-based load behind the activity-balance contributor. */
        const val LOAD_DAYS = 14
        /** How long the syncing indicator stays up after a pull, so the gesture visibly did something. */
        const val PULL_INDICATOR_MS = 1_500L
    }
}
