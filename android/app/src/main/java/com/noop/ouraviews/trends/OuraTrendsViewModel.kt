package com.noop.ouraviews.trends

import android.app.Application
import android.util.Log
import com.noop.ouraviews.common.OuraRingReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlin.math.roundToInt
import androidx.lifecycle.viewModelScope
import com.noop.ui.NoopPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** State holder for the Oura Trends screen. Picking a metric or range only re-maps the loaded series. */
@OptIn(ExperimentalCoroutinesApi::class)
class OuraTrendsViewModel(app: Application) : OuraTrendSeriesViewModel(app) {

    private val metric = MutableStateFlow(TrendMetric.SLEEP_SCORE)
    private val range = MutableStateFlow(TrendRange.MONTH)

    fun selectMetric(value: TrendMetric) {
        metric.value = value
    }

    fun selectRange(value: TrendRange) {
        range.value = value
    }

    // Heart rate and battery are read from timestamped samples for just the range on screen, so they do
    // not wait for (or depend on) the 90-day nightly load.
    private val reloadIntraday = MutableStateFlow(0)

    /** Re-read the intraday samples (called on resume, next to [refresh]). */
    fun refreshIntraday() = reloadIntraday.update { it + 1 }

    private val intraday: StateFlow<IntradayLoad> = combine(
        metric, range, noop.sourceCoordinator.activeDeviceId, reloadIntraday,
    ) { m, r, id, _ -> Triple(m, r, id) }
        .mapLatest { (m, r, id) ->
            if (!m.isIntraday) return@mapLatest IntradayLoad.None
            val nowSec = System.currentTimeMillis() / 1000L
            try {
                val from = nowSec - r.days * 86_400L
                val device = id ?: noop.activeDeviceId
                val samples = when (m) {
                    TrendMetric.HEART_RATE -> OuraRingReader(noop.repository, device, days).hr(from, nowSec).map { it.ts to it.bpm }
                    else -> noop.repository.batterySamples(device, from, nowSec, limit = BATTERY_LIMIT)
                        .mapNotNull { row -> row.soc?.let { row.ts to it.roundToInt().coerceIn(0, 100) } }
                }
                IntradayLoad.Ready(m, r, nowSec, samples)
            } catch (c: CancellationException) {
                throw c
            } catch (x: Exception) {
                Log.w("OuraTrendsVM", "Intraday trend read failed", x)
                IntradayLoad.Failed(m, r)
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IntradayLoad.None)

    /** What the screen renders. */
    val state: StateFlow<OuraTrendsUiState> = combine(
        series,
        metric,
        range,
        NoopPrefs.spo2CandidateDisplayFlow(app),
        intraday,
    ) { load, m, r, spo2On, intra ->
        if (m.isIntraday) {
            return@combine when {
                intra is IntradayLoad.Ready && intra.metric == m && intra.range == r ->
                    OuraTrendsMapper.buildIntraday(m, r, intra.samples, intra.nowSec, spo2On)
                intra is IntradayLoad.Failed && intra.metric == m && intra.range == r -> OuraTrendsUiState.Error
                else -> OuraTrendsUiState.Loading
            }
        }
        when (load) {
            OuraTrendLoad.Loading -> OuraTrendsUiState.Loading
            OuraTrendLoad.Failed -> OuraTrendsUiState.Error
            is OuraTrendLoad.Ready -> OuraTrendsMapper.build(load.series, m, r, spo2On) { days.label(it, "d MMM") }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraTrendsUiState.Loading)

    private companion object {
        /** About 90 days of ring battery readings with room to spare; the read is oldest-first. */
        const val BATTERY_LIMIT = 200_000
    }
}

/** How the last intraday read ended, tagged with the metric and range it was for. */
private sealed interface IntradayLoad {
    data object None : IntradayLoad
    data class Failed(val metric: TrendMetric, val range: TrendRange) : IntradayLoad
    data class Ready(
        val metric: TrendMetric,
        val range: TrendRange,
        val nowSec: Long,
        val samples: List<Pair<Long, Int>>,
    ) : IntradayLoad
}
