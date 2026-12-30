package com.omniroute.android.data.activitylog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** One event on its way to the log, before the recorder has decided its id. */
sealed interface ActivityEventRequest {

    /** An event that may fold into an earlier occurrence of itself. */
    data class Quiet(
        val kind: String,
        val summary: String,
        val subject: String = "",
        val code: String = "",
        val severity: String = ActivityRules.SEVERITY_INFO,
        val payload: String? = null,
        val correlationId: String? = null
    ) : ActivityEventRequest

    /** An event whose count must stay exact, so it never folds. */
    data class Failure(
        val kind: String,
        val summary: String,
        val subject: String = "",
        val code: String = "",
        val payload: String? = null,
        val correlationId: String? = null
    ) : ActivityEventRequest

    /** An event about the app itself: no run, no subject. */
    data class App(
        val summary: String,
        val code: String = "",
        val severity: String = ActivityRules.SEVERITY_INFO,
        val payload: String? = null
    ) : ActivityEventRequest
}

/**
 * The activity log off the caller's thread.
 *
 * Every call site is on a path that must not wait: a chat turn between tokens, a tool wrapper around a command, an
 * HTTP callback. [post] puts the event on a bounded channel and returns; one consumer applies the recorder's rules and
 * writes.
 *
 * **The bound is the point.** When the channel is full the event arriving now is dropped and counted, and the next row
 * written says how many were lost. Losing an event is a bad outcome; blocking the thing being logged is a worse one,
 * and a log that silently loses events is the worst of the three - a person would read a clean log that is not the
 * whole story. So the loss is written down in the log itself, with a count, at the moment it happened.
 *
 * Nothing here throws outward. A write that fails - a database closed, locked or full - is swallowed by the consumer:
 * the app carries on and the log is short, which is the right trade for a diagnostic.
 *
 * [flush] exists for tests and for shutdown: it waits until everything posted before it has been written.
 */
class ActivityQueue(
    private val dispatch: (ActivityEventRequest) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val capacity: Int = DEFAULT_CAPACITY,
    private val onDropped: (Int) -> Unit = {}
) {

    private sealed interface Message {
        data class Write(val request: ActivityEventRequest) : Message
        data class Barrier(val done: CompletableDeferred<Unit>) : Message
        data object Stop : Message
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val queue = Channel<Message>(capacity = capacity)

    /** Events the channel refused because it was full, since they were last written down. */
    private var dropped = 0

    @Volatile
    private var closed = false

    init {
        scope.launch {
            for (message in queue) {
                when (message) {
                    is Message.Write -> consume(message.request)
                    is Message.Barrier -> {
                        // A burst that ends the stream would otherwise never be written down: the note is due at the next
                        // write, and a flush is a promise that everything before it has been accounted for.
                        reportDrops()
                        message.done.complete(Unit)
                    }
                    Message.Stop -> break
                }
            }
        }
    }

    /**
     * Hands one event to the log. Returns false when it was dropped because the queue was full.
     *
     * The boolean is for tests and for a caller that wants to know; nothing in the app branches on it.
     */
    fun post(request: ActivityEventRequest): Boolean {
        if (closed) return false
        val accepted = queue.trySend(Message.Write(request)).isSuccess
        if (!accepted) {
            val lost = synchronized(this) { dropped++ }
            onDropped(lost)
        }
        return accepted
    }

    /**
     * Waits until everything posted before this call has been written.
     *
     * The barrier is *sent*, not offered: a `trySend` that fails on a full queue would return immediately and report
     * "flushed" while nothing had been written - which is exactly the lie this class exists to avoid. If the queue is
     * closed there is nothing to wait for.
     */
    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        val sent = runCatching { queue.send(Message.Barrier(done)) }.isSuccess
        if (sent) done.await()
    }

    /** Stops the consumer. Anything posted afterwards is refused rather than buffered forever. */
    fun close() {
        closed = true
        queue.trySend(Message.Stop)
    }

    private fun consume(request: ActivityEventRequest) {
        try {
            reportDrops()
            dispatch(request)
        } catch (_: Throwable) {
            // A diagnostic that fails must not take the caller - or the consumer - down with it.
        }
    }

    /** Writes the loss down before the next event, so the count is never silently forgotten. */
    private fun reportDrops() {
        val lost = synchronized(this) {
            val current = dropped
            dropped = 0
            current
        }
        val note = ActivityRules.dropNote(lost) ?: return
        runCatching {
            dispatch(
                ActivityEventRequest.App(
                    summary = note,
                    code = "events_dropped",
                    severity = ActivityRules.SEVERITY_WARNING
                )
            )
        }
    }

    companion object {
        /** How many events may wait. Big enough for a burst, small enough that a stuck consumer cannot eat memory. */
        const val DEFAULT_CAPACITY = 512
    }
}
