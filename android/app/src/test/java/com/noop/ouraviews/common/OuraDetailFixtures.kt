package com.noop.ouraviews.common

import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MetMinute
import com.noop.analytics.oura.MotionWindow
import com.noop.data.SleepSession
import java.util.TimeZone

/** Synthetic ring nights shared by the detail-screen tests. */
object OuraDetailFixtures {

    const val DAY = 86_400L
    const val TODAY = 20_000L
    const val NOW = TODAY * DAY + 12 * 3_600L

    val days = OuraDays(TimeZone.getTimeZone("UTC"))

    /** Eight hours ending 07:00 on day number [wakeDay]. */
    fun night(wakeDay: Long): SleepSession {
        val end = wakeDay * DAY + 7 * 3_600L
        val start = end - 8 * 3_600L
        val cycle = listOf("light" to 40, "deep" to 30, "light" to 25, "rem" to 20)
        val parts = ArrayList<String>()
        var t = start
        var i = 0
        while (t < end) {
            val (stage, min) = cycle[i++ % cycle.size]
            val to = minOf(t + min * 60L, end)
            parts.add("""{"start":$t,"end":$to,"stage":"$stage"}""")
            t = to
        }
        return SleepSession(
            deviceId = "oura-test", startTs = start, endTs = end,
            stagesJSON = parts.joinToString(prefix = "[", postfix = "]", separator = ","),
        )
    }

    /** [count] nights ending today, newest first. */
    fun nights(count: Int): List<SleepSession> = (0 until count).map { night(TODAY - it) }

    fun temps(nights: List<SleepSession>): Map<String, Double> =
        nights.mapIndexed { i, n -> days.key(n.endTs) to 35.0 + (i % 3) * 0.1 }.toMap()

    /** One beat a minute during each night; nothing in the daytime. */
    class Source(private val nights: List<SleepSession>) : OuraSampleSource {
        override suspend fun hr(from: Long, to: Long): List<HrPoint> =
            nights.flatMap { n ->
                (n.startTs until n.endTs step 60).map { HrPoint(it, 55 + ((it / 60) % 10).toInt()) }
            }.filter { it.ts in from..to }.sortedBy { it.ts }

        override suspend fun motion(from: Long, to: Long): List<MotionWindow> = emptyList()
        override suspend fun met(from: Long, to: Long): List<MetMinute> = emptyList()
    }
}
