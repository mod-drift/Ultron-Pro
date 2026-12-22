package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Anthropic, Responses and non-pooled abilities (Pictures, Read Aloud, Decision, Video, Search Ground) are also rotated by key pool:
 * Each time you request to take one, if it is rejected (429/401/403), the account will be replaced with the next one. Each key will be tried once at most; the entire chain of connected keys will not be sent out as one.
 */
class KeyPoolCoverageTest {
    private val caps = Capabilities(true, false, 32000, false)

    /** A 1x1 PNG, the image adapter recognizes the format according to the file header, and a few bytes cannot pass. */
    private val png = Base64.getEncoder().encodeToString(
        Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        ),
    )

    /** Record the key and status that are rejected each time, and use the successful key; the pool returns to the next one based on the rejected key, and the same set of accounting as [KeyPoolManager]. */
    private class Pool(vararg poolKeys: String) {
        val keys = poolKeys.toMutableList()
        val rejected = mutableListOf<Pair<String, Int>>()
        val accepted = mutableListOf<String>()
        val next = { keys.firstOrNull() }
        val reject = object : KeyLedger {
            override fun rejected(key: String, retryAfterMs: Long?, status: Int) {
                this@Pool.rejected += key to status
                keys.remove(key)
            }
            override fun accepted(key: String) { this@Pool.accepted += key }
        }
    }

    @Test fun `anthropic rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val pool = Pool("k1", "k2", "k3")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401, "k2" to 429), pool.rejected)
            assertEquals(listOf("k3"), pool.accepted)
            assertEquals(listOf("k1", "k2", "k3"), (1..3).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `anthropic streaming rotates before any event is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{}}\n\n" +
                    "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0," +
                    "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n" +
                    "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0," +
                    "\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n" +
                    "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n" +
                    "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val chunks = mutableListOf<String>()
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val reply = model.completeStreaming("s", emptyList(), emptyList(), chunks::add)

            assertEquals(listOf(Part.Text("ok")), reply.parts)
            assertEquals("ok", chunks.last())
            assertEquals(listOf("k1" to 403), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `responses with a fixed key rotates when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** Responses for subscription login and account login do not connect to the key pool: if the token is rejected, an error will still be reported and the key will not be changed. */
    @Test fun `responses without a pool does not rotate`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("fixed"), "m", caps, OkHttpClient())

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
            assertEquals("Bearer fixed", server.takeRequest().getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun `openai images rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            val pool = Pool("k1", "k2")
            val model = OpenAiImagesModel(server.url("/v1").toString(), null, "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `gemini image rotates to the next key when one is rejected`() = runTest {
        val image = MockWebServer().also { it.start() }
        try {
            image.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            // 403 and 401 are in the adapter, and the pool is running out of both; this is just "this is the change."
            assertEquals(listOf("k1"), pool.rejected.map { it.first })
            assertEquals(listOf("k1", "k2"), (1..2).map { image.takeRequest().getHeader("x-goog-api-key") })
        } finally { image.shutdown() }
    }

    @Test fun `gemini tts rotates to the next key when one is rejected`() = runTest {
        val tts = MockWebServer().also { it.start() }
        try {
            tts.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "Kore"))

            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { tts.takeRequest().getHeader("x-goog-api-key") })
        } finally { tts.shutdown() }
    }

    @Test fun `openai speech rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav")
                .setBody(Buffer().write(Pcm16.wav(byteArrayOf(1, 2, 3, 4), 24_000))))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1", TtsCapabilities(voices = setOf("alloy")),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "alloy"))

            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** Streaming reading: When the key is rejected, change the key and resend it; the replaced key will be rejected before the error is reported as usual, and the same key will not be tried twice. */
    @Test fun `streaming speech rotates before any audio is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1",
                TtsCapabilities(voices = setOf("alloy"), formats = setOf("wav", "pcm")), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching {
                model.streamAudio(TtsRequest("hi", "alloy", format = "pcm")).toList()
            }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 429, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun `a pool with one rejected key reports the failure without retrying it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("only")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("only" to 401), pool.rejected)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** For adapters that are not connected to the pool, use the one provided during the organization; if not provided, the Key header will not be sent. */
    @Test fun `adapters without a pool keep sending the single configured key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val model = AnthropicModel(server.url("/").toString(), "single", "m", caps, OkHttpClient())

            model.complete("s", emptyList(), emptyList())

            assertEquals("single", server.takeRequest().getHeader("x-api-key"))
        } finally { server.shutdown() }
    }

    @Test fun `failures that are not key rejections are rethrown without rotating`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Server)
            assertTrue(pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Video: When the submission is rejected, change to the next key and resend it; after the task is created, the query and cancellation will use the same key when it was submitted. */
    @Test fun `video submit rotates and later polls keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setBody("""{"id":"job-1"}"""))
            server.enqueue(MockResponse().setBody("""{"status":"succeeded","content":{"video_url":"http://cdn/v.mp4"}}"""))
            val pool = Pool("k1", "k2")
            val model = ArkSeedanceModel(server.url("/api/v3").toString().trimEnd('/'), "", "m",
                ArkSeedance.COMMON, OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("http://cdn/v.mp4", out.url)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2"),
                (1..3).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** OpenAI video (same as the previous one): When the submission is rejected, change the key and resend it; after the task is built, the query and download will use the key that was submitted. */
    @Test fun `openai video submit rotates and later polls and downloads keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"slow down","type":"rate_limit_exceeded"}}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"queued"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"completed"}"""))
            server.enqueue(MockResponse().setBody("mp4"))
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("video_1", out.jobId)
            assertEquals("mp4", out.bytes?.decodeToString())
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2", "Bearer k2"),
                (1..4).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `openai video submit rotates on an invalid key and rethrows when the pool runs out`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** If there is no pool, it will be the same as before: one Key, throw it away if it is rejected, and do not reissue it. */
    @Test fun `openai video submit without a pool does not rotate`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}"""))
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Place the pool in VideoEndpoint at the wiring end: the backend needs to hand it over to the adapter. */
    @Test fun `openai video backend hands the pool to the adapter`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideos.create(VideoEndpoint(server.url("/v1").toString().trimEnd('/'), "", "sora-2", OkHttpClient(),
                nextKey = pool.next, keyLedger = pool.reject))

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** A call that directly throws a failure: each key is tried at most once. If there is no other available key in the pool, the last exception will be thrown back unchanged. */
    @Test fun `failure based rotation tries each key once and rethrows the last failure`() = runTest {
        val pool = Pool("k1", "k2")
        val sent = mutableListOf<String?>()
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject) { key ->
                sent += key
                throw ModelError.Auth()
            }
        }.exceptionOrNull()

        assertTrue(error is ModelError.Auth)
        assertEquals(listOf("k1", "k2"), sent)
        assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
    }

    @Test fun `failure based rotation stops when retrying is no longer allowed`() = runTest {
        val pool = Pool("k1", "k2")
        var retried = false
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject, mayRetry = { retried }) { throw ModelError.RateLimited(null) }
        }.exceptionOrNull()

        assertTrue(error is ModelError.RateLimited)
        assertTrue(pool.rejected.isEmpty())
    }

    /**
     * 403 says "This account cannot be used": this time, it's a successful request to replace the other account with another one that can be opened
     * The first one in the pool does not count - it can still be used on other models.
     */
    @Test fun `403 model not available switches key for this request without marking it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody(
                """{"type":"error","error":{"type":"permission_error","message":"Request denied. Model not available for this organization."}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}""",
            ))
            // Like Shin Ji: The one that wasn't accounted for is still in the pool
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = AnthropicModel(server.url("/").toString(), "", "claude-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertTrue("Not to account: $rejected", rejected.isEmpty())
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    /** This model is not enabled for every game in the pool: every game is tried once, the last error is reported, and no accounting is recorded. */
    @Test fun `403 model not available on every key reports the last error without marking any`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(403).setBody(
                    """{"error":{"code":403,"message":"Your project does not have access to the model gemini-x.","status":"PERMISSION_DENIED"}}""",
                ))
            }
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("Expecting ModelNotAvailable, Actual $error", error is ModelError.ModelNotAvailable)
            assertTrue("Not to account: $rejected", rejected.isEmpty())
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Responses 429 says `insufficient_quota` means that the balance of the account to which this Key belongs has been used up: cool down this one, replace it with another one and resend it. */
    @Test fun `responses 429 insufficient quota cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody(
                """{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","code":"insufficient_quota"}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /**
     * 429 from Gemini says the account number is zero in this model (limit: 0): the amount is by account number, cool this for the next one;
     * If everything in the pool is the same, it will be reported truthfully that the model cannot be used and will be handed over to backup for replacement.
     */
    @Test fun `gemini 429 zero quota for the model cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(429).setBody(
                    """{"error":{"code":429,"message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-x","status":"RESOURCE_EXHAUSTED"}}""",
                ))
            }
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("Expecting ModelNotAvailable, Actual $error", error is ModelError.ModelNotAvailable)
            assertEquals(listOf("k1" to 429, "k2" to 429), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini responds to HTTP 400 + API_KEY_INVALID for invalid keys: the bad keys are exhausted, replace them with a healthy key and resend successfully. */
    @Test fun `gemini http 400 api key invalid exhausts that key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""))
            val pool = Pool("bad", "good")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            // 400: The pool also depleted the bad key sign by pressing a status outside of 429
            assertEquals(listOf("bad" to 400), pool.rejected)
            assertEquals(listOf("bad", "good"), (1..2).map { server.takeRequest().getHeader("x-goog-api-key") })
        } finally { server.shutdown() }
    }

    /** Ordinary 400 (parameter write error) is not a matter of Key: it fails immediately, neither exhausting the Key nor changing the Key and resending. */
    @Test fun `gemini plain 400 fails without burning or rotating the key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name at 'contents'.","status":"INVALID_ARGUMENT"}}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("Expecting 400 failure, actual $error", error is ModelError.Server && error.status == 400)
            assertTrue("Not to account: ${pool.rejected}", pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini images and readings share the same set of 400 API_KEY_INVALID Judgment: The bad key is exhausted, and the replacement of a healthy key is successful. */
    @Test fun `gemini image and tts also treat http 400 api key invalid as a rejected key`() = runTest {
        val image = MockWebServer().also { it.start() }
        val tts = MockWebServer().also { it.start() }
        try {
            val invalidKey = {
                MockResponse().setResponseCode(400).setBody(
                    """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}""",
                )
            }
            val pool = Pool("bad", "good")
            image.enqueue(invalidKey())
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)
                .generate(ImageRequest("a cat"))

            val ttsPool = Pool("bad", "good")
            tts.enqueue(invalidKey())
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = ttsPool.next, keyLedger = ttsPool.reject)
                .synthesize(TtsRequest("hi", "Kore"))

            // The failed rotation reports Auth as 401. The bad one is a good one
            assertEquals(listOf("bad" to 401), pool.rejected)
            assertEquals(listOf("bad" to 401), ttsPool.rejected)
            assertEquals(2, image.requestCount)
            assertEquals(2, tts.requestCount)
        } finally {
            image.shutdown()
            tts.shutdown()
        }
    }
}
