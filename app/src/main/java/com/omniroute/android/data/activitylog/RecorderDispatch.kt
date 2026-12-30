package com.omniroute.android.data.activitylog

/**
 * The one line between the queue and the recorder: an [ActivityEventRequest] becomes a write.
 *
 * [ActivityQueue] takes a `(ActivityEventRequest) -> Unit` and knows nothing about ids, clipping or pruning;
 * [ActivityRecorder] knows all three and nothing about channels. This is where the two meet, and it is a class rather
 * than a lambda in the wiring so that the mapping is named, testable, and visible to whoever reads the wiring next.
 *
 * The mapping is not a formality - each kind of request takes a different path through the recorder:
 *
 * - a **quiet** request gets the identity id and may fold into an earlier occurrence;
 * - a **failure** gets a fresh id and never folds, because the number of failures has to stay exact;
 * - an **app** event has no run, so its id cannot carry a correlation id even by accident.
 */
class RecorderDispatch(private val recorder: ActivityRecorder) : (ActivityEventRequest) -> Unit {

    override fun invoke(request: ActivityEventRequest) {
        when (request) {
            is ActivityEventRequest.Quiet -> recorder.chatter(
                kind = request.kind,
                summary = request.summary,
                subject = request.subject,
                code = request.code,
                severity = request.severity,
                payload = request.payload,
                correlationId = request.correlationId
            )
            is ActivityEventRequest.Failure -> recorder.failure(
                kind = request.kind,
                summary = request.summary,
                subject = request.subject,
                code = request.code,
                payload = request.payload,
                correlationId = request.correlationId
            )
            is ActivityEventRequest.App -> recorder.app(
                summary = request.summary,
                code = request.code,
                severity = request.severity,
                payload = request.payload
            )
        }
    }
}
