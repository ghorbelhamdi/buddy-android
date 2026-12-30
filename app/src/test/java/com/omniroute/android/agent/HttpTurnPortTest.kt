package com.omniroute.android.agent

import com.omniroute.android.loop.StreamEnd
import com.omniroute.android.loop.TurnMessage
import com.omniroute.android.loop.TurnRequest
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/**
 * The port against a real socket, on a server the test starts.
 *
 * `HttpURLConnection` is the JDK's here as it is the platform's on a phone, so the whole path - request body, chunked
 * reading, line assembly, event parsing - runs for real. That is worth more than a fake connection: the parts that
 * break are the ones between the layers, and a fake would not have them.
 */
class HttpTurnPortTest {

    private var server: HttpServer? = null

    private fun serve(handler: (HttpExchange) -> Unit): String {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/v1/chat/completions") { exchange -> handler(exchange) }
        http.executor = null
        http.start()
        server = http
        return "http://127.0.0.1:${http.address.port}/v1/chat/completions"
    }

    @After
    fun stop() {
        server?.stop(0)
    }

    private val request = TurnRequest("session-1", "message-1", "turn-1a2b3c4d", "hello")
    private val conversation = listOf(TurnMessage("user", "hello"))

    @Test
    fun aStreamedAnswerArrivesAsEventsAndEndsCleanly() = runBlocking {
        val url = serve { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                // Split mid-line and mid-document, the way a socket does.
                out.write("data: {\"choices\":[{\"delta\":{\"cont".toByteArray())
                out.flush()
                out.write("ent\":\"Hi\"}}]}\n\ndata: [DONE]\n\n".toByteArray())
                out.flush()
            }
        }
        val port = HttpTurnPort(url = url, model = "gpt-4o", apiKey = { "sk-test" })

        val events = ArrayList<StreamEvent>()
        val end = withTimeout(10_000) { port.stream(request, conversation) { events += it } }

        assertEquals(StreamEnd.Done, end)
        assertEquals(listOf(StreamEvent.Text("Hi"), StreamEvent.Done), events)
    }

    @Test
    fun theRequestBodyCarriesTheConversationAndTheKey() = runBlocking {
        var seen: String? = null
        var auth: String? = null
        val url = serve { exchange ->
            seen = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { it.write("data: [DONE]\n\n".toByteArray()) }
        }
        val port = HttpTurnPort(url = url, model = "gpt-4o", apiKey = { "sk-test" })

        port.stream(request, conversation) { }

        assertTrue(seen!!.contains("\"model\":\"gpt-4o\""))
        assertTrue(seen!!.contains("hello"))
        assertEquals("Bearer sk-test", auth)
    }

    @Test
    fun anErrorAnswerIsReportedWithTheProvidersOwnWords() = runBlocking {
        val url = serve { exchange ->
            val body = "{\"error\":{\"message\":\"invalid api key\"}}".toByteArray()
            exchange.sendResponseHeaders(401, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val port = HttpTurnPort(url = url, model = "gpt-4o", apiKey = { "bad" })

        val end = port.stream(request, conversation) { }

        assertTrue(end is StreamEnd.Failed)
        val message = (end as StreamEnd.Failed).message
        assertTrue(message.contains("401"))
        assertTrue(message.contains("invalid api key"))
    }

    @Test
    fun aCancelledRoundStopsInsteadOfReadingTheWholeAnswer() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val url = serve { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"first\"}}]}\n\n".toByteArray())
                out.flush()
                started.complete(Unit)
                Thread.sleep(5_000) // a provider that keeps the stream open
            }
        }
        val port = HttpTurnPort(url = url, model = "gpt-4o", apiKey = { "sk-test" })
        var stopped: Throwable? = null

        val job = launch(Dispatchers.IO) {
            try {
                port.stream(request, conversation) { }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                stopped = cancelled
            }
        }
        started.await()
        job.cancel()
        job.join()

        assertTrue("a stop must cancel the request, not just the screen", stopped != null)
    }
}
