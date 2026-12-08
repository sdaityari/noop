package com.noop.ble

import com.noop.oura.OuraCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The write queue is what keeps the post-auth burst (`flush_buffer`, `get_events`, `get_battery`, ...)
 * from being refused by Android as "another GATT operation in flight". These tests pin the ordering and
 * recovery rules with a scripted stack and a hand-fired clock, so no phone or BLE adapter is involved.
 */
class OuraWriteQueueTest {

    private fun cmd(label: String) = OuraCommand(label, intArrayOf(0x01))

    /** A scripted Bluetooth stack: [decide] answers each offer, given the command and its attempt number. */
    private class Harness(
        maxBusyRetries: Int = OuraWriteQueue.MAX_BUSY_RETRIES,
        private val decide: (label: String, attempt: Int) -> OuraWriteResult = { _, _ -> OuraWriteResult.Accepted },
    ) {
        val offered = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val logs = mutableListOf<String>()
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        private val attempts = HashMap<String, Int>()

        val queue = OuraWriteQueue(
            send = { c ->
                val attempt = (attempts[c.label] ?: 0) + 1
                attempts[c.label] = attempt
                offered += c.label
                decide(c.label, attempt).also { if (it is OuraWriteResult.Accepted) sent += c.label }
            },
            log = { logs += it },
            scheduleTimer = { delayMs, fire -> timers += delayMs to fire },
            maxBusyRetries = maxBusyRetries,
        )

        fun fireTimer(index: Int) = timers[index].second()
    }

    @Test fun commandsGoOutOneAtATimeInOrder() {
        val h = Harness()
        listOf("notify_all", "get_nonce", "get_events").forEach { h.queue.enqueue(cmd(it)) }

        assertEquals(listOf("notify_all"), h.sent)
        assertEquals(2, h.queue.queuedCount())

        h.queue.onWriteCompleted()
        assertEquals(listOf("notify_all", "get_nonce"), h.sent)

        h.queue.onWriteCompleted()
        assertEquals(listOf("notify_all", "get_nonce", "get_events"), h.sent)
        assertEquals(0, h.queue.queuedCount())
    }

    @Test fun aBusyCommandIsRetriedAndNothingOvertakesIt() {
        val h = Harness(decide = { label, attempt ->
            if (label == "get_events" && attempt <= 2) OuraWriteResult.Busy else OuraWriteResult.Accepted
        })

        h.queue.enqueue(cmd("get_events"))
        h.queue.enqueue(cmd("get_battery"))
        assertEquals("busy command is offered again, later ones wait", listOf("get_events"), h.offered)
        assertEquals(listOf(40L), h.timers.map { it.first })

        h.fireTimer(0)
        assertEquals(listOf("get_events", "get_events"), h.offered)

        h.fireTimer(1)
        assertEquals(listOf("get_events"), h.sent)
        assertEquals("get_battery has not been offered yet", listOf("get_events", "get_events", "get_events"), h.offered)

        h.queue.onWriteCompleted()
        assertEquals(listOf("get_events", "get_battery"), h.sent)
        assertEquals("the deferral is logged once, not per retry", 1, h.logs.count { it.contains("deferred") })
    }

    @Test fun aRefusedCommandIsLoggedWithItsCodeAndSkipped() {
        val h = Harness(decide = { label, _ ->
            if (label == "get_serial") OuraWriteResult.Rejected(5) else OuraWriteResult.Accepted
        })

        h.queue.enqueue(cmd("get_serial"))
        h.queue.enqueue(cmd("get_hardware"))

        assertEquals("a refused command never occupies the link", listOf("get_hardware"), h.sent)
        assertTrue(h.logs.single().contains("get_serial") && h.logs.single().contains("returned 5"))
    }

    @Test fun aCommandThatStaysBusyIsDroppedAtTheCap() {
        val h = Harness(maxBusyRetries = 2, decide = { label, _ ->
            if (label == "get_events") OuraWriteResult.Busy else OuraWriteResult.Accepted
        })

        h.queue.enqueue(cmd("get_events"))
        h.queue.enqueue(cmd("get_battery"))
        h.fireTimer(0)
        h.fireTimer(1)

        assertEquals(listOf("get_battery"), h.sent)
        assertTrue(h.logs.any { it.contains("get_events") && it.contains("dropped") })
    }

    @Test fun aLostCompletionCallbackReleasesTheQueueAfterTheTimeout() {
        val h = Harness()
        h.queue.enqueue(cmd("get_events"))
        h.queue.enqueue(cmd("get_battery"))
        assertEquals(listOf("get_events"), h.sent)
        assertEquals(listOf(OuraWriteQueue.STUCK_AFTER_MS), h.timers.map { it.first })

        h.fireTimer(0)

        assertEquals(listOf("get_events", "get_battery"), h.sent)
        assertTrue(h.logs.single().contains("no completion"))
    }

    @Test fun aTimerFromAnEarlierWriteDoesNothing() {
        val h = Harness()
        h.queue.enqueue(cmd("A"))
        h.queue.enqueue(cmd("B"))
        h.queue.onWriteCompleted()   // A done, B in flight, A's timeout timer is now stale
        h.queue.enqueue(cmd("C"))

        h.fireTimer(0)

        assertEquals("B is still in flight, so C keeps waiting", listOf("A", "B"), h.sent)
        assertTrue(h.logs.isEmpty())
    }

    @Test fun clearForgetsQueuedCommandsAndStaleTimers() {
        val h = Harness()
        h.queue.enqueue(cmd("A"))
        h.queue.enqueue(cmd("B"))

        h.queue.clear()
        h.fireTimer(0)

        assertEquals(0, h.queue.queuedCount())
        assertEquals(listOf("A"), h.sent)
        h.queue.enqueue(cmd("C"))
        assertEquals("the link is free again after a clear", listOf("A", "C"), h.sent)
    }

    @Test fun aCommandWithNoLinkIsDroppedWithoutALogLine() {
        val h = Harness(decide = { _, _ -> OuraWriteResult.NoLink })
        h.queue.enqueue(cmd("get_events"))
        h.queue.enqueue(cmd("get_battery"))

        assertEquals(0, h.queue.queuedCount())
        assertTrue(h.logs.isEmpty())
        assertTrue(h.sent.isEmpty())
    }

    @Test fun aCompletionWithNothingInFlightIsIgnored() {
        val h = Harness()
        h.queue.onWriteCompleted()
        h.queue.enqueue(cmd("A"))
        assertEquals(listOf("A"), h.sent)
    }
}
