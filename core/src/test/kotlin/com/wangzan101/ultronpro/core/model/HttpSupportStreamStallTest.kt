package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * The service has been waiting up to the top to send a SSE comment or to empty a `data:` event saver: byte is always coming, the time of the patch is never triggered.
 * Streams with only keep-alives and no data must end according to the network timeout after twice the read timeout; healthy streams with keep-alives sandwiched between data will not be affected.
 */
class HttpSupportStreamStallTest {
    private val servers = mutableListOf<KeepAliveSseServer>()

    @After fun tearDown() { servers.forEach(Closeable::close) }

    private fun server(script: KeepAliveSseServer.Sink.() -> Unit) = KeepAliveSseServer(script).also(servers::add)

    private fun http(readTimeoutMs: Long = READ_TIMEOUT_MS) =
        OkHttpClient.Builder().readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).build()

    /** A protocol: adapter, a complete reply (the first few pieces have text, the rest to the final state; each piece is its `data:` line) and the text obtained after reading. */
    private class Protocol(
        val name: String,
        val build: (KeepAliveSseServer, OkHttpClient) -> StreamingChatModel,
        val head: List<List<String>>,
        val tail: List<List<String>>,
        val text: String,
    )

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))

    private val protocols = listOf(
        Protocol("Chat Completions", { s, http -> OpenAiCompatModel("${s.baseUrl}/v1", "k", "m", caps, http) },
            listOf(listOf("""♪ "choices": ["delta" ]""")),
            listOf(
                listOf("""{"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":9,"completion_tokens":2}}"""),
                listOf("[DONE]"),
            ), "complete"),
        Protocol("Messages", { s, http -> AnthropicModel(s.baseUrl, "k", "m", caps, http) },
            listOf(
                listOf("""{"type":"message_start","message":{"usage":{"input_tokens":10,"output_tokens":0}}}"""),
                listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""),
                listOf(""""type": "content_block_delta", "index": "0", "delta": "type": "text_delta", "text": "All" }"""),
            ),
            listOf(
                listOf("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}"""),
                listOf("""{"type":"message_stop"}"""),
            ), "complete"),
        Protocol("Responses", { s, http -> ResponsesModel(s.baseUrl, BearerToken.fixed("k"), "m", caps, http) },
            listOf(listOf(""""type": "response.output_text.delta", "delta": "All"""")),
            listOf(
                listOf("""{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":12,"output_tokens":4,"input_tokens_details":{"cached_tokens":8}}}}"""),
            ), "complete"),
        Protocol("generateContent", { s, http -> GeminiModel(s.baseUrl, "k", "m", caps, http) },
            listOf(listOf(""""candidates": ["content":["parts":["text": "You"}, "usageMetadata":"promptTokenCount": "11", "candidatesTokenCount":1"]""")),
            listOf(
                listOf("""♪ "candidates": ["content":["parts":["text": "Good"] ♪ ♪ finishReason": "STOP" ♪"""),
                listOf("""{"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4}}"""),
            ), "Hello"),
    )

    private fun KeepAliveSseServer.Sink.events(list: List<List<String>>): Boolean =
        list.fold(true) { ok, lines -> ok && event(*lines.toTypedArray()) }

    /** The read loop is thrown on the callback thread of OkHttp, and a copy is made when the coroutine is restored (stack recovery). The original exception is hung on cause, so follow the chain to find it. */
    private fun isReadTimeout(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.any { it is SocketTimeoutException }

    private fun chain(error: Throwable?): String =
        generateSequence(error) { it.cause }.joinToString(" <- ") { "${it::class.java.name}: ${it.message}" }

    /** Each protocol starts a service and runs at the same time. */
    private suspend fun each(
        script: (KeepAliveSseServer.Sink, Protocol) -> Unit,
        check: suspend (Protocol, KeepAliveSseServer, Long) -> Unit,
    ) {
        coroutineScope {
            protocols.map { p ->
                async {
                    val server = server { script(this, p) }
                    val began = System.nanoTime()
                    check(p, server, began)
                }
            }.awaitAll()
        }
    }

    /** Only keep-alive streams (at the beginning, or after output is halfway through): end with network timeout after twice the read timeout, and the connection is closed by the client. [keepAlive] Send one to keep alive. */
    private suspend fun assertOnlyKeepAliveTimesOut(keepAlive: KeepAliveSseServer.Sink.() -> Boolean) {
        val stalls = listOf(
            "Open and save" to { s: KeepAliveSseServer.Sink, _: Protocol -> while (keepAlive(s)) s.pause(50) },
            "After half of the output, only keep-alive is left" to { s: KeepAliveSseServer.Sink, p: Protocol -> s.events(p.head); while (keepAlive(s)) s.pause(50) },
        )
        for ((scenario, script) in stalls) {
            each(script) { p, server, began ->
                val failure = try {
                    withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
                    null
                } catch (e: ModelError.Network) {
                    e
                }
                val label = "${p.name}·$scenario"
                assertNotNull("$label:, only the flow of the safe must end over time", failure)
                assertTrue("$label:, actually, is a ${chain(failure)} to read the reading timeout", isReadTimeout(failure))
                val elapsedMs = (System.nanoTime() - began) / 1_000_000
                assertTrue("$label: sure has to wait for one more read timeout (total ${2 * READ_TIMEOUT_MS}K2KT), actual ${elapsedMs} ms", elapsedMs >= 2 * READ_TIMEOUT_MS)
                server.awaitClientClosed()
            }
        }
    }

    /** Stream with keepalive annotations only. */
    @Test fun keepAliveOnlyStreamTimesOutAtTwiceTheReadTimeout() = runBlocking {
        assertOnlyKeepAliveTimesOut { comment() }
    }

    /**
     * There is only an empty `data:` event stream (the framing layer does not hand over this kind of event): it has no content and cannot let the pause watchdog think that the data is still coming.
     * Otherwise, the gateway will always be kept alive and will hang indefinitely when the upstream is stuck.
     */
    @Test fun blankDataKeepAliveOnlyStreamTimesOutAtTwiceTheReadTimeout() = runBlocking {
        assertOnlyKeepAliveTimesOut { blankEvent() && blankEvent(spaced = true) }
    }

    /** Keep-alive is sandwiched between data, and the interval does not exceed the read timeout: read as usual. */
    private suspend fun assertHealthyWithKeepAliveBetween(keepAlive: KeepAliveSseServer.Sink.() -> Unit) {
        each({ s, p ->
            (p.head + p.tail).forEach { lines ->
                if (!s.event(*lines.toTypedArray())) return@each
                repeat(4) { s.pause(150); s.keepAlive() }
            }
        }) { p, server, _ ->
            val reply = withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
            assertEquals(p.name, listOf(Part.Text(p.text)), reply.parts)
            assertEquals(p.name, StopReason.EndTurn, reply.stopReason)
            server.awaitClientClosed()
        }
    }

    /** Keep-alive comments sandwiched between data: read as usual. */
    @Test fun commentsBetweenDataLinesDoNotTimeOutAHealthyStream() = runBlocking {
        assertHealthyWithKeepAliveBetween { comment() }
    }

    /** There is a blank `data:` event between the data: it is read as usual, and the blank event is not handed over and does not trigger a pause. */
    @Test fun blankDataKeepAliveBetweenDataLinesDoesNotTimeOutAHealthyStream() = runBlocking {
        assertHealthyWithKeepAliveBetween { blankEvent() }
    }

    /** Clients with a read timeout of 0 (no timeout): There is no time limit for keeping alive, just like before. */
    @Test fun zeroReadTimeoutKeepsWaiting() = runBlocking {
        val p = protocols[0]
        val server = server {
            repeat(30) { comment(); pause(50) }
            events(p.head + p.tail)
        }
        val reply = withTimeout(OUTER_TIMEOUT_MS) {
            p.build(server, http(readTimeoutMs = 0)).completeStreaming("s", user, emptyList()) {}
        }
        assertEquals(listOf(Part.Text(p.text)), reply.parts)
        server.awaitClientClosed()
    }

    /** Comparison: When the server is completely silent, it is still terminated by the socket read timeout, and this path remains unchanged. */
    @Test fun silentStreamStillTimesOutByTheSocketReadTimeout() = runBlocking {
        val p = protocols[0]
        val server = server { }
        val failure = try {
            withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
            null
        } catch (e: ModelError.Network) {
            e
        }
        assertNotNull("The quiet flow must end over time on the Internet", failure)
        assertTrue("To get read time out, it's actually ${chain(failure)}", isReadTimeout(failure))
    }

    private companion object {
        const val READ_TIMEOUT_MS = 1_000L
        const val OUTER_TIMEOUT_MS = 10_000L
    }
}
