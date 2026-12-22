package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.ImageCapabilities
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.decision.DecisionConfig
import com.wangzan101.ultronpro.core.model.decision.DecisionProtocol
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/**
 * When the service provider stores multiple Keys (concatenated with commas/line breaks), each path that borrows its key will only issue one key in the pool.
 * Never put the entire string into the request header as a handful; the rejected handful will be recorded and replaced with the next request next time.
 */
class KeyPoolSingleKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    /** A shortest RIFF/WAVE (44-byte header + 4-byte sample), the reading adapter recognizes the audio according to the file header. */
    private val WAV = buildString {
        append("RIFF")
        append(0x2C.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append("WAVEfmt ")
        append(0x10.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x01.toChar()); append(0x00.toChar())
        append(0xC0.toChar()); append(0x5D.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x80.toChar()); append(0xBB.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x02.toChar()); append(0x00.toChar()); append(0x10.toChar()); append(0x00.toChar())
        append("data")
        append(0x04.toChar()); append(0x00.toChar()); append(0x00.toChar()); append(0x00.toChar())
        append(0x01.toChar()); append(0x00.toChar()); append(0x02.toChar()); append(0x00.toChar())
    }.toByteArray(Charsets.ISO_8859_1)
    private val none = com.wangzan101.ultronpro.core.model.Capabilities(
        toolCalls = false, vision = false, contextTokens = 64_000, reasoning = false,
    )

    /** An independent directory for each use case: ProviderStore will write the service provider and purpose into the file, and the shared directory will allow the selection of the previous use case to leak to the next. */
    private fun store() = ProviderStore(tmp.newFolder(), AesGcmKeyCipher { aes }, userAgent = "ULTRON-PRO/1.2.3")

    private fun connected(
        s: ProviderStore, name: String, kind: ProviderConfig.Kind, baseUrl: String, keys: String,
        models: List<ListedModel> = emptyList(),
    ): Provider {
        val p = s.connect(name, kind, baseUrl, keys, models)
        KeyPoolManager.shared.reset(p.id)
        return p
    }

    /** The key retrieved before each request: it can only be one in the pool, not the entire string connected. */
    @Test fun keyRotationHandsOutOnePooledKeyAtATime() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k1, k2\nk3")
        val pool = s.keyRotation(p.id)!!

        val handed = (1..6).map { pool.nextKey() }
        assertEquals(setOf("k1", "k2", "k3"), handed.toSet())
        assertFalse(handed.any { ',' in it!! || '\n' in it })

        // The rejected key is in the pool. It won't be the next one
        pool.keyLedger.rejected("k1", null, 401)
        pool.keyLedger.rejected("k2", 60_000L, 429)
        assertEquals("k3", pool.nextKey())
        assertEquals(setOf("k3"), (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet())
    }

    @Test fun keyRotationIsNullWithoutAStoredKey() {
        val s = store()
        val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "")
        assertNull(s.keyRotation(p.id))
    }

    /** The model created by picture and reading aloud actually sends a request: only a handful from the pool is put in the request header, not the whole string connected by commas. */
    @Test fun providerBackedModelsNeverPutTheJoinedKeyListOnTheWire() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val p = connected(s, "P", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString().trimEnd('/'), "k1, k2")
            val png = java.util.Base64.getEncoder().encodeToString(java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
            ))

            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            s.imageModel(ImageChoice(p.id, "image-model", ImageProtocol.OpenAiImages), ImageCapabilities(true))!!
                .generate(com.wangzan101.ultronpro.core.model.ImageRequest("a cat"))
            val imageKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(imageKey, imageKey in listOf("Bearer k1", "Bearer k2"))

            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(WAV)))
            s.ttsModel(VoiceChoice(p.id, "tts-1", TtsProtocol.OpenAiSpeech), TtsCapabilities(voices = setOf("alloy")))!!
                .synthesize(com.wangzan101.ultronpro.core.model.TtsRequest("hi", "alloy"))
            val ttsKey = server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            assertTrue(ttsKey, ttsKey in listOf("Bearer k1", "Bearer k2"))
        } finally { server.shutdown() }
    }

    /** Only one key is used for quota query, column model, trial call, and decision model borrowing. */
    @Test fun singleKeySitesNeverReturnTheJoinedKeyList() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        assertEquals("AIza-1", s.geminiDeveloperApiKey())
        val revision = s.providerKeyRevisions.value.getValue(p.id)
        assertEquals("AIza-1", s.allowanceKey(s.provider(p.id)!!, revision))
        assertEquals(listOf("AIza-1", "AIza-2"), s.providerKeys(p.id))
    }

    /** Only the one in the pool is placed in the request header of the search grounding, and the rejected one is recorded and replaced with the next one. */
    @Test fun groundingSearchSendsOneKeyAndRotatesOnRejection() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = store()
            val base = server.url("/").toString().trimEnd('/')
            val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, base, "gk1,gk2", listOf(ListedModel("gemini-2.5-flash")))
            assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"text":"Sunny."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/wx","title":"Tokyo"}}]}}]}""",
            ))

            val search = s.googleGroundingSearch()
            assertNotNull("Searching the site didn't work out", search)
            val result = search!!.search("tokyo weather", 3)

            assertTrue("Expecting success, actual $result", result is com.wangzan101.ultronpro.core.search.WebSearchResult.Success)
            //Which one to get first depends on the polling in the pool. The order is not fixed in this use case: what is needed is that each of the two requests uses a different one in the pool, not the entire string.
            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertTrue("The whole line of requests is connected: $sent", sent.all { it == "gk1" || it == "gk2" })
            assertEquals("Two requests were made with the same one: $sent", 2, sent.distinct().size)
            // 429 is the current limit: the rejected one goes into cooling, and there is only one other one left in the pool.
            assertEquals(1, (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet().size)
        } finally { server.shutdown() }
    }

    /** When the decision-making model does not fill in the Key itself, it borrows the key pool of the Gemini service provider: each time a key is taken, the entire string will not be sent out. */
    @Test fun decisionModelBorrowsOneKeyFromTheGeminiPool() {
        val s = store()
        val p = connected(s, "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1,AIza-2", listOf(ListedModel("gemini-2.5-flash")))
        assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))

        val pool = s.geminiDeveloperKeyRotation()!!
        assertEquals(setOf("AIza-1", "AIza-2"), (1..4).map { pool.nextKey() }.toSet())
    }

    /** The Key filled in by the decision-making model itself may also be several handfuls connected by commas: only one is issued at a time, and the rejected one is recorded and replaced with the next one. */
    @Test fun decisionModelSendsOneExplicitKeyAndRotatesOnRejection() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            val s = DecisionSettings(tmp.newFolder(), AesGcmKeyCipher { aes })
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
                protocol = DecisionProtocol.Google,
            )
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"model":"gemini-decision-1","answers":{"choice":{"type":"choice","choice":"a","probabilities":{"a":0.9,"b":0.1}}}}""",
            ))

            s.testModel(cfg, "AIza-e1,AIza-e2").choose(JsonPrimitive("hi"), "Pick", mapOf("a" to "A", "b" to "B"), null)

            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertTrue("The whole line of requests is connected: $sent", sent.all { it == "AIza-e1" || it == "AIza-e2" })
            assertEquals("Two requests were made with the same one: $sent", 2, sent.distinct().size)
        } finally { server.shutdown() }
    }
}
