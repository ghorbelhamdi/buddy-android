package com.omniroute.android.agent

import com.omniroute.android.loop.StreamEnd
import com.omniroute.android.loop.TurnMessage
import com.omniroute.android.loop.TurnPort
import com.omniroute.android.loop.TurnRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * A round over HTTP: one POST, one streamed answer, read line by line.
 *
 * `HttpURLConnection` and no library, which is what buddy itself uses everywhere it talks to a server - so this is a
 * second use of something the tree already has rather than a new dependency for one call site.
 *
 * The wire format is the port's own business ([shape]), and nothing above it can see which one it is: the round gets
 * [StreamEvent]s and a [StreamEnd], and a second kind of source is a second port rather than a second branch.
 *
 * Three details are load-bearing:
 *
 * - **A cancelled round closes its socket.** Cancelling the coroutine disconnects the connection, which is what makes a
 *   blocking read return; a stop that leaves the request running has not stopped anything. Without that, "stop" would
 *   mark the screen idle while the phone kept downloading an answer nobody would read.
 * - **A non-2xx answer is reported with its own words, cut short.** The provider's error body is the only thing that says
 *   what went wrong, and it is also a page of HTML often enough - so it is kept up to [MAX_ERROR_CHARS] and reported as
 *   a failure rather than being parsed as a stream.
 * - **Reading is chunked, not line-by-line.** The reader is fed whatever arrived and [LineSplitter] assembles the lines,
 *   because a socket splits wherever it likes.
 */
class HttpTurnPort(
    private val url: String,
    private val model: String,
    private val apiKey: () -> String?,
    private val toolsJson: String? = null,
    private val shape: StreamShape = StreamShape.OPENAI_SSE,
    private val headers: Map<String, String> = emptyMap(),
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 180_000,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : TurnPort {

    override suspend fun stream(
        request: TurnRequest,
        conversation: List<TurnMessage>,
        onEvent: suspend (StreamEvent) -> Unit
    ): StreamEnd = withContext(dispatcher) {
        val body = ChatRequestBody.of(
            ChatRequest(model = model, messages = conversation, stream = true, toolsJson = toolsJson)
        )
        val connection = URL(url).openConnection() as HttpURLConnection
        val cancel = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { connection.disconnect() }
        }
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "text/event-stream")
            apiKey()?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val status = connection.responseCode
            if (status !in 200..299) {
                val text = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                return@withContext StreamEnd.Failed("the provider answered $status: " + clip(text))
            }

            val reader = (connection.inputStream ?: return@withContext StreamEnd.Failed("the provider sent no body"))
                .bufferedReader(Charsets.UTF_8)
            val splitter = LineSplitter()
            val buffer = CharArray(BUFFER_CHARS)
            var failure: String? = null
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = reader.read(buffer)
                if (read < 0) break
                val chunk = String(buffer, 0, read)
                for (line in splitter.feed(chunk)) {
                    failure = deliver(line, onEvent) ?: failure
                }
            }
            splitter.flush()?.let { line -> failure = deliver(line, onEvent) ?: failure }
            if (failure != null) StreamEnd.Failed(failure!!) else StreamEnd.Done
        } catch (io: IOException) {
            // A disconnected socket looks exactly like a network failure, so which one it is decides what we say: a
            // cancelled round stopped on purpose and must not be reported as an error.
            if (!currentCoroutineContext().isActive) throw CancellationException("stopped")
            StreamEnd.Failed(io.message ?: "the connection failed")
        } finally {
            cancel?.dispose()
            runCatching { connection.disconnect() }
        }
    }

    /** Reads one line and reports what it carried. Returns a failure message when the line was one. */
    private suspend fun deliver(line: String, onEvent: suspend (StreamEvent) -> Unit): String? {
        var failure: String? = null
        for (event in StreamReader.read(shape, line)) {
            if (event is StreamEvent.Failed) failure = event.message
            onEvent(event)
        }
        return failure
    }

    private fun clip(text: String): String {
        val flat = text.replace('\n', ' ').replace('\r', ' ').trim()
        return if (flat.length <= MAX_ERROR_CHARS) flat else flat.take(MAX_ERROR_CHARS) + "…"
    }

    companion object {
        private const val BUFFER_CHARS = 4096

        /** Enough of an error body to say what went wrong, and short enough not to be a page of HTML in a bubble. */
        const val MAX_ERROR_CHARS = 500
    }
}
