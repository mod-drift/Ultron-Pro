package com.wangzan101.ultronpro.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpenAiCompatModelTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun caps(vision: Boolean = false) = Capabilities(true, vision, 32000, false)
    private fun model(vision: Boolean = false, key: String? = "sk-x") =
        OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), key, "m", caps(vision), OkHttpClient())
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.UltronPro))
    private fun ok(body: String) = MockResponse().setResponseData(body)
    private fun MockResponse.setResponseData(b: String) = setHeader("Content-Type", "application/json").setBody(b)

    private fun body(): kotlinx.serialization.json.JsonObject =
        Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject

    /** Newlines or Chinese characters in the Key cannot interrupt the process when constructing the request, nor can the Key be sent out. */
    @Test fun illegalApiKeyFailsBeforeAnyRequest() = runTest {
        val newline = runCatching { model(key = "sk-\nabc").complete("s", user, emptyList()) }.exceptionOrNull()
        val chinese = runCatching { model(key = "Key: sk").complete("s", user, emptyList()) }.exceptionOrNull()
        assertTrue(newline is ModelError.IllegalHeader)
        assertTrue(chinese is ModelError.IllegalHeader)
        assertEquals(0, server.requestCount)
    }

    /** The callback when the key is rejected should carry the HTTP status code (the wiring department distinguishes 429 cooling and 401/403 exhaustion based on this), and change the key on the spot and try again. */
    @Test fun keyRejectionCallbackCarriesStatusAndRotates() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":"hi"}}]}"""))
        val keys = ArrayDeque(listOf("sk-bad", "sk-good"))
        val rejected = mutableListOf<Triple<String, Long?, Int>>()
        val m = OpenAiCompatModel(
            server.url("/v1").toString().trimEnd('/'), "sk-static", "m", caps(), OkHttpClient(),
            keySupplier = { keys.removeFirstOrNull() },
            keyLedger = { key, retryMs, status -> rejected += Triple(key, retryMs, status) },
        )
        val r = m.complete("sys", user, emptyList())
        assertEquals(listOf(Triple("sk-bad", null, 401)), rejected)
        assertEquals("Bearer sk-bad", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer sk-good", server.takeRequest().getHeader("Authorization"))
        assertEquals("hi", r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }

    @Test fun keyRejectionCallbackReportsRateLimitStatus() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("retry-after", "7"))
        server.enqueue(ok("""{"choices":[{"message":{"content":"hi"}}]}"""))
        val keys = ArrayDeque(listOf("sk-a", "sk-b"))
        val rejected = mutableListOf<Triple<String, Long?, Int>>()
        val m = OpenAiCompatModel(
            server.url("/v1").toString().trimEnd('/'), null, "m", caps(), OkHttpClient(),
            keySupplier = { keys.removeFirstOrNull() },
            keyLedger = { key, retryMs, status -> rejected += Triple(key, retryMs, status) },
        )
        m.complete("sys", user, emptyList())
        assertEquals(listOf(Triple("sk-a", 7_000L, 429)), rejected)
    }

    @Test fun parsesToolCalls() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"phone_tap","arguments":"{\"ref\":\"a1\"}"}}]}}],"usage":{"prompt_tokens":10,"completion_tokens":3,"prompt_tokens_details":{"cached_tokens":4}}}"""))
        val r = model().complete("sys", user, listOf(ToolSpec("phone_tap", "d", """{"type":"object"}""")))
        assertTrue(r.parts.contains(Part.ToolCall("c1", "phone_tap", """{"ref":"a1"}""")))
        assertEquals(StopReason.ToolUse, r.stopReason)
        assertEquals(Usage(10, 3, 4), r.usage)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer sk-x", req.getHeader("Authorization"))
        val j = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("system", j["messages"]!!.jsonArray[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("function", j["tools"]!!.jsonArray[0].jsonObject["type"]!!.jsonPrimitive.content)
    }

    /**
     * Compatible endpoints such as AgentScope Platform: non-streaming response acknowledges `finishReason: tool_calls`, but there is no `tool_calls` in the message,
     * All fields are camelCase. This response cannot be considered a "no call tool" (detection will be a model not a support tool), but a current re-issuance will be used instead
     * This point is recorded in this model. Subsequent requests will go directly to the streaming method, and no more non-streaming requests will be spent.
     */
    @Test fun nonStreamReplyClaimingToolCallsFallsBackToStreamingOnce() = runTest {
        fun toolStream() = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
            listOf(
                """{"choices":[{"index":0,"delta":{"role":"assistant","content":""}}]}""",
                """{"choices":[{"index":0,"delta":{"tool_calls":[{"id":"call_1","type":"function","index":0,"function":{"name":"ping","arguments":""}}]}}]}""",
                """{"choices":[{"index":0,"delta":{"tool_calls":[{"type":"function","index":0,"function":{"arguments":"{}"}}]}}]}""",
                """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}""",
                "[DONE]",
            ).joinToString("") { "data: $it\n\n" },
        )
        val m = model()
        val tools = listOf(ToolSpec("ping", "d", """{"type":"object"}"""))

        server.enqueue(ok("""{"id":"x","model":"m","choices":[{"index":0,"message":{"role":"assistant","content":"","stringContent":""},"finishReason":"tool_calls"}],"usage":{"promptTokens":290,"completionTokens":38,"totalTokens":328}}"""))
        server.enqueue(toolStream())
        val first = m.complete("sys", user, tools)
        assertTrue(first.parts.contains(Part.ToolCall("call_1", "ping", "{}")))
        assertEquals(StopReason.ToolUse, first.stopReason)
        assertEquals("false", body()["stream"]!!.jsonPrimitive.content)
        assertEquals("true", body()["stream"]!!.jsonPrimitive.content)

        // Second straight flow: only one request
        server.enqueue(toolStream())
        val second = m.complete("sys", user, tools)
        assertTrue(second.parts.contains(Part.ToolCall("call_1", "ping", "{}")))
        assertEquals("true", body()["stream"]!!.jsonPrimitive.content)
        assertEquals(3, server.requestCount)
    }

    /** camelCase's non-flowing reply: The text is in `stringContent`, usage, read as usual with a `promptTokens` type. */
    @Test fun camelCaseReplyFieldsAreRead() = runTest {
        server.enqueue(ok("""{choices:["message":"role": "content": "content": "content": "Hi": "finishReason": "stop"}, "usage": "promptTokens":12", "completionTokens":2":totalTokens":14}"""))
        val r = model().complete("sys", user, emptyList())
        assertEquals(listOf(Part.Text("Hello")), r.parts)
        assertEquals(StopReason.EndTurn, r.stopReason)
        assertEquals(Usage(12, 2), r.usage)
    }

    @Test fun omitsToolsAndAuthWhenEmpty() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"length","message":{"content":"x"}}]}"""))
        val r = model(key = null).complete("s", user, emptyList())
        assertEquals(StopReason.MaxTokens, r.stopReason)
        assertNull(r.usage)
        val req = server.takeRequest()
        assertNull(req.getHeader("Authorization"))
        assertFalse(req.body.readUtf8().contains("\"tools\""))
    }

    /**
     * Non-streaming requests specify `stream:false` and require a JSON; streaming requests require SSE. Omit `stream` when there are compatible endpoints (local, LAN
     * Self-built services type) returns to SSE, and only `data: …` is seen by client by JSON.
     */
    @Test fun nonStreamRequestAsksForJsonInsteadOfEvents() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model().complete("s", user, emptyList())
        val req = server.takeRequest()
        assertTrue(req.body.readUtf8().contains("\"stream\":false"))
        assertEquals("application/json", req.getHeader("Accept"))
    }

    /** When the server does not listen to `stream:false` and still returns to SSE: read according to the stream and then spell it, it should not become bad JSON. */
    @Test fun readsEventStreamReplyToANonStreamRequest() = runTest {
        val events = listOf(
            """{"choices":[{"delta":{"content":"Watch first"}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"phone_tap","arguments":"{\"ref\":\"a1\"}"}}]},"finish_reason":"tool_calls"}]}""",
            "[DONE]",
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(events.joinToString("") { "data: $it\n\n" }),
        )
        val r = model().complete("s", user, tools)
        assertEquals(listOf(Part.Text("Look first"), Part.ToolCall("c1", "phone_tap", """{"ref":"a1"}""")), r.parts)
        assertEquals(StopReason.ToolUse, r.stopReason)
    }

    /** Streaming request is too long: if it returns 400, it will be recognized as usual; if it returns 200, if a frame error is given in the event stream, it will be regarded as overlong, and other errors will be treated as usual. */
    @Test fun contextTooLongIsRecognizedWhenStreaming() = runTest {
        suspend fun streamError(resp: MockResponse): ModelError {
            server.enqueue(resp)
            return try { model().completeStreaming("s", user, emptyList()) {}; throw AssertionError("no error") } catch (e: ModelError) { e }
        }
        assertTrue(streamError(MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"request (25123 tokens) exceeds the available context size (16384 tokens), try increasing it","type":"exceed_context_size_error","n_prompt_tokens":25123,"n_ctx":16384}}""")) is ModelError.ContextTooLong)
        fun frame(message: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"error\":{\"object\":\"error\",\"message\":\"$message\",\"type\":\"BadRequestError\",\"param\":null,\"code\":400}}\n\ndata: [DONE]\n\n")
        assertTrue(streamError(frame("The input (25123 tokens) is longer than the model's context length (16384 tokens).")) is ModelError.ContextTooLong)
        assertTrue(streamError(frame("bad input")) is ModelError.BadResponse)
    }

    /** If the directory does not provide an output upper limit, max_tokens will not be sent; if it is given, it will be sent. When the server 400 calls max_tokens, it will be removed and resent, and then it will not be included again. */
    @Test fun maxTokensOnlyWhenKnownAndDroppedWhenRejected() = runTest {
        server.enqueue(ok("""{"choices":[{"message":{"content":"a"}}]}"""))
        model().complete("s", user, emptyList())
        assertFalse(body().containsKey("max_tokens"))

        val m = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "sk", "m", Capabilities(true, false, 128000, false, maxOutputTokens = 8192), OkHttpClient())
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"max_tokens is too large: 8192 > 4096"}}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":"a"}}]}"""))
        server.enqueue(ok("""{"choices":[{"message":{"content":"b"}}]}"""))
        m.complete("s", user, emptyList())
        m.complete("s", user, emptyList())
        assertEquals("8192", body()["max_tokens"]!!.jsonPrimitive.content)
        assertFalse(body().containsKey("max_tokens"))
        assertFalse(body().containsKey("max_tokens"))
    }

    /** Bad frames and empty streams in the stream are marked as in-stream errors (can be retried/changed model); non-streaming return packets with incorrect format are still deterministic errors. */
    @Test fun badFramesInStreamAreStreamFaults() = runTest {
        suspend fun err(body: String): Throwable? {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
            return runCatching { model().completeStreaming("s", user, emptyList()) {} }.exceptionOrNull()
        }
        for (e in listOf(err("data: {broken\n\n"), err("data: [DONE]\n\n"))) {
            assertTrue("$e", e is ModelError.BadResponse && ModelErrors.streamFault(e))
        }
        server.enqueue(ok("not json"))
        val plain = runCatching { model().complete("s", user, emptyList()) }.exceptionOrNull()
        assertTrue("$plain", plain is ModelError.BadResponse && !ModelErrors.transient(plain))
    }

    @Test fun streamingRateLimitAndOverloadErrorsAreClassified() = runTest {
        suspend fun streamError(type: String): ModelError {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"error\":{\"type\":\"$type\",\"message\":\"busy\"}}\n\ndata: [DONE]\n\n",
            ))
            return try {
                model().completeStreaming("s", user, emptyList()) {}
                throw AssertionError("expected ModelError")
            } catch (e: ModelError) { e }
        }

        assertTrue(streamError("rate_limit_error") is ModelError.RateLimited)
        val overloaded = streamError("overloaded_error") as ModelError.Server
        assertEquals(529, overloaded.status)
        assertTrue(overloaded.message.orEmpty().contains("busy"))
        // Occasional server_error on OpenAI compatible endpoint: press 5xx for retry and backup.
        val serverError = streamError("server_error") as ModelError.Server
        assertEquals(500, serverError.status)
        assertTrue(serverError.message.orEmpty().contains("busy"))
        assertTrue(ModelErrors.transient(serverError))
    }

    /** The entire reply has been received, but it has not been sent. `[DONE]`: Finish as usual, the stream should not be cut off early. */
    @Test fun eventStreamWithoutDoneStillFinishes() = runTest {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Good\"},\"finish_reason\":\"stop\"}]}\n\n"),
        )
        val r = model().complete("s", user, emptyList())
        assertEquals(listOf(Part.Text("Okay")), r.parts)
        assertEquals(StopReason.EndTurn, r.stopReason)
    }

    /** The gateway uses empty `data:` to keep alive: this kind of event has no content and is skipped. It should not be treated as bad JSON and interrupt the entire reply. */
    @Test fun emptyDataEventsAreSkipped() = runTest {
        val body = "data: {\"choices\":[{\"delta\":{\"content\":\"First\"}}]}\n\n" +
            "data:\n\n" + "data: \n\n" +
            "data: {\"choices\":[{\"delta\":{\"content\":\"Okay.\"},\"finish_reason\":\"stop\"}]}\n\n" +
            "data: [DONE]\n\n"
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
        val streamed = model().completeStreaming("s", user, emptyList()) {}
        assertEquals(listOf(Part.Text("- Okay")), streamed.parts)
        assertEquals(StopReason.EndTurn, streamed.stopReason)
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))
        val whole = model().complete("s", user, emptyList())
        assertEquals(listOf(Part.Text("- Okay")), whole.parts)
    }

    /** A stream made only of empty events still counts as an empty reply, not as a success. */
    @Test fun streamOfOnlyEmptyEventsIsStillAnEmptyReply() = runTest {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data:\n\ndata: \n\ndata: [DONE]\n\n"))
        val e = runCatching { model().completeStreaming("s", user, emptyList()) {} }.exceptionOrNull()
        assertTrue(e is ModelError.BadResponse)
    }

    /** For tools without parameters, some adapters treat `""`: as `{}` to prevent the caller from failing to parse JSON. */
    @Test fun blankToolCallArgumentsBecomeEmptyObject() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"get_time","arguments":""}}]}}]}"""))
        val r = model().complete("s", user, tools)
        assertEquals(Part.ToolCall("c1", "get_time", "{}"), r.parts.filterIsInstance<Part.ToolCall>().single())
    }

    @Test fun readsReasoningContent() = runTest {
        server.enqueue(ok(""""choices": ["finish_reason": "stop"]"""))
        val r = model().complete("s", user, emptyList())
        assertEquals("Think about it", r.parts.filterIsInstance<Part.Thinking>().single().text)
        assertTrue(r.parts.contains(Part.Text("ok")))
        assertEquals(StopReason.EndTurn, r.stopReason)
    }

    private val withImage = listOf(Message(Role.User, listOf(Part.Text("look"), Part.Image("QUJD")), Author.UltronPro))

    @Test fun sendsImagesOnlyWhenVision() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model(vision = false).complete("s", withImage, emptyList())
        val off = server.takeRequest().body.readUtf8()
        assertFalse(off.contains("image_url"))
        assertTrue(off.contains("[screenshot omitted: the current model cannot see images]"))

        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model(vision = true).complete("s", withImage, emptyList())
        assertTrue(server.takeRequest().body.readUtf8().contains("data:image/png;base64,QUJD"))
    }

    @Test fun sendsJpegMime() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        val jpeg = listOf(Message(Role.User, listOf(Part.Image("QUJD", mime = "image/jpeg")), Author.UltronPro))
        model(vision = true).complete("s", jpeg, emptyList())
        assertTrue(server.takeRequest().body.readUtf8().contains("data:image/jpeg;base64,QUJD"))
    }

    private suspend fun errorFor(resp: MockResponse): ModelError {
        server.enqueue(resp)
        return try { model().complete("s", user, emptyList()); throw AssertionError("no error") } catch (e: ModelError) { e }
    }

    @Test fun mapsErrors() = runTest {
        assertTrue(errorFor(MockResponse().setResponseCode(401)) is ModelError.Auth)
        assertTrue(errorFor(MockResponse().setResponseCode(402)) is ModelError.QuotaExceeded)
        assertTrue(errorFor(MockResponse().setResponseCode(403).setBody("""{"error":{"code":"insufficient_quota"}}""")) is ModelError.QuotaExceeded)
        val rl = errorFor(MockResponse().setResponseCode(429).setHeader("retry-after", "2")) as ModelError.RateLimited
        assertEquals(2000L, rl.retryAfterMs)
        val rlBody = errorFor(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached. Please try again in 15s."}}""")) as ModelError.RateLimited
        assertEquals(15000L, rlBody.retryAfterMs)
        assertTrue(errorFor(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Rate limit reached, limit: 60"}}""")) is ModelError.RateLimited)
        // This model is zero (OpenAI compatible access back array): Change the model
        val zero = errorFor(MockResponse().setResponseCode(429).setBody("""[{"error":{"code":429,"message":"Quota exceeded for metric: free_tier_requests, limit: 0","status":"RESOURCE_EXHAUSTED"}}]"""))
        assertTrue(zero is ModelError.ModelNotAvailable)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("context_length_exceeded")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("exceeds the maximum context")) is ModelError.ContextTooLong)
        // The service running this machine says beyond the context (the second sentence is a request that it cannot cut): the size, length of the context, not context_length
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"request (25123 tokens) exceeds the available context size (16384 tokens), try increasing it","type":"exceed_context_size_error","n_prompt_tokens":25123,"n_ctx":16384}}""")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"input (25123 tokens) is larger than the max context size (16384 tokens). skipping","type":"exceed_context_size_error","n_prompt_tokens":25123,"n_ctx":16384}}""")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"object":"error","message":"The input (25123 tokens) is longer than the model's context length (16384 tokens).","type":"BadRequestError","param":null,"code":400}""")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Your input exceeds the context window of this model. Please adjust your input and try again."}}""")) is ModelError.ContextTooLong)
        // The request with the diagram was extended to a picture at the service end
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"The decoder prompt (length 25123) is longer than the maximum model length of 16384. Make sure that `max_model_len` is no smaller than the number of text tokens plus multimodal tokens. For image inputs, the number of image tokens depends on the number of images, and possibly their aspect ratios as well.","type":"BadRequestError","param":null,"code":400}}""")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":"Trying to keep the first 15857 tokens when context the overflows. However, the model is loaded with context length of only 4096 tokens, which is not enough. Try to load the model with a larger context length, or provide a shorter input. Error Data: n/a, Additional Data: n/a"}""")) is ModelError.ContextTooLong)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":"The number of tokens to keep from the initial prompt is greater than the context length. Try to load the model with a larger context length, or provide a shorter input. Error Data: n/a, Additional Data: n/a"}""")) is ModelError.ContextTooLong)
        // context, but not too long: the same as usual; the error in reporting does not count as "context window" in the request
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid value for 'context': expected a string"}}""")) is ModelError.Server)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid type for 'messages[1].content': expected a string","input":"how big is your context window?"}}""")) is ModelError.Server)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Invalid 'tools[3].function.name': string too long. Expected a string with maximum length 64, but got a string with length 67 instead."}}""")) is ModelError.Server)
        assertEquals("m", (errorFor(MockResponse().setResponseCode(404)) as ModelError.ModelNotFound).model)
        // The 404 that was returned from the gateway is not necessarily the wrong model name: take it with you the originals from the JSON; HTML page is not the same
        val gateway = errorFor(MockResponse().setResponseCode(404).setBody("""{"error":{"type":"not_found_error","message":"none of group/rpa's models is ready"}}""")) as ModelError.ModelNotFound
        assertEquals("none of group/rpa's models is ready", gateway.detail)
        assertEquals("", (errorFor(MockResponse().setResponseCode(404).setBody("<html><body>404 Not Found</body></html>")) as ModelError.ModelNotFound).detail)
        assertEquals(503, (errorFor(MockResponse().setResponseCode(503)) as ModelError.Server).status)
        // This account did not open this model: not a Key or a request question
        val na = errorFor(MockResponse().setResponseCode(400).setBody("""{"code":"InvalidParameter","message":"The product is not activated."}""")) as ModelError.ModelNotAvailable
        assertEquals("m", na.model)
        assertEquals("The product is not activated.", na.detail)
        assertTrue(errorFor(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"not authorized to access this model"}}""")) is ModelError.ModelNotAvailable)
        assertTrue(errorFor(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"m does not support tools"}}""")) is ModelError.ToolsUnsupported)
        assertTrue(errorFor(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) is ModelError.Network)
    }

    @Test fun badResponses() = runTest {
        assertTrue(errorFor(ok("not json")) is ModelError.BadResponse)
        assertTrue(errorFor(ok("""{"choices":[]}""")) is ModelError.BadResponse)
        assertTrue(errorFor(ok("""{"foo":1}""")) is ModelError.BadResponse)
    }

    @Test fun toolResultRoundTrip() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        val hist = listOf(
            Message(Role.User, listOf(Part.Text("go")), Author.UltronPro),
            Message(Role.Assistant, listOf(Part.Thinking("secret"), Part.ToolCall("c1", "phone_tap", """{"ref":"a1"}""")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c1", "done", false)), Author.UltronPro),
        )
        model().complete("s", hist, emptyList())
        val raw = server.takeRequest().body.readUtf8()
        assertFalse(raw.contains("secret"))
        val msgs: JsonArray = Json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
        val asst = msgs[2].jsonObject
        assertEquals("assistant", asst["role"]!!.jsonPrimitive.content)
        assertEquals("c1", asst["tool_calls"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("""{"ref":"a1"}""", asst["tool_calls"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content)
        val tool = msgs[3].jsonObject
        assertEquals("tool", tool["role"]!!.jsonPrimitive.content)
        assertEquals("c1", tool["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("done", tool["content"]!!.jsonPrimitive.content)
    }

    private val tools = listOf(ToolSpec("phone_tap", "d", """{"type":"object"}"""))
    private val endpoint get() = server.url("/v1/chat/completions").toString()
    private fun texts(parts: List<Part>) = parts.map { if (it is Part.Thinking) it.text else it }

    /** Reasoning_content: requests with tools received from any address are returned to the same field as they are; thinking from elsewhere will not be sent; requests without tools will not be sent back. */
    @Test fun reasoningContentReceivedHereIsReplayedWithTools() = runTest {
        val m = model()
        server.enqueue(ok("""{choices:["finish_reason": "tool_calls", "message": {content": null, "reasoning_content": "See the entrance" , "tool_calls":["id": "c1", "type": "function", "function": }name:": "phone_tap", "arguments": }}"""))
        val first = m.complete("s", user, tools)
        assertEquals(listOf<Any>("Look for the entrance", Part.ToolCall("c1", "phone_tap", "{}")), texts(first.parts))
        server.takeRequest()

        val history = user + listOf(
            Message(Role.Assistant, first.parts, Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c1", "done", false)), Author.UltronPro),
            // Not from unknown origin (other adapter, old version saved)
            Message(Role.Assistant, listOf(Part.Thinking("I've been thinking about it"), Part.Text("Opened")), Author.UltronPro),
            Message(Role.User, listOf(Part.Text("Take another look")), Author.User),
        )
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        m.complete("s", history, tools)
        val messages = body()["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals("Look for the entrance", messages[2]["reasoning_content"]!!.jsonPrimitive.content)
        assertFalse("reasoning" in messages[2])
        assertEquals(JsonNull, messages[2]["content"])
        assertEquals("c1", messages[2]["tool_calls"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertFalse("reasoning_content" in messages[4])

        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        m.complete("s", history, emptyList())
        assertFalse("reasoning_content" in body()["messages"]!!.jsonArray[2].jsonObject)
    }

    /** Think what was received in the `reasoning` field and put back `reasoning` (without changing it to reasoning_content). */
    @Test fun reasoningFieldIsReplayedUnderItsOwnName() = runTest {
        val m = model()
        server.enqueue(ok("""{choices:["finish_reason":"tool_calls" , "message":"content":"Think", "tool_calls":[("id":"c1"), "type": "function", "function":"name":"phone_tap", "arguments":"} }}"""))
        val first = m.complete("s", user, tools)
        assertEquals("Think about it", (first.parts.first() as Part.Thinking).text)
        server.takeRequest()
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        m.complete("s", user + Message(Role.Assistant, first.parts, Author.UltronPro) +
            Message(Role.Tool, listOf(Part.ToolResult("c1", "done", false)), Author.UltronPro), tools)
        val assistant = body()["messages"]!!.jsonArray[2].jsonObject
        assertEquals("Think about it", assistant["reasoning"]!!.jsonPrimitive.content)
        assertFalse("reasoning_content" in assistant)
    }

    /** Thoughts received at another address (changed service provider) are not sent to this one: it may not recognize this field. */
    @Test fun reasoningReceivedFromAnotherEndpointIsNotSent() = runTest {
        val elsewhere = Part.Thinking("That way", ReasoningVia.ReasoningContent.tag("https://other.example/v1/chat/completions"))
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model().complete("s", user + Message(Role.Assistant, listOf(elsewhere, Part.Text("next")), Author.UltronPro), tools)
        val assistant = body()["messages"]!!.jsonArray[2].jsonObject
        assertFalse("reasoning_content" in assistant)
        assertFalse("reasoning" in assistant)
        // It's on the same address
        val here = Part.Thinking("This way", ReasoningVia.ReasoningContent.tag(endpoint))
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model().complete("s", user + Message(Role.Assistant, listOf(here, Part.Text("next")), Author.UltronPro), tools)
        assertEquals("This way", body()["messages"]!!.jsonArray[2].jsonObject["reasoning_content"]!!.jsonPrimitive.content)
    }

    /** The model list indicates the thinking field, and the thinking of unknown origin (history saved in the old version) is also returned according to it. */
    @Test fun modelsListedWithReasoningContentFieldReplayItWithTools() = runTest {
        val m = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "kimi-k3", caps(), OkHttpClient(), "reasoning_content")
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        val history = user + Message(Role.Assistant, listOf(Part.Thinking("Let's see"), Part.Text("next")), Author.UltronPro)
        m.complete("s", history, tools)
        assertEquals("Let's see", body()["messages"]!!.jsonArray[2].jsonObject["reasoning_content"]!!.jsonPrimitive.content)
    }

    /** `content` is a block array: the text block is the answer, and the thinking block is the thinking; during playback, the entire text is put back into blocks, with the thinking block in front. */
    @Test fun chunkedContentIsParsedAndReplayedAsChunks() = runTest {
        val m = model()
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":[{"type":"thinking","thinking":[{"type":"text","text":"Let's see."},{"type":"text","text":"Think again."}]},{"type":"text","text":"Answer"}]}}]}"""))
        val first = m.complete("s", user, tools)
        assertEquals(listOf<Any>("Think about it", Part.Text("Answer")), texts(first.parts))
        server.takeRequest()
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        m.complete("s", user + Message(Role.Assistant, first.parts, Author.UltronPro) + Message(Role.User, listOf(Part.Text("Catch")), Author.User), tools)
        val content = body()["messages"]!!.jsonArray[2].jsonObject["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals("thinking", content[0]["type"]!!.jsonPrimitive.content)
        assertEquals("Think about it", content[0]["thinking"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("text", content[1]["type"]!!.jsonPrimitive.content)
        assertEquals("Answer", content[1]["text"]!!.jsonPrimitive.content)
    }

    @Test fun readsPromptCacheHitTokens() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":900,"completion_tokens":10,"prompt_cache_hit_tokens":640,"prompt_cache_miss_tokens":260}}"""))
        assertEquals(Usage(900, 10, 640), model().complete("sys", user, emptyList()).usage)
        // + Sum of missed hits when prompt_tokens is missing
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"completion_tokens":10,"prompt_cache_hit_tokens":640,"prompt_cache_miss_tokens":260}}"""))
        assertEquals(Usage(900, 10, 640), model().complete("sys", user, emptyList()).usage)
    }

    @Test fun readsCachedTokensDetails() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":500,"completion_tokens":7,"prompt_tokens_details":{"cached_tokens":128}}}"""))
        assertEquals(Usage(500, 7, 128), model().complete("sys", user, emptyList()).usage)
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":500,"completion_tokens":7}}"""))
        assertEquals(Usage(500, 7, 0), model().complete("sys", user, emptyList()).usage)
    }

    @Test fun readsReasoningTokensDetails() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":500,"completion_tokens":70,"completion_tokens_details":{"reasoning_tokens":64}}}"""))
        assertEquals(Usage(500, 70, 0, reasoningTokens = 64), model().complete("sys", user, emptyList()).usage)
        // More than output
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":500,"completion_tokens":7,"completion_tokens_details":{"reasoning_tokens":64}}}"""))
        assertEquals(Usage(500, 7, 0, reasoningTokens = 7), model().complete("sys", user, emptyList()).usage)
    }

    @Test fun cachedTakesLargerFieldClampedToInput() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":900,"completion_tokens":1,"prompt_tokens_details":{"cached_tokens":100},"prompt_cache_hit_tokens":640}}"""))
        assertEquals(Usage(900, 1, 640), model().complete("sys", user, emptyList()).usage)
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"hi"}}],"usage":{"prompt_tokens":900,"completion_tokens":1,"prompt_tokens_details":{"cached_tokens":1000}}}"""))
        assertEquals(Usage(900, 1, 900), model().complete("sys", user, emptyList()).usage)
    }

    // Visible cache: System hint and last message with cache_control; previous message as it is, both requests start with the same word by word
    @Test fun explicitCachingMarksSystemAndLastMessage() = runTest {
        val m = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
            Capabilities(true, true, 32000, false, promptCaching = PromptCaching.Explicit), OkHttpClient())
        val history = listOf(
            Message(Role.User, listOf(Part.Text("Tasks")), Author.UltronPro),
            Message(Role.Assistant, listOf(Part.ToolCall("c1", "phone_observe", "{}")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c1", "Screen", false)), Author.UltronPro),
        )
        val reply = """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}],"usage":{"prompt_tokens":3000,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":2048,"cache_creation_input_tokens":900}}}"""
        server.enqueue(ok(reply)); server.enqueue(ok(reply))
        val r = m.complete("SYS", history, emptyList())
        assertEquals(Usage(3000, 5, 2048), r.usage)
        val first = body()["messages"]!!.jsonArray.map { it.jsonObject }
        fun marks(msgs: List<kotlinx.serialization.json.JsonObject>) = msgs.mapIndexedNotNull { i, msg ->
            (msg["content"] as? JsonArray)?.takeIf { c -> c.any { "cache_control" in it.jsonObject } }?.let { i }
        }
        assertEquals(listOf(0, 3), marks(first))
        assertEquals("ephemeral", first[0]["content"]!!.jsonArray.last().jsonObject["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("Screen", first[3]["content"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("tool", first[3]["role"]!!.jsonPrimitive.content)

        // Next step: One more round; the mark is moved to the new last one, and the previous one is restored to its original state (the server finds the beginning according to the content, the mark itself is not counted)
        m.complete("SYS", history + Message(Role.Assistant, listOf(Part.ToolCall("c2", "phone_tap", "{}")), Author.UltronPro) +
            Message(Role.Tool, listOf(Part.ToolResult("c2", "I'm lighting", false)), Author.UltronPro), emptyList())
        val second = body()["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf(0, 5), marks(second))
        assertEquals(first.subList(1, 3), second.subList(1, 3))
    }

    // Ask for word-to-word change when no uncached message (locking the request shape before uncached) and read the visible and hidden caches
    @Test fun requestShapeWithoutUncachedIsUnchanged() = runTest {
        val history = listOf(
            Message(Role.User, listOf(Part.Text("goal")), Author.User),
            Message(Role.Assistant, listOf(Part.Text("ok"), Part.ToolCall("t1", "a", "{}")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("t1", "r1", false)), Author.UltronPro),
            Message(Role.User, listOf(Part.Text("state 1")), Author.UltronPro),
            Message(Role.Assistant, listOf(Part.Text("done")), Author.UltronPro),
        )
        val tools = listOf(ToolSpec("a", "d", """{"type":"object"}"""), ToolSpec("b", "d", """{"type":"object"}"""))
        val explicit = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
            Capabilities(true, true, 32000, false, promptCaching = PromptCaching.Explicit), OkHttpClient())
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        explicit.complete("SYS", history, tools)
        val rawExplicit = server.takeRequest().body.readUtf8()
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model().complete("SYS", history, tools)
        val rawImplicit = server.takeRequest().body.readUtf8()
        assertEquals(GOLDEN_OPENAI_EXPLICIT, rawExplicit)
        assertEquals(GOLDEN_OPENAI_IMPLICIT, rawImplicit)
    }

    // End of uncached message without moving tag: mark on the last marked message in front of it, uncached, which is sent as it is
    @Test fun explicitCachingSkipsTrailingUncachedMessages() = runTest {
        val m = OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "k", "m",
            Capabilities(true, true, 32000, false, promptCaching = PromptCaching.Explicit), OkHttpClient())
        val history = listOf(
            Message(Role.User, listOf(Part.Text("Tasks")), Author.User),
            Message(Role.Assistant, listOf(Part.ToolCall("c1", "a", "{}")), Author.UltronPro),
            Message(Role.Tool, listOf(Part.ToolResult("c1", "Screen", false)), Author.UltronPro),
        )
        val notes = listOf(
            Message(Role.User, listOf(Part.Text("board v1")), Author.UltronPro, uncached = true),
            Message(Role.User, listOf(Part.Text("memory")), Author.UltronPro, uncached = true),
        )
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        m.complete("SYS", history + notes, emptyList())
        val sent = body()["messages"]!!.jsonArray.map { it.jsonObject }
        val marks = sent.mapIndexedNotNull { i, msg ->
            (msg["content"] as? JsonArray)?.takeIf { c -> c.any { "cache_control" in it.jsonObject } }?.let { i }
        }
        assertEquals(listOf(0, 3), marks)
        assertEquals("tool", sent[3]["role"]!!.jsonPrimitive.content)
        assertEquals(listOf("board v1", "memory"), sent.drop(4).map { it["content"]!!.jsonPrimitive.content })
    }

    @Test fun implicitCachingSendsNoMarks() = runTest {
        server.enqueue(ok("""{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""))
        model().complete("SYS", user, emptyList())
        assertFalse(body().toString().contains("cache_control"))
    }

    @Test fun sendsReasoningEffortOnlyWhenChosen() = runTest {
        val reply = """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}"""
        server.enqueue(ok(reply))
        OpenAiCompatModel(server.url("/v1").toString().trimEnd('/'), "sk-x", "m", caps(), OkHttpClient(), reasoningEffort = "high")
            .complete("s", user, emptyList())
        assertEquals("high", body()["reasoning_effort"]!!.jsonPrimitive.content)

        server.enqueue(ok(reply))
        model().complete("s", user, emptyList())
        assertFalse(body().containsKey("reasoning_effort"))
    }

    // After the break: Half-stop is a text-only assistant message without calling and thinking fields; the two next user messages are sent as they are sent
    @Test fun interruptedReplyIsAPlainAssistantMessageBeforeTheSteer() = runTest {
        server.enqueue(ok(""""choices": ["finish_reason": "stop", "message": "content": "Good"}"""))
        model().complete("s", InterruptedHistory.messages, emptyList())
        val msgs = body()["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "user", "user"), msgs.map { it["role"]!!.jsonPrimitive.content })
        assertEquals(setOf("role", "content"), msgs[2].keys)
        assertEquals(InterruptedHistory.PARTIAL, msgs[2]["content"]!!.jsonPrimitive.content)
        assertEquals(InterruptedHistory.STEER, msgs[3]["content"]!!.jsonPrimitive.content)
        assertEquals(InterruptedHistory.RUNTIME, msgs[4]["content"]!!.jsonPrimitive.content)
    }

    private companion object {
        const val GOLDEN_OPENAI_EXPLICIT =
            """{"model":"m","messages":[{"role":"system","content":[{"type":"text","text":"SYS","cache_control":{"type":"ephemeral"}}]},{"role":"user","content":"goal"},{"role":"assistant","content":"ok","tool_calls":[{"id":"t1","type":"function","function":{"name":"a","arguments":"{}"}}]},{"role":"tool","tool_call_id":"t1","content":"r1"},{"role":"user","content":[{"type":"text","text":"state 1","cache_control":{"type":"ephemeral"}}]},{"role":"assistant","content":"done"}],"tools":[{"type":"function","function":{"name":"a","description":"d","parameters":{"type":"object"}}},{"type":"function","function":{"name":"b","description":"d","parameters":{"type":"object"}}}],"stream":false}"""
        const val GOLDEN_OPENAI_IMPLICIT =
            """{"model":"m","messages":[{"role":"system","content":"SYS"},{"role":"user","content":"goal"},{"role":"assistant","content":"ok","tool_calls":[{"id":"t1","type":"function","function":{"name":"a","arguments":"{}"}}]},{"role":"tool","tool_call_id":"t1","content":"r1"},{"role":"user","content":"state 1"},{"role":"assistant","content":"done"}],"tools":[{"type":"function","function":{"name":"a","description":"d","parameters":{"type":"object"}}},{"type":"function","function":{"name":"b","description":"d","parameters":{"type":"object"}}}],"stream":false}"""
    }
}
