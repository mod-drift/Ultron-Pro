package com.wangzan101.ultronpro.ui

import com.wangzan101.ultronpro.core.model.decision.DecisionChoice
import com.wangzan101.ultronpro.core.model.decision.DecisionConfig
import com.wangzan101.ultronpro.core.model.decision.DecisionModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import com.wangzan101.ultronpro.settings.AesGcmKeyCipher
import com.wangzan101.ultronpro.settings.DecisionSettings
import com.wangzan101.ultronpro.settings.ProviderKeyRotation
import com.wangzan101.ultronpro.settings.ui.JevKeyInput
import com.wangzan101.ultronpro.settings.ui.JevPreset
import com.wangzan101.ultronpro.settings.ui.testDecisionConnection

class JevSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun connectionProbeOnlySendsTheFixedSyntheticInputAndChecksItsAnswer() = runTest {
        var called = false
        val model = DecisionModel { state, instructions, options, applicability ->
            called = true
            assertEquals(JsonPrimitive("Hello!"), state)
            assertEquals("Classify this synthetic test message.", instructions)
            assertEquals(mapOf("greeting" to "A greeting", "other" to "Anything else"), options)
            assertNull(applicability)
            DecisionChoice("greeting", 0.9)
        }
        assertTrue(testDecisionConnection(model))
        assertTrue(called)
        assertFalse(testDecisionConnection(DecisionModel { _, _, _, _ -> DecisionChoice("other", 0.9) }))
    }

    @Test fun presetsKeepExactProviderModelIdentifiersAndRecognizeCustomConfiguration() {
        assertEquals(JevPreset.Google, JevPreset.entries.first())
        assertEquals(JevPreset.Google, JevPreset.of(DecisionConfig()))
        assertEquals(JevPreset.TypeSafe, JevPreset.of(DecisionConfig(endpoint = DecisionConfig.TYPE_SAFE_ENDPOINT,
            model = DecisionConfig.TYPE_SAFE_MODEL)))
        assertEquals(JevPreset.OpenRouter, JevPreset.of(DecisionConfig(endpoint = DecisionConfig.OPEN_ROUTER_ENDPOINT,
            model = DecisionConfig.OPEN_ROUTER_MODEL)))
        // Two fields match, →, new preset for impact
        assertEquals(JevPreset.AliyunTokenPlan, JevPreset.of(DecisionConfig(
            endpoint = DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT,
            model = DecisionConfig.ALIYUN_TOKEN_PLAN_MODEL)))
        // Switch peer only (model still default Google model) Back Custom
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(
            endpoint = DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT)))
        // Switching to the model (the end is still the default Google endpoint)
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(
            model = DecisionConfig.ALIYUN_TOKEN_PLAN_MODEL)))
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(endpoint = "https://example.com/v1/systemone")))
        assertEquals(JevPreset.Custom, JevPreset.of(DecisionConfig(model = "custom-model")))
    }

    @Test fun aliyunTokenPlanSitsBeforeCustomAndHasValidEndpoint() {
        assertEquals(
            listOf(JevPreset.Google, JevPreset.TypeSafe, JevPreset.OpenRouter, JevPreset.AliyunTokenPlan, JevPreset.Custom),
            JevPreset.entries,
        )
        assertTrue(DecisionConfig.isValidEndpoint(DecisionConfig.ALIYUN_TOKEN_PLAN_ENDPOINT))
    }

    /**
     * Google does not save explicit Key by default: the key displayed in the box is the Key borrowed from the Gemini service provider, but when you click Save/Test, the empty string is handed over.
     * This is the "empty-notice Key+ rotated by key pool" when running; the user changes the input box to a visible Key.
     */
    @Test fun borrowedGeminiKeyIsShownButOnlyAnExplicitKeyIsSubmitted() {
        // storedGeminiApiKey gives the one stored by the service provider (the same one currently withdrawn from the service provider pool)
        val s = DecisionSettings(tmp.root, AesGcmKeyCipher { aes }) { " AIza-1 " }
        val start = JevKeyInput.atStart(s)
        assertTrue(start.borrowed)
        assertEquals("AIza-1", start.text)
        assertEquals("", start.explicit)

        // Both canTest /2KT allowed under a loan (empty-spectrum Key by service provider Key)
        val google = DecisionConfig(enabled = true)
        assertTrue(s.canTest(google, start.explicit))
        assertTrue(s.canSave(google, start.explicit))

        // User hand-filling is converted to a visible Key
        val typed = start.typed("AIza-explicit")
        assertFalse(typed.borrowed)
        assertEquals("AIza-explicit", typed.explicit)

        // Cut it and then cut it back. Google: emptied and re-loaned
        assertEquals("", start.endpointChanged().explicit)
        val back = JevKeyInput.onGooglePreset(start.endpointChanged(), "AIza-1", endpointChanged = true)
        assertTrue(back.borrowed)
        assertEquals("AIza-1", back.text)

        // Clear another preset
        val other = JevKeyInput.onOtherPreset(start, endpointChanged = true)
        assertEquals("", other.text)
        assertFalse(other.borrowed)

        // After saving: Empty visible Google presets stored still borrowed
        assertTrue(JevKeyInput.afterSave("", savedIsGoogle = true, storedGemini = "AIza-1").borrowed)
        assertFalse(JevKeyInput.afterSave("AIza-explicit", savedIsGoogle = true, storedGemini = "x").borrowed)
    }

    /**
     * Clicking save in the borrowed state saves an empty explicit Key: it can still be rotated from multiple keys of the service provider after reloading.
     * The built model will be taken one handful at a time from the pool, and the connected whole string will not be regarded as one handful.
     */
    @Test fun borrowedGeminiSaveRoundTripsToARotatingKeyPool() = runBlocking {
        MockWebServer().use { server ->
            val s = DecisionSettings(
                tmp.root, AesGcmKeyCipher { aes },
                geminiKeyProvider = { "AIza-1" },
            )
            val start = JevKeyInput.atStart(s)
            val cfg = DecisionConfig(
                enabled = true,
                endpoint = server.url("/v1beta/decisions").toString(),
                model = DecisionConfig.GOOGLE_MODEL,
            )
            assertTrue(JevKeyInput.atStart(s).borrowed)

            // Open tab with space Key
            s.save(cfg, start.explicit)
            assertEquals("", s.apiKey())
            assertTrue(s.canSave(cfg.copy(enabled = false), ""))

            // Rotation by pool at running: two requests for a different one in each pool
            val keys = ArrayDeque(listOf("AIza-1", "AIza-2"))
            val rotation = ProviderKeyRotation(nextKey = { keys.removeFirstOrNull() }, keyLedger = { _, _, _ -> })
            val runtime = DecisionSettings(
                tmp.root, AesGcmKeyCipher { aes },
                geminiKeyRotation = { rotation },
                geminiKeyProvider = { "AIza-1" },
            )
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                    """{"answers":{"choice":{"type":"choice","choice":"greeting","probabilities":{"greeting":0.9,"other":0.1}}}}""",
                ))
                runtime.testModel(cfg, "").choose(
                    JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null,
                )
            }
            val sent = (1..2).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("x-goog-api-key") }
            assertEquals(listOf("AIza-1", "AIza-2"), sent)
        }
    }

    /**
     * The Keys that you fill in rotate by pool, the same as the service provider's pool: the rejected one to the settings page, the one to be filled out, the one to be filled out, the one to be filled out, the other to the setup page, the one to be filled out, the other to the setup page, the one to be filled out, the other to the setup page, the one to be filled out, the other to the set of posts, the one to be filled in, the other to the same level of service provider's pool, the other to the same level of service provider's pool, the other to the set of the setup
     * Re-enactment is put back; the successful one is not rejected.
     */
    @Test fun explicitKeysShareThePoolStateAndCanBeEnabledAgain() = runBlocking {
        MockWebServer().use { server ->
            val s = DecisionSettings(tmp.root, AesGcmKeyCipher { aes })
            val cfg = DecisionConfig(enabled = true, endpoint = server.url("/v1/systemone").toString(), model = "jev-1.14.0")
            s.save(cfg, "jev-bad,jev-good")
            assertEquals(listOf("jev-bad", "jev-good"), s.explicitKeys())

            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"answers":{"choice":{"type":"choice","choice":"greeting","probabilities":{"greeting":0.9,"other":0.1}}}}""",
            ))
            val choice = s.createModel()!!.choose(JsonPrimitive("Hello!"), "Classify", mapOf("greeting" to "g", "other" to "o"), null)
            assertEquals("greeting", choice.choice)
            assertEquals(listOf("Bearer jev-bad", "Bearer jev-good"), (1..2).map {
                server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")
            })
            assertEquals(setOf("jev-bad"), s.rejectedKeys.first())

            s.reactivateKeys()
            assertEquals(emptySet<String>(), s.rejectedKeys.first())
        }
    }
}
