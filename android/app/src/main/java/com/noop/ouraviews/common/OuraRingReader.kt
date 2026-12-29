package com.noop.ouraviews.common

import com.noop.ouraviews.sleep.readSleepAcm
import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MetMinute
import com.noop.analytics.oura.MotionWindow
import com.noop.data.OuraStreamMapping
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.ouraviews.sleep.OuraSleepMapper
import org.json.JSONObject

/*
 * OuraRingReader.kt — read-only repository access for the Oura detail screens. Existing queries only: no
 * new table, no migration, no BLE command.
 */

/** One stored MET row, or null when its payload has no readable value. */
internal fun metMinute(ts: Long, payloadJSON: String): MetMinute? {
    val met = runCatching { JSONObject(payloadJSON).optDouble("met") }.getOrNull()
    return if (met == null || met.isNaN()) null else MetMinute(ts, met)
}

/** Stored daily values by day key. The NOOP-computed `-noop` sibling wins where both ids have one. */
class OuraDailyRows(
    val skinTempByDay: Map<String, Double>,
    val strainByDay: Map<String, Double>,
    val activeKcalByDay: Map<String, Double>,
)

class OuraRingReader(
    private val repo: WhoopRepository,
    private val deviceId: String,
    private val days: OuraDays,
) : OuraSampleSource {
    override suspend fun acm(night: SleepSession): List<AcmWindow>? = readSleepAcm(repo, deviceId, night)

    /** One session per night, newest first. */
    suspend fun nights(from: Long, to: Long): List<SleepSession> =
        OuraSleepMapper.selectNights(
            repo.sleepSessionsForDevice(deviceId, from, to, limit = SESSION_LIMIT),
            days::key,
        )

    override suspend fun hr(from: Long, to: Long): List<HrPoint> =
        repo.hrSamplesForDevice(deviceId, from, to, limit = HR_LIMIT).map { HrPoint(it.ts, it.bpm) }

    override suspend fun motion(from: Long, to: Long): List<MotionWindow> =
        repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_MOTION, from, to)
            .mapNotNull { row ->
                val seconds = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (seconds < 0) null else MotionWindow(row.ts, seconds)
            }

    override suspend fun met(from: Long, to: Long): List<MetMinute> =
        repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_MET, from, to)
            .mapNotNull { metMinute(it.ts, it.payloadJSON) }

    suspend fun daily(from: Long, to: Long): OuraDailyRows {
        val skin = HashMap<String, Double>()
        val strain = HashMap<String, Double>()
        val kcal = HashMap<String, Double>()
        // Includes my-whoop-noop, where the engine banks scores if the ring was not active at launch.
        for (id in listOf(deviceId) + repo.computedSourceIds(deviceId).asReversed()) {
            for (m in repo.dailyMetrics(id, days.key(from), days.key(to))) {
                m.skinTempC?.let { skin[m.day] = it }
                m.strain?.let { strain[m.day] = it }
                m.activeKcalEst?.let { kcal[m.day] = it }
            }
        }
        return OuraDailyRows(skin, strain, kcal)
    }

    suspend fun latestHrTs(): Long? = repo.latestHrSampleTs(deviceId)

    private companion object {
        const val SESSION_LIMIT = 500
        const val HR_LIMIT = 250_000
    }
}
