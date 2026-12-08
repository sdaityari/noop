package com.noop.ble

import com.noop.oura.OuraCommand

/** What the Bluetooth stack said when one command was handed to it. */
internal sealed class OuraWriteResult {
    /** The stack took the command; its completion arrives later through `onCharacteristicWrite`. */
    object Accepted : OuraWriteResult()

    /** Another GATT operation is still in flight, so the same command may be accepted a moment later. */
    object Busy : OuraWriteResult()

    /** The stack refused the command outright; [code] is the raw value `writeCharacteristic` returned. */
    data class Rejected(val code: Int) : OuraWriteResult()

    /** There is no live link or write characteristic, so the command is dropped without a log line. */
    object NoLink : OuraWriteResult()
}

/**
 * Sends Oura commands one at a time. Android allows a single GATT operation in flight per link: a second
 * `writeCharacteristic` issued before the first has completed is refused as busy and never reaches the
 * ring. The connect sequence writes `notify_all` + `get_nonce`, and after auth a burst of seven history and
 * status commands, all within one callback, so without this queue everything after the first command of
 * each burst can be lost with no trace (the 2026-12-08 capture: no reply to `get_events`, `get_battery`,
 * `get_serial` or `get_hardware` in 28 connections).
 *
 * The queue keeps strict FIFO order: a command is handed to the stack only after the previous one
 * completed, a busy refusal is retried on a short timer without letting later commands overtake it, and a
 * command the stack refuses outright is logged with its raw return value and dropped. A write whose
 * completion callback never arrives is released after [stuckAfterMs] so one lost callback cannot stall the
 * session.
 *
 * Pure and platform-neutral on purpose: the owner supplies [send] (the real `writeCharacteristic` call),
 * [scheduleTimer] (a handler post) and [log], so the ordering rules are unit-tested without a phone.
 * Every public method is synchronized because GATT callbacks and the main handler call in from different
 * threads. Android-only: CoreBluetooth has its own send-capacity flow control, so there is no Swift twin.
 */
internal class OuraWriteQueue(
    private val send: (OuraCommand) -> OuraWriteResult,
    private val log: (String) -> Unit,
    private val scheduleTimer: (delayMs: Long, fire: () -> Unit) -> Unit,
    private val busyRetryMs: Long = BUSY_RETRY_MS,
    private val stuckAfterMs: Long = STUCK_AFTER_MS,
    private val maxBusyRetries: Int = MAX_BUSY_RETRIES,
) {
    private val pending = ArrayDeque<OuraCommand>()
    private var inFlight: OuraCommand? = null
    private var waitingToRetry = false
    private var busyRetries = 0

    /** Bumped on every state change that makes an armed timer stale, so a late timer is a no-op. */
    private var timerGeneration = 0

    /** Queue [cmd] behind anything already waiting and send it as soon as the link is free. */
    @Synchronized
    fun enqueue(cmd: OuraCommand) {
        pending.addLast(cmd)
        pump()
    }

    /** The stack reported the in-flight write finished (successfully or not): send the next command. */
    @Synchronized
    fun onWriteCompleted() {
        if (inFlight == null) return
        inFlight = null
        timerGeneration++
        pump()
    }

    /** Forget everything queued. Call when the link goes away or a new one is set up. */
    @Synchronized
    fun clear() {
        pending.clear()
        inFlight = null
        waitingToRetry = false
        busyRetries = 0
        timerGeneration++
    }

    /** Commands waiting to be sent, not counting the one in flight. Test and diagnostic use only. */
    @Synchronized
    fun queuedCount(): Int = pending.size

    private fun pump() {
        while (inFlight == null && !waitingToRetry) {
            val next = pending.firstOrNull() ?: return
            when (val result = send(next)) {
                is OuraWriteResult.Accepted -> {
                    pending.removeFirst()
                    busyRetries = 0
                    inFlight = next
                    armTimer(stuckAfterMs)
                }
                is OuraWriteResult.Busy -> {
                    busyRetries += 1
                    if (busyRetries > maxBusyRetries) {
                        log("Oura: write ${next.label} still refused as busy after $maxBusyRetries retries - dropped")
                        pending.removeFirst()
                        busyRetries = 0
                    } else {
                        if (busyRetries == 1) log("Oura: write ${next.label} deferred - the stack reported another GATT operation in flight")
                        waitingToRetry = true
                        armTimer(busyRetryMs)
                    }
                }
                is OuraWriteResult.Rejected -> {
                    log("Oura: write ${next.label} refused by the stack (writeCharacteristic returned ${result.code}) - dropped")
                    pending.removeFirst()
                    busyRetries = 0
                }
                is OuraWriteResult.NoLink -> {
                    pending.removeFirst()
                    busyRetries = 0
                }
            }
        }
    }

    private fun armTimer(delayMs: Long) {
        val generation = ++timerGeneration
        scheduleTimer(delayMs) { onTimer(generation) }
    }

    @Synchronized
    private fun onTimer(generation: Int) {
        if (generation != timerGeneration) return
        if (waitingToRetry) {
            waitingToRetry = false
        } else {
            val stuck = inFlight ?: return
            log("Oura: write ${stuck.label} reported no completion after ${stuckAfterMs} ms - releasing the queue")
            inFlight = null
        }
        pump()
    }

    companion object {
        /** Gap before a busy command is offered to the stack again. */
        const val BUSY_RETRY_MS = 40L

        /** How long to wait for a completion callback before assuming it was lost. */
        const val STUCK_AFTER_MS = 1_000L

        /** Busy retries for one command before it is dropped (about a second at [BUSY_RETRY_MS]). */
        const val MAX_BUSY_RETRIES = 25
    }
}
