package com.omniroute.android.data.activitylog

import android.content.Context
import com.omniroute.android.loop.TurnLog
import com.omniroute.android.usage.storage.AndroidSqlExecutor
import com.omniroute.android.usage.storage.LedgerDatabase

/**
 * The loop's one reporting call, turned into a row in the activity log.
 *
 * [TurnLog.event] is deliberately plain - not suspending - so a turn can never wait on its own diagnostics. This is the
 * other end of that promise: the call posts to a bounded queue and returns, and the queue's consumer does the writing.
 *
 * **A failure is posted as a failure**, so it does not fold into an earlier one: the number of failures has to stay
 * exact, which is the rule the recorder applies to everything it writes. A quiet event folds by its identity - kind,
 * subject, code and run - so a tool that is called forty times in one turn is one row with a count of forty.
 */
object ActivityWiring {

    @Volatile
    private var queue: ActivityQueue? = null

    /**
     * The log for one process, built on first use.
     *
     * One queue, one recorder, one database handle: a second set would be a second consumer writing the same rows, and
     * the fold would fight itself.
     */
    @JvmStatic
    fun turnLog(context: Context): TurnLog {
        val started = queue ?: synchronized(this) {
            queue ?: build(context.applicationContext).also { queue = it }
        }
        return object : TurnLog {
            override fun event(
                kind: String,
                summary: String,
                code: String,
                severity: String,
                subject: String,
                payload: String?,
                correlationId: String?
            ) {
                started.post(ActivityRequests.of(kind, summary, code, severity, subject, payload, correlationId))
            }
        }
    }

    /**
     * The queue, with its database opened on first **write** rather than on first use.
     *
     * [turnLog] is called from the thread that starts a turn, which is the chat's main thread; opening a SQLite database
     * there would be file I/O on main for a log nobody has asked for yet. The consumer runs on a background dispatcher,
     * so the database is opened there, the first time an event actually arrives.
     */
    private fun build(context: Context): ActivityQueue {
        val database = lazy { LedgerDatabase(context) }
        val recorder = lazy {
            ActivityRecorder(ActivityLogStore(AndroidSqlExecutor(database.value.writableDatabase)))
        }
        return ActivityQueue(dispatch = { request -> RecorderDispatch(recorder.value).invoke(request) })
    }
}

/**
 * The request one loop event becomes. Pure, so the mapping is testable without a database.
 *
 * The severity decides which kind of request it is, and that is the whole reason this is a function rather than a line
 * at the call site: a warning arriving as a quiet request would fold, and the count of failures would be a lie.
 */
object ActivityRequests {

    fun of(
        kind: String,
        summary: String,
        code: String,
        severity: String,
        subject: String = "",
        payload: String? = null,
        correlationId: String? = null
    ): ActivityEventRequest = if (ActivityRules.isFailure(severity)) {
        ActivityEventRequest.Failure(
            kind = kind,
            summary = summary,
            subject = subject,
            code = code,
            payload = payload,
            correlationId = correlationId
        )
    } else {
        ActivityEventRequest.Quiet(
            kind = kind,
            summary = summary,
            subject = subject,
            code = code,
            severity = severity,
            payload = payload,
            correlationId = correlationId
        )
    }
}
