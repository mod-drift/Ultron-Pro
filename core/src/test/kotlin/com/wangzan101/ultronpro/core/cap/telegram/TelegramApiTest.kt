package com.wangzan101.ultronpro.core.cap.telegram

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class TelegramApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: TelegramApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `sanitizeToken strips whitespace and optional bot prefix`() {
        assertEquals("123456:ABCdefGHIjklMNOpqrsTUVwxyz", TelegramApi.sanitizeToken("  bot123456:ABCdefGHIjklMNOpqrsTUVwxyz  "))
        assertEquals("123456:ABCdefGHIjklMNOpqrsTUVwxyz", TelegramApi.sanitizeToken("123456:ABCdefGHIjklMNOpqrsTUVwxyz"))
        assertTrue(TelegramApi.isValidTokenFormat("123456:ABCdefGHIjklMNOpqrsTUVwxyz"))
        assertFalse(TelegramApi.isValidTokenFormat("not-a-token"))
    }

    @Test
    fun `getMe parses bot info`() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"ok":true,"result":{"id":42,"username":"ultronpro_demo_bot","first_name":"ULTRON-PRO"}}"""),
        )
        val info = api.getMe("123456:ABCdefGHIjklMNOpqrsTUVwxyz")
        assertEquals(42L, info.id)
        assertEquals("ultronpro_demo_bot", info.username)
        assertEquals("ULTRON-PRO", info.firstName)
        val req = server.takeRequest()
        assertEquals("/bot123456:ABCdefGHIjklMNOpqrsTUVwxyz/getMe", req.path)
    }

    @Test
    fun `sendMessage splits oversized messages into multiple requests`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":1,"chat":{"id":99,"type":"private"}}}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":2,"chat":{"id":99,"type":"private"}}}"""))
        val big = "a".repeat(4096) + " b".repeat(50)
        api.sendMessage("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 99L, big)
        assertEquals(2, server.requestCount)
    }

    /** Token rejection (401/404) is considered invalid regardless of whether the error body can be parsed; other error codes and network errors are not counted. */
    @Test
    fun `revoked token is recognized from both error shapes`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error_code":401,"description":"Unauthorized"}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("not json"))
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"ok":false,"error_code":409,"description":"Conflict"}"""))
        server.enqueue(MockResponse().setResponseCode(502).setBody("bad gateway"))
        val errors = List(4) { runCatching { api.getUpdatesCancellable("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 0) }.exceptionOrNull()!! }
        assertEquals(listOf(true, true, false, false), errors.map { it.isRevokedToken() })
        assertEquals(false, java.io.IOException("offline").isRevokedToken())
    }

    @Test
    fun `sendMessage returns first message id and deleteMessage removes it`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":77,"chat":{"id":99,"type":"private"}}}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":true}"""))

        val sentId = api.sendMessage("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 99L, "ULTRON-PRO is thinking…")
        assertEquals(77L, sentId)

        api.deleteMessage("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 99L, 77L)
        server.takeRequest()
        val req = server.takeRequest()
        assertEquals("/bot123456:ABCdefGHIjklMNOpqrsTUVwxyz/deleteMessage", req.path)
        assertTrue(req.body.readUtf8().contains("\"message_id\":77"))
    }

    private fun rateLimited(seconds: Int) = MockResponse().setResponseCode(429)
        .setBody("""{"ok":false,"error_code":429,"description":"Too Many Requests: retry after $seconds","parameters":{"retry_after":$seconds}}""")

    /** When being flow-limited (429), wait for the number of seconds specified by the server and resend the same request as it is; when long replies are fragmented and sent continuously, the same session will only be allowed one request per second. */
    @Test
    fun `sendMessage retries once after rate limit`() = runBlocking {
        server.enqueue(rateLimited(1))
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":5,"chat":{"id":99,"type":"private"}}}"""))

        val started = System.nanoTime()
        val sentId = api.sendMessage("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 99L, "second half")
        assertEquals(5L, sentId)
        assertEquals(2, server.requestCount)
        val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
        val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
        assertEquals(first.path, second.path)
        val firstBody = first.body.readUtf8()
        val secondBody = second.body.readUtf8()
        assertEquals(firstBody, secondBody)
        // Wait for the second the service says
        assertTrue(System.nanoTime() - started >= TimeUnit.SECONDS.toNanos(1))
    }

    /** The resend is still limited: no more attempts, just thrown out as usual (the result is still a failure to send). */
    @Test
    fun `rate limit twice still fails after the one retry`() = runBlocking {
        server.enqueue(rateLimited(1))
        server.enqueue(rateLimited(1))

        val e = runCatching { api.sendMessage("123456:ABCdefGHIjklMNOpqrsTUVwxyz", 99L, "hi") }.exceptionOrNull()
        assertTrue(e.toString(), e is TelegramApiException && e.code == 429)
        assertEquals(2, server.requestCount)
    }

    /** How long to wait: The server said the number of seconds to press, which is limited to 1 to 15 seconds; it did not say to press 2 seconds. */
    @Test
    fun `rate limit wait follows retry_after within bounds`() {
        assertEquals(2_000L, telegramRetryDelayMs(null))
        assertEquals(3_000L, telegramRetryDelayMs(3))
        assertEquals(1_000L, telegramRetryDelayMs(0))
        assertEquals(15_000L, telegramRetryDelayMs(999))
    }
}
