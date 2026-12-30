package com.omniroute.android.data.activitylog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue's two promises: the caller never waits, and nothing is lost silently.
 *
 * The tests post, flush, and read what the consumer dispatched, so they assert the order the log sees rather than the
 * internals of a channel. A single-threaded dispatcher keeps the sequence deterministic.
 */
class ActivityQueueTest {

    private val dispatched = ArrayList<ActivityEventRequest>()

    private fun queue(capacity: Int = 8, dispatch: (ActivityEventRequest) -> Unit = { dispatched += it }) =
        ActivityQueue(dispatch = dispatch, dispatcher = Dispatchers.Unconfined, capacity = capacity)

    @Test
    fun aPostedEventReachesTheLog() = runBlocking {
        val queue = queue()

        assertTrue(queue.post(ActivityEventRequest.Quiet(kind = "tool_call", summary = "read a.txt")))
        queue.flush()

        assertEquals(1, dispatched.size)
        assertEquals("read a.txt", (dispatched.single() as ActivityEventRequest.Quiet).summary)
        queue.close()
    }

    @Test
    fun eventsAreWrittenInTheOrderTheyWerePosted() = runBlocking {
        val queue = queue()

        (1..5).forEach { queue.post(ActivityEventRequest.App(summary = "event $it")) }
        queue.flush()

        assertEquals(
            listOf("event 1", "event 2", "event 3", "event 4", "event 5"),
            dispatched.map { (it as ActivityEventRequest.App).summary }
        )
        queue.close()
    }

    @Test
    fun aFullQueueDropsTheNewestAndSaysSoOnTheNextWrite() = runBlocking {
        // A consumer that never runs until the queue is already full: this is the burst the bound exists for.
        val held = ArrayList<ActivityEventRequest>()
        val gate = java.util.concurrent.CountDownLatch(1)
        val queue = ActivityQueue(
            dispatch = { event -> gate.await(); held += event },
            dispatcher = Dispatchers.IO,
            capacity = 2
        )

        repeat(6) { queue.post(ActivityEventRequest.App(summary = "burst $it")) }
        gate.countDown()
        queue.flush()

        val notes = held.filterIsInstance<ActivityEventRequest.App>().filter { it.code == "events_dropped" }
        assertTrue("the log must say what it lost", notes.isNotEmpty())
        assertTrue(notes.first().summary.contains("activity events were dropped"))
        queue.close()
    }

    @Test
    fun theDropNoteIsWrittenOnlyOnceForOneBurst() = runBlocking {
        val held = ArrayList<ActivityEventRequest>()
        val gate = java.util.concurrent.CountDownLatch(1)
        val queue = ActivityQueue(
            dispatch = { event -> gate.await(); held += event },
            dispatcher = Dispatchers.IO,
            capacity = 1
        )

        repeat(4) { queue.post(ActivityEventRequest.App(summary = "burst $it")) }
        gate.countDown()
        queue.flush()

        val notes = held.filterIsInstance<ActivityEventRequest.App>().count { it.code == "events_dropped" }
        assertTrue("a count written per event would be noise", notes <= 1)
        queue.close()
    }

    @Test
    fun aConsumerThatThrowsDoesNotStopTheQueue() = runBlocking {
        var calls = 0
        val queue = ActivityQueue(
            dispatch = { calls++; if (calls == 1) error("the database is closed") },
            dispatcher = Dispatchers.Unconfined,
            capacity = 8
        )

        queue.post(ActivityEventRequest.App(summary = "first"))
        queue.post(ActivityEventRequest.App(summary = "second"))
        queue.flush()

        assertEquals(2, calls)
        queue.close()
    }

    @Test
    fun aClosedQueueRefusesNewEventsRatherThanBufferingThem() {
        val queue = queue()
        queue.close()

        assertFalse(queue.post(ActivityEventRequest.App(summary = "after close")))
    }

    @Test
    fun theCapacityIsTheOldWritersSoABurstBehavesTheSameWay() {
        assertEquals(512, ActivityQueue.DEFAULT_CAPACITY)
    }
}
