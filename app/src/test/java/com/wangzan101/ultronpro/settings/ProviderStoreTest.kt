package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.proactive.ProactiveCall
import com.wangzan101.ultronpro.core.miniapp.PageValues
import com.wangzan101.ultronpro.core.screen.observation.Untrusted
import com.wangzan101.ultronpro.core.model.Author
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.GroupMember
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.MemberKey
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelProtocol
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.core.model.OpenAiServiceTier
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.TtsCapabilities
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.search.GoogleGroundingSearch
import com.wangzan101.ultronpro.core.search.WebSearchResult
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.core.model.usage.UsageKey
import com.wangzan101.ultronpro.core.model.usage.UsageLedger
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

class ProviderStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val built = mutableListOf<Pair<ProviderConfig, String?>>()
    private val endpoints = mutableListOf<ModelEndpoint?>()

    private val setups = mutableListOf<ClientSetup>()

    private fun store() = ProviderStore(
        tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3",
    ) { cfg, apiKey, endpoint, setup ->
        built += cfg to apiKey
        setups += setup
        endpoints += endpoint
        FakeModel(cfg.capabilities)
    }

    private fun cfg(id: String, tools: Boolean = true, vision: Boolean = false) = ProviderConfig(
        id = id, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://example.test/v1", model = "m-$id",
        capabilities = Capabilities(toolCalls = tools, vision = vision, contextTokens = 64_000, reasoning = false),
        name = "P $id",
    )

    private val none = Capabilities(toolCalls = false, vision = false, contextTokens = 64_000, reasoning = false)

    @Test fun nicknameSurvivesReloadAndIsNotPartOfProviderIdentity() {
        val s = store()
        val base = "https://api.deepseek.com"
        val p = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, base, "k1", emptyList(), nickname = "  Work  ")
        assertEquals("Work", p.nickname)
        // And one more.(Switch Key, No Remarks):This one.,Keep the notes.,Do Not Create
        val again = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, base, "k2", emptyList())
        assertEquals(p.id, again.id)
        assertEquals("Work", again.nickname)
        assertEquals(1, s.providers.value.size)
        // I'm just filling out the other notes and this is the same family
        val renamed = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, base, null, emptyList(), nickname = "Home")
        assertEquals(p.id, renamed.id)
        assertEquals(1, s.providers.value.size)
        assertEquals("k2", s.providerKey(p.id))

        assertEquals("Home", store().provider(p.id)!!.nickname)
        val raw = File(tmp.root, "providers.json").readText()
        assertTrue(raw.contains("\"nickname\":\"Home\""))
        assertFalse(raw.contains("k2"))
    }

    @Test fun setProviderNicknameCleansPersistsAndClears() {
        val s = store()
        val p = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", "k", emptyList())
        assertNull(p.nickname)
        s.setProviderNickname(p.id, "  Personal\n ")
        assertEquals("Personal", store().provider(p.id)!!.nickname)
        s.setProviderNickname(p.id, "x".repeat(Provider.MAX_NICKNAME + 10))
        assertEquals(Provider.MAX_NICKNAME, store().provider(p.id)!!.nickname!!.length)
        s.setProviderNickname(p.id, "   ")
        assertNull(store().provider(p.id)!!.nickname)
        assertFalse(File(tmp.root, "providers.json").readText().contains("\"nickname\""))
        assertEquals(p.id, store().provider(p.id)!!.id)
        assertEquals("k", store().providerKey(p.id))
    }

    @Test fun providersFileWithoutNicknameStillLoadsAndBlankNicknameIsNull() {
        val s = store()
        val p = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", "k", emptyList())
        val file = File(tmp.root, "providers.json")
        assertFalse(file.readText().contains("nickname"))
        assertNull(store().provider(p.id)!!.nickname)
        file.writeText(file.readText().replace("\"id\":\"${p.id}\"", "\"id\":\"${p.id}\",\"nickname\":\"  \""))
        assertNull(store().provider(p.id)!!.nickname)
        file.writeText(file.readText().replace("\"nickname\":\"  \"", "\"nickname\":7"))
        assertNull(store().provider(p.id)!!.nickname)
    }

    @Test fun cleanNicknameCountsCodePoints() {
        assertNull(Provider.cleanNickname(null))
        assertNull(Provider.cleanNickname(" \t "))
        val emoji = "😀".repeat(Provider.MAX_NICKNAME + 1)
        val cut = Provider.cleanNickname(emoji)!!
        assertEquals(Provider.MAX_NICKNAME, cut.codePointCount(0, cut.length))
    }

    @Test fun cleanBaseUrlAcceptsIpsAndLanHostnamesAndRejectsMalformed() {
        assertEquals("http://192.168.1.10:11434/v1", Provider.cleanBaseUrl("  http://192.168.1.10:11434/v1/  "))
        assertEquals("http://machine.local:11434/v1", Provider.cleanBaseUrl("HTTP://Machine.Local:11434/v1/"))
        assertEquals("http://nas:8000/v1", Provider.cleanBaseUrl("http://nas:8000/v1"))
        assertEquals("http://[::1]:11434/v1", Provider.cleanBaseUrl("http://[::1]:11434/v1"))
        for (bad in listOf(
            "", " \t ", "machine.local:11434", "ftp://192.168.1.10/v1",
            "http://", "http:///v1", "https:///v1", "http://\\v1", "http://bad host/v1", "http://192.168.1.10\n/v1",
            "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1",
            "http://nas.local:11434/v1?profile=lan", "http://nas.local:11434/v1?",
            "http://nas.local:11434/v1#api", "http://nas.local:11434/v1#",
            "https://api.example.com/v1?profile=lan#api",
        )) {
            assertNull(bad, Provider.cleanBaseUrl(bad))
        }
    }

    @Test fun updateProviderBaseUrlUpdatesInPlaceAndPreservesIdentityKeysRolesAndSettings() {
        val s = store()
        val p = s.connect(
            "Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:11434/v1", "k1",
            listOf(ListedModel("llama3")), verified = setOf("llama3"),
        )
        s.addProviderKey(p.id, "k2")
        s.setProviderNickname(p.id, "Work")
        assertTrue(s.use(ModelRole.Main, p.id, "llama3", none))
        val other = s.connect(
            "DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", "dk",
            listOf(ListedModel("deepseek-chat")),
        )
        s.health.noteFailure(MemberKey(p.id, "llama3"), ModelError.Network())
        s.health.noteFailure(MemberKey(other.id, "deepseek-chat"), ModelError.Network())
        assertFalse(s.health.available(MemberKey(p.id, "llama3")))

        assertEquals(BaseUrlUpdate.Updated, s.updateProviderBaseUrl(p.id, "  http://machine.local:11434/v1/ "))

        val updated = s.provider(p.id)!!
        assertEquals(p.id, updated.id)
        assertEquals("Ollama", updated.name)
        assertEquals("Work", updated.nickname)
        assertEquals("http://machine.local:11434/v1", updated.baseUrl)
        assertEquals(setOf("llama3"), updated.verifiedModels)
        assertEquals(listOf("k1", "k2"), s.providerKeys(p.id))
        val mainCfg = s.configFor(ModelRole.Main)!!
        assertEquals(p.id, mainCfg.providerId)
        assertEquals("http://machine.local:11434/v1", mainCfg.baseUrl)
        assertTrue(s.health.available(MemberKey(p.id, "llama3")))
        assertFalse(s.health.available(MemberKey(other.id, "deepseek-chat")))

        val reloaded = store()
        val persisted = reloaded.provider(p.id)!!
        assertEquals("http://machine.local:11434/v1", persisted.baseUrl)
        assertEquals("Ollama", persisted.name)
        assertEquals("Work", persisted.nickname)
        assertEquals(listOf("k1", "k2"), reloaded.providerKeys(p.id))
        assertEquals("http://machine.local:11434/v1", reloaded.configFor(ModelRole.Main)!!.baseUrl)
    }

    @Test fun updateProviderBaseUrlUpdatesDefaultHostNameForCustomProviderOnly() {
        val s = store()
        val autoNamed = s.connect(
            "192.168.1.10", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:8000/v1", "k1", emptyList(),
        )
        assertTrue(s.use(ModelRole.Main, autoNamed.id, "qwen", none))
        assertEquals(BaseUrlUpdate.Updated, s.updateProviderBaseUrl(autoNamed.id, "http://gpu-box.lan:8000/v1"))
        assertEquals("gpu-box.lan", s.provider(autoNamed.id)!!.name)
        assertEquals("gpu-box.lan", s.configFor(ModelRole.Main)!!.name)

        val customNamed = s.connect(
            "Lab GPU", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.20:8000/v1", "k2", emptyList(),
        )
        assertEquals(BaseUrlUpdate.Updated, s.updateProviderBaseUrl(customNamed.id, "http://nas:8000/v1"))
        assertEquals("Lab GPU", s.provider(customNamed.id)!!.name)
    }

    @Test fun updateProviderBaseUrlRejectsDuplicateInvalidUnsupportedAndUnchanged() {
        val s = store()
        val a = s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:11434/v1", "k1", emptyList())
        val b = s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.20:11434/v1", "k2", emptyList())
        assertEquals(BaseUrlUpdate.Unchanged, s.updateProviderBaseUrl(a.id, "http://192.168.1.10:11434/v1/"))
        assertEquals(BaseUrlUpdate.Invalid, s.updateProviderBaseUrl(a.id, "not-a-url"))
        assertEquals(BaseUrlUpdate.Invalid, s.updateProviderBaseUrl(a.id, "http://nas.local:11434/v1?profile=lan"))
        assertEquals(BaseUrlUpdate.Invalid, s.updateProviderBaseUrl(a.id, "http://nas.local:11434/v1#api"))
        assertEquals(BaseUrlUpdate.Duplicate, s.updateProviderBaseUrl(b.id, "http://192.168.1.10:11434/v1"))
        assertEquals(BaseUrlUpdate.Unsupported, s.updateProviderBaseUrl("missing", "http://192.168.1.30:11434/v1"))

        val autoA = s.connect("192.168.1.30", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.30:8000/v1", "k3", emptyList())
        val autoB = s.connect("192.168.1.40", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.40:8000/v1", "k4", emptyList())
        assertEquals(BaseUrlUpdate.Duplicate, s.updateProviderBaseUrl(autoB.id, autoA.baseUrl))

        val oauth = s.connect(
            "OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", "k5",
            emptyList(), signIn = ProviderStore.OPENROUTER_SIGN_IN,
        )
        val chatgpt = s.connect("ChatGPT", ProviderConfig.Kind.ChatGpt, "https://chatgpt.com/backend-api/codex", null, listOf(ListedModel("gpt-5")))
        val xai = s.connect("xAI / Grok", ProviderConfig.Kind.Xai, "https://api.x.ai/v1", null, listOf(ListedModel("grok-4")))
        assertEquals(BaseUrlUpdate.Unsupported, s.updateProviderBaseUrl(oauth.id, "http://127.0.0.1:4000/v1"))
        assertEquals(BaseUrlUpdate.Unsupported, s.updateProviderBaseUrl(chatgpt.id, "http://127.0.0.1:4000/v1"))
        assertEquals(BaseUrlUpdate.Unsupported, s.updateProviderBaseUrl(xai.id, "http://127.0.0.1:4000/v1"))
    }

    @Test fun canEditBaseUrlMatchesWhatUpdateProviderBaseUrlAccepts() {
        val s = store()
        val providers = listOf(
            s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:11434/v1", "k1", emptyList()),
            s.connect("Claude", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com", "k2", emptyList()),
            s.connect(
                "OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", "k3",
                emptyList(), signIn = ProviderStore.OPENROUTER_SIGN_IN,
            ),
            s.connect("ChatGPT", ProviderConfig.Kind.ChatGpt, "https://chatgpt.com/backend-api/codex", null, listOf(ListedModel("gpt-5"))),
            s.connect("xAI / Grok", ProviderConfig.Kind.Xai, "https://api.x.ai/v1", null, listOf(ListedModel("grok-4"))),
        )
        assertEquals(listOf(true, true, false, false, false), providers.map { it.canEditBaseUrl })
        providers.forEachIndexed { i, p ->
            val result = s.updateProviderBaseUrl(p.id, "http://10.0.0.$i:4000/v1")
            assertEquals(p.canEditBaseUrl, result != BaseUrlUpdate.Unsupported)
        }
    }

    @Test fun updateProviderBaseUrlReturnsSaveFailedWithoutMutatingStateOnWriteError() {
        val s = store()
        val p = s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:11434/v1", "k1", emptyList())
        val blocked = File(tmp.root, "providers.json.tmp")
        assertTrue(blocked.mkdir())
        assertEquals(BaseUrlUpdate.SaveFailed, s.updateProviderBaseUrl(p.id, "http://machine.local:11434/v1"))
        assertEquals("http://192.168.1.10:11434/v1", s.provider(p.id)!!.baseUrl)
        assertTrue(blocked.delete())
        assertEquals("http://192.168.1.10:11434/v1", store().provider(p.id)!!.baseUrl)
    }

    @Test fun updateProviderBaseUrlClearsCachedModelEndpointsAndNeverCallsOldHost() = runTest {
        MockWebServer().use { oldServer ->
            MockWebServer().use { newServer ->
                oldServer.start()
                newServer.start()
                val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
                val oldBase = oldServer.url("/v1").toString().trimEnd('/')
                val oldEndpointUrl = oldServer.url("/inference/openai/v1").toString().trimEnd('/')
                val oldAnthropicUrl = oldServer.url("/inference/anthropic/v1").toString().trimEnd('/')
                val newBase = newServer.url("/v1").toString().trimEnd('/')
                val p = s.connect(
                    "Gateway",
                    ProviderConfig.Kind.OpenAiCompat,
                    oldBase,
                    "sk-secret",
                    listOf(
                        ListedModel(
                            "routed-chat",
                            displayName = "Routed Chat",
                            toolCalls = true,
                            contextTokens = 128_000,
                            endpoint = ModelEndpoint(ModelProtocol.ChatCompletions, oldEndpointUrl, reasoningField = "reasoning_content"),
                        ),
                        ListedModel(
                            "routed-claude",
                            endpoint = ModelEndpoint(ModelProtocol.Messages, oldAnthropicUrl),
                        ),
                    ),
                )
                val mainCaps = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
                assertTrue(s.use(ModelRole.Main, p.id, "routed-chat", mainCaps))
                val mainCfg = s.configFor(ModelRole.Main)!!
                assertTrue(s.saveGroup(ModelGroup("g1", "Pool", members = listOf(GroupMember(mainCfg.id)))))
                assertTrue(s.setModelContext(mainCfg.id, ModelContextSettings(windowTokens = 200_000, readTimeoutSeconds = 90)))
                assertTrue(s.setModelVision(p.id, "routed-chat", true))

                assertEquals(BaseUrlUpdate.Updated, s.updateProviderBaseUrl(p.id, newBase))

                val updated = s.provider(p.id)!!
                assertEquals(listOf("routed-chat", "routed-claude"), updated.models?.map { it.id })
                assertEquals("Routed Chat", updated.models?.first()?.displayName)
                assertEquals(128_000, updated.models?.first()?.contextTokens)
                assertTrue(updated.models!!.all { it.endpoint == null })
                assertEquals(listOf("sk-secret"), s.providerKeys(p.id))
                assertEquals(mainCfg.id, s.configFor(ModelRole.Main)?.id)
                assertEquals(listOf(mainCfg.id), s.group("g1")?.members?.map { it.configId })
                assertEquals(ModelContextSettings(windowTokens = 200_000, readTimeoutSeconds = 90), updated.contextSettings["routed-chat"])
                assertEquals(mapOf("routed-chat" to true), updated.visionOverrides)

                newServer.enqueue(
                    MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""),
                )
                val userMsg = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.UltronPro))
                val reply = s.modelFor(ModelRole.Main)!!.complete("sys", userMsg, emptyList())
                assertEquals("ok", reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                assertEquals(0, oldServer.requestCount)
                assertEquals(1, newServer.requestCount)
                val req1 = newServer.takeRequest()
                assertEquals("/v1/chat/completions", req1.path)
                assertEquals("Bearer sk-secret", req1.getHeader("Authorization"))

                val rawJson = File(tmp.root, "providers.json").readText()
                assertFalse(rawJson.contains(oldEndpointUrl))
                assertFalse(rawJson.contains(oldAnthropicUrl))
                assertFalse(rawJson.contains(oldBase))

                val reloaded = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
                val persisted = reloaded.provider(p.id)!!
                assertTrue(persisted.models!!.all { it.endpoint == null })
                assertEquals(listOf(mainCfg.id), reloaded.group("g1")?.members?.map { it.configId })
                assertEquals(ModelContextSettings(windowTokens = 200_000, readTimeoutSeconds = 90), persisted.contextSettings["routed-chat"])

                newServer.enqueue(
                    MockResponse()
                        .setHeader("Content-Type", "application/json")
                        .setBody("""{"choices":[{"message":{"role":"assistant","content":"ok2"},"finish_reason":"stop"}]}"""),
                )
                val reply2 = reloaded.modelFor(ModelRole.Main)!!.complete("sys", userMsg, emptyList())
                assertEquals("ok2", reply2.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                assertEquals(0, oldServer.requestCount)
                assertEquals(2, newServer.requestCount)
                val req2 = newServer.takeRequest()
                assertEquals("/v1/chat/completions", req2.path)
                assertEquals("Bearer sk-secret", req2.getHeader("Authorization"))
            }
        }
    }

    @Test fun duplicateDetectionNormalizesLegacyHostCaseAndDefaultPortAcrossEditAndConnect() {
        val s = store()
        val legacyHttp = s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://NAS.local:80/v1", "k1", emptyList())
        val otherHttp = s.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.20:11434/v1", "k2", emptyList())
        val legacyHttps = s.connect("Custom", ProviderConfig.Kind.OpenAiCompat, "https://API.Example.com:443/v1", "k3", emptyList())
        val otherHttps = s.connect("Custom", ProviderConfig.Kind.OpenAiCompat, "https://other.example.com/v1", "k4", emptyList())

        val reloaded = store()
        assertEquals(BaseUrlUpdate.Duplicate, reloaded.updateProviderBaseUrl(otherHttp.id, "http://nas.local/v1"))
        assertEquals(BaseUrlUpdate.Duplicate, reloaded.updateProviderBaseUrl(otherHttps.id, "https://api.example.com/v1"))

        assertEquals(legacyHttp.id, reloaded.connect("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://nas.local/v1", "k1-new", emptyList()).id)
        assertEquals(legacyHttps.id, reloaded.connect("Custom", ProviderConfig.Kind.OpenAiCompat, "https://api.example.com/v1", "k3-new", emptyList()).id)
        assertEquals(4, reloaded.providers.value.size)
        assertEquals("k1-new", reloaded.providerKey(legacyHttp.id))
        assertEquals("k3-new", reloaded.providerKey(legacyHttps.id))
    }

    @Test fun updateProviderBaseUrlRecomputesPresetSessionHeaderConsistentlyBeforeAndAfterReload() {
        val go = ProviderPresets.all.first { it.sessionHeader != null }
        val goHeader = go.sessionHeader!!
        val s = store()
        val p = s.connect("Gateway", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.10:8080/v1", "k1", listOf(ListedModel("m1")))
        assertNull(p.sessionHeader)
        assertTrue(s.use(ModelRole.Main, p.id, "m1", none))

        val sessionA = ModelSession.of("conv-a")
        s.modelFor(ModelRole.Main, sessionA)
        assertNull(setups.last().headers[goHeader])

        assertEquals(BaseUrlUpdate.Updated, s.updateProviderBaseUrl(p.id, go.baseUrl))
        assertEquals(goHeader, s.provider(p.id)!!.sessionHeader)
        s.modelFor(ModelRole.Main, sessionA)
        assertEquals(sessionA.id, setups.last().headers[goHeader])

        val reloaded = store()
        assertEquals(goHeader, reloaded.provider(p.id)!!.sessionHeader)
        reloaded.modelFor(ModelRole.Main, sessionA)
        assertEquals(sessionA.id, setups.last().headers[goHeader])

        val sessionB = ModelSession.of("conv-b")
        assertEquals(BaseUrlUpdate.Updated, reloaded.updateProviderBaseUrl(p.id, "http://192.168.1.20:8080/v1"))
        assertNull(reloaded.provider(p.id)!!.sessionHeader)
        reloaded.modelFor(ModelRole.Main, sessionB)
        assertNull(setups.last().headers[goHeader])

        val afterLeave = store()
        assertNull(afterLeave.provider(p.id)!!.sessionHeader)
        assertFalse(File(tmp.root, "providers.json").readText().contains("sessionHeader"))
        afterLeave.modelFor(ModelRole.Main, sessionB)
        assertNull(setups.last().headers[goHeader])
    }

    @Test fun openAiServiceTiersSurviveReloadAndApplyPerProviderAndModel() {
        val s = store()
        val base = "https://api.openai.com/v1"
        val api = s.connect("OpenAI", ProviderConfig.Kind.OpenAiResponses, base, "api-key",
            listOf(ListedModel("gpt-x"), ListedModel("gpt-y")))
        val plan = s.connect("ChatGPT", ProviderConfig.Kind.ChatGpt, base, null, listOf(ListedModel("gpt-x")))
        assertTrue(s.use(ModelRole.Main, api.id, "gpt-x", none))
        assertTrue(s.use(ModelRole.Light, plan.id, "gpt-x", none))
        assertTrue(s.use(ModelRole.Vision, api.id, "gpt-y", none))
        assertTrue(s.setModelServiceTier(api.id, "gpt-x", OpenAiServiceTier.Fast))
        assertTrue(s.setModelServiceTier(plan.id, "gpt-x", OpenAiServiceTier.Ultrafast))

        val reloaded = store()
        reloaded.modelFor(ModelRole.Main)
        reloaded.modelForRoleConfig(ModelRole.Light, reloaded.configFor(ModelRole.Light)!!.id)
        reloaded.modelFor(ModelRole.Vision)
        assertEquals(listOf(OpenAiServiceTier.Fast, OpenAiServiceTier.Ultrafast, null), setups.map { it.serviceTier })

        assertTrue(reloaded.setModelServiceTier(api.id, "gpt-x", null))
        store().modelFor(ModelRole.Main)
        assertNull(setups.last().serviceTier)
    }

    @Test fun openAiServiceTierDoesNotApplyToThirdPartyEndpoints() {
        val s = store()
        val base = "https://api.openai.com/v1"
        val thirdPartyEndpoint = ModelEndpoint(ModelProtocol.Responses, "https://other.test/v1")
        val custom = s.connect("Custom", ProviderConfig.Kind.OpenAiResponses, thirdPartyEndpoint.baseUrl, null, emptyList())
        assertFalse(s.setModelServiceTier(custom.id, "gpt-x", OpenAiServiceTier.Fast))

        val direct = s.connect("OpenAI", ProviderConfig.Kind.OpenAiResponses, base, "api-key", emptyList())
        assertTrue(s.use(ModelRole.Main, direct.id, "gpt-x", none))
        assertTrue(s.setModelServiceTier(direct.id, "gpt-x", OpenAiServiceTier.Fast))
        s.rememberModels(direct.id, listOf(ListedModel("gpt-x", endpoint = thirdPartyEndpoint)))
        assertFalse(s.provider(direct.id)!!.supportsServiceTier("gpt-x"))
        s.modelFor(ModelRole.Main)
        assertNull(setups.last().serviceTier)
    }

    /** Save a configuration and make it the main model (configurations that no one uses will be cleared). */
    private fun ProviderStore.saveAsMain(c: ProviderConfig, apiKey: String?) {
        save(c, apiKey)
        assertTrue(choose(ModelRole.Main, RoleChoice.Model(c.id)))
    }

    // ---------- Main model backup chain (project 3) ----------

    @Test fun mainFallbackGapSlotAppendsAtEnd() {
        val s = store()
        s.save(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 1, "a"))
        assertEquals(listOf("a"), s.roles.value.mainFallbacks)
    }

    @Test fun mainFallbackAppendReplaceAndClear() {
        val s = store()
        s.save(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 0, "a"))
        s.save(cfg("b"), "sk-b")
        assertTrue(s.setFallback(ModelRole.Main, 1, "b"))
        assertEquals(listOf("a", "b"), s.roles.value.mainFallbacks)
        s.save(cfg("c"), "sk-c")
        assertTrue(s.setFallback(ModelRole.Main, 0, "c"))
        assertEquals(listOf("c", "b"), s.roles.value.mainFallbacks)
        assertTrue(s.setFallback(ModelRole.Main, 0, null))
        assertEquals(listOf("b"), s.roles.value.mainFallbacks)
    }

    @Test fun mainFallbackMoveDedupes() {
        val s = store()
        s.save(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 0, "a"))
        s.save(cfg("b"), "sk-b")
        assertTrue(s.setFallback(ModelRole.Main, 1, "b"))
        assertTrue(s.setFallback(ModelRole.Main, 0, "b"))
        assertEquals(listOf("b", "a"), s.roles.value.mainFallbacks)
        assertTrue(s.setFallback(ModelRole.Main, 1, "b"))
        assertEquals(listOf("a", "b"), s.roles.value.mainFallbacks)
    }

    @Test fun movedFallbacksIsBoundedAndKeepsOthersInOrder() {
        val chain = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), movedFallbacks(chain, 1, 0))
        assertEquals(listOf("a", "c", "b"), movedFallbacks(chain, 1, 2))
        assertEquals(listOf("b", "c", "a"), movedFallbacks(chain, 0, 2))
        assertEquals(chain, movedFallbacks(chain, 1, 1))
        assertNull(movedFallbacks(chain, 0, -1))
        assertNull(movedFallbacks(chain, 2, 3))
        assertNull(movedFallbacks(chain, -1, 0))
        assertNull(movedFallbacks(emptyList<String>(), 0, 0))
    }

    @Test fun moveFallbackPersistsAndOnlyTouchesThatRole() {
        val s = store()
        s.saveAsMain(cfg("m"), "sk-m")
        // The next time the configuration is written off, no one will use it: one to put it in the chain
        listOf("a", "b", "c").forEachIndexed { i, id -> s.save(cfg(id), "sk-$id"); assertTrue(s.setFallback(ModelRole.Main, i, id)) }
        listOf("va", "vb").forEachIndexed { i, id ->
            s.save(cfg(id, vision = true), "sk-$id"); assertTrue(s.setFallback(ModelRole.Vision, i, id))
        }
        assertTrue(s.setFallback(ModelRole.Light, 0, "a"))
        assertTrue(s.setFallback(ModelRole.Light, 1, "b"))

        assertTrue(s.moveFallback(ModelRole.Main, 2, 1))
        assertEquals(listOf("a", "c", "b"), s.roles.value.fallbacks(ModelRole.Main))
        assertEquals(listOf("va", "vb"), s.roles.value.fallbacks(ModelRole.Vision))
        assertEquals(listOf("a", "b"), s.roles.value.fallbacks(ModelRole.Light))

        assertTrue(s.moveFallback(ModelRole.Light, 0, 1))
        assertEquals(listOf("b", "a"), s.roles.value.fallbacks(ModelRole.Light))
        assertEquals(listOf("a", "c", "b"), s.roles.value.fallbacks(ModelRole.Main))

        // Crossing the border is nothing
        assertFalse(s.moveFallback(ModelRole.Vision, 1, 2))
        assertFalse(s.moveFallback(ModelRole.Main, -1, 0))
        assertEquals(listOf("va", "vb"), s.roles.value.fallbacks(ModelRole.Vision))

        val reloaded = store()
        assertEquals(listOf("a", "c", "b"), reloaded.roles.value.fallbacks(ModelRole.Main))
        assertEquals(listOf("va", "vb"), reloaded.roles.value.fallbacks(ModelRole.Vision))
        assertEquals(listOf("b", "a"), reloaded.roles.value.fallbacks(ModelRole.Light))
    }

    @Test fun mainFallbackRejectsUnknownConfig() {
        val s = store()
        assertFalse(s.setFallback(ModelRole.Main, 0, "nope"))
        assertEquals(emptyList<String>(), s.roles.value.mainFallbacks)
    }

    // ---------- Key pool wiring: 401/403 standard exhausted, 429 cooling ----------

    /** Real wiring (without changing buildModel): The bad key of 401 is exhausted in the pool and is no longer selected by polling; the good key takes over to complete the request. */
    @Test fun authFailureMarksKeyExhaustedThroughWiredModel() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"content":"hi"}}]}"""))
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val c = cfg("auth-x").copy(baseUrl = server.url("/v1").toString().trimEnd('/'))
            s.saveAsMain(c, "sk-bad, sk-good")
            val pid = s.list().first { it.id == c.id }.providerId
            try {
                val m = s.modelForRoleConfig(ModelRole.Main, c.id)!!
                val reply = m.complete("s", listOf(Message(Role.User, listOf(Part.Text("hi")), Author.UltronPro)), emptyList())
                assertEquals("hi", reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
                // Round position cross-registration reservation (#757): one for each stick, not one for which to run first
                val first = server.takeRequest().getHeader("Authorization")
                val second = server.takeRequest().getHeader("Authorization")
                assertNotEquals(first, second)
                assertEquals(setOf("Bearer sk-bad", "Bearer sk-good"), setOf(first, second))
                // The 401 hand has been exhausted: only the hand that took over is available in the pool, and polling will not select it back.
                assertEquals(2, KeyPoolManager.shared.keyCount(pid))
                assertEquals(1, (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(pid) }.toSet().size)
                assertEquals(second?.removePrefix("Bearer "), KeyPoolManager.shared.getActiveKey(pid))
            } finally {
                KeyPoolManager.shared.reset(pid)
            }
        } finally {
            server.shutdown()
        }
    }

    /**
     * The Key rejected by the upstream (401) is reported to the interface: the service provider details mark it accordingly. After re-enabling it goes back into rotation;
     * The same goes for removing it and adding it back (resaving). When there are multiple Keys, the rejected one will no longer be issued, and another one will take over.
     */
    @Test fun rejectedKeyIsReportedAndRejoinsAfterEnablingItAgain() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val c = cfg("auth-again").copy(baseUrl = server.url("/v1").toString().trimEnd('/'))
            s.saveAsMain(c, "sk-bad, sk-good")
            val pid = s.list().first { it.id == c.id }.providerId
            val m = s.modelForRoleConfig(ModelRole.Main, c.id)!!
            val ask = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.UltronPro))
            fun unauthorized() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}""")
            fun ok() = MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"content":"hi"}}]}""")
            /** Get the Key used for each of the next [count] requests. */
            fun sentKeys(count: Int): List<String> =
                (1..count).map { server.takeRequest(2, TimeUnit.SECONDS)!!.getHeader("Authorization")!!.removePrefix("Bearer ") }
            try {
                // First one is rejected by 401, second one is successful: two requests are made with one
                server.enqueue(unauthorized())
                server.enqueue(ok())
                m.complete("s", ask, emptyList())
                val (rejectedKey, spare) = sentKeys(2)
                assertEquals(setOf("sk-bad", "sk-good"), setOf(rejectedKey, spare))
                assertEquals(setOf(rejectedKey), s.rejectedProviderKeys.value[pid])

                // Not after the rejected one: two more requests, each one with another
                server.enqueue(ok())
                server.enqueue(ok())
                m.complete("s", ask, emptyList())
                m.complete("s", ask, emptyList())
                assertEquals(listOf(spare, spare), sentKeys(2))

                // The last two were re-enabled and returned to the rotation; the pool was shared across the process, and the other tests left rejected Key, which was not on the family list
                s.reactivateProviderKeys(pid)
                assertEquals(emptySet<String>(), s.rejectedProviderKeys.value[pid].orEmpty())
                server.enqueue(ok())
                server.enqueue(ok())
                m.complete("s", ask, emptyList())
                m.complete("s", ask, emptyList())
                assertEquals(setOf(rejectedKey, spare), sentKeys(2).toSet())
            } finally {
                KeyPoolManager.shared.reset(pid)
            }
        } finally {
            server.shutdown()
        }
    }

    /** Remove the rejected Key and add it back (the method of re-saving the Key on the interface): it is re-entered into the pool and is no longer considered rejected. */
    @Test fun removedAndReaddedKeyIsNoLongerRejected() {
        val s = store()
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k1, k2", emptyList())
        try {
            val pool = s.keyRotation(p.id)!!
            pool.keyLedger.rejected("k1", null, 401)
            assertEquals(setOf("k1"), s.rejectedProviderKeys.value[p.id])

            s.removeProviderKey(p.id, "k1")
            assertEquals(emptySet<String>(), s.rejectedProviderKeys.value[p.id].orEmpty())
            s.addProviderKey(p.id, "k1")
            assertEquals(emptySet<String>(), s.rejectedProviderKeys.value[p.id].orEmpty())
            assertEquals(setOf("k1", "k2"), (1..4).mapNotNull { KeyPoolManager.shared.getActiveKey(p.id) }.toSet())
            assertEquals(setOf("k1", "k2"), (1..4).map { pool.nextKey() }.toSet())
        } finally {
            KeyPoolManager.shared.reset(p.id)
        }
    }

    /**
     * True wiring: The value filled in the target on the small application page is the original word plus an invisible mark, and is only packaged as untrusted data when it is sent to the service provider;
     * No matter which model is built using the store, there are no mark characters in the request sent.
     */
    @Test fun pageValuesAreWrappedOnlyOnTheWayToTheProvider() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val c = cfg("page-x").copy(baseUrl = server.url("/v1").toString().trimEnd('/'))
            s.saveAsMain(c, "sk-a")
            val asked = "Cha " + PageValues.mark("Milk") + " Price"
            s.modelForRoleConfig(ModelRole.Main, c.id)!!.complete("s", listOf(Message(Role.User, listOf(Part.Text(asked)), Author.User)), emptyList())
            val body = server.takeRequest().body.readUtf8()
            val wrapped = kotlinx.serialization.json.JsonPrimitive("Cha " + Untrusted.wrap("Milk", PageValues.SOURCE) + " Price").toString()
            assertTrue(body, wrapped in body)
            assertFalse(body, PageValues.OPEN in body || PageValues.CLOSE in body)
        } finally {
            server.shutdown()
        }
    }

    @Test fun mainFallbackRejectsSlotAtMax() {
        // There are only 0..MAX-1 slots (the UI only displays these): slot == MAX is rejected (MK-1 B-D3).
        val s = store()
        s.save(cfg("a"), "sk-a")
        assertFalse(s.setFallback(ModelRole.Main, MAX_FALLBACKS, "a"))
        assertEquals(emptyList<String>(), s.roles.value.mainFallbacks)
    }

    @Test fun mainFallbackChainSkipsMainItself() {
        // The old setup omits the chain (MK-1 B-D2) if it ranks the main model in its own readiness.
        // Order: setFallback will drop the configuration that has not been quoted, so a is next to b.
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 0, "a"))
        s.save(cfg("b"), "sk-b")
        assertTrue(s.setFallback(ModelRole.Main, 1, "b"))
        val models = s.mainFallbackChain()
        assertEquals(1, models.size)
    }

    @Test fun isMainModelMatchesCurrentMain() {
        // The master model itself (MK-1 D1) is used to support the hand-filling of the support.
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        assertTrue(s.isMainModel(p.id, "m1"))
        assertFalse(s.isMainModel(p.id, "m2"))
        assertFalse(s.isMainModel("nope", "m1"))
    }

    @Test fun choosingFallbackAsMainClearsItFromFallbacks() {
        // Change the provision to the main model: it cannot remain in the support chain at the same time (MK-1 D2).
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val fbId = s.ensureConfigId(p.id, "m2", none)!!
        assertTrue(s.setFallback(ModelRole.Main, 0, fbId))
        assertTrue(s.use(ModelRole.Main, p.id, "m2", none))
        assertEquals(emptyList<String>(), s.roles.value.mainFallbacks)
    }

    @Test fun storedMainDuplicateClearedOnReload() {
        // The main model in the old document is placed in the backup chain: it is removed when reloading and the interface is aligned with the actual chain (MK-1 D2).
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 0, "a"))
        s.save(cfg("b"), "sk-b")
        assertTrue(s.setFallback(ModelRole.Main, 1, "b"))
        val reopened = store()
        assertEquals(listOf("b"), reopened.roles.value.mainFallbacks)
    }

    @Test fun settingMainAsFallbackIsDroppedImmediately() {
        //Write the main model into the backup slot via any path, and the saved model will be cleared immediately without waiting for the next load (review T-1112-74a8f2 D2).
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        assertTrue(s.setFallback(ModelRole.Main, 0, "a"))
        assertTrue(s.roles.value.mainFallbacks.isEmpty())
    }

    @Test fun fallbackInheritsMainReasoningEffortWhenSupported() {
        // The main model has set the thinking intensity, and the backup indicates that it supports the same file: bring (MK-1 B-D1) when building backup.
        val s = store()
        val mainP = s.connect("MainP", ProviderConfig.Kind.OpenAiCompat, "https://mainp.test/v1", "k",
            listOf(ListedModel("m1", reasoningEfforts = listOf("low", "high"))))
        s.use(ModelRole.Main, mainP.id, "m1", none)
        assertTrue(s.setReasoningEffort(ModelRole.Main, "high"))
        val fbP = s.connect("FbP", ProviderConfig.Kind.OpenAiCompat, "https://fbp.test/v1", "k",
            listOf(ListedModel("m9", reasoningEfforts = listOf("low", "high"))))
        val fbId = s.ensureConfigId(fbP.id, "m9", none)!!
        assertTrue(s.setFallback(ModelRole.Main, 0, fbId))
        setups.clear()
        s.modelForRoleConfig(ModelRole.Main, fbId)
        assertEquals("high", setups.last().reasoningEffort)
    }

    @Test fun fallbackOmitsMainReasoningEffortWhenUnsupported() {
        // The backup does not specify the level that supports the main model: without, use its own default, the request cannot be denied because of the parameters (MK-1 B-D1).
        val s = store()
        val mainP = s.connect("MainP", ProviderConfig.Kind.OpenAiCompat, "https://mainp.test/v1", "k",
            listOf(ListedModel("m1", reasoningEfforts = listOf("low", "high"))))
        s.use(ModelRole.Main, mainP.id, "m1", none)
        assertTrue(s.setReasoningEffort(ModelRole.Main, "high"))
        val fbP = s.connect("FbP", ProviderConfig.Kind.OpenAiCompat, "https://fbp.test/v1", "k",
            listOf(ListedModel("m9", reasoningEfforts = listOf("low"))))
        val fbId = s.ensureConfigId(fbP.id, "m9", none)!!
        assertTrue(s.setFallback(ModelRole.Main, 0, fbId))
        setups.clear()
        s.modelForRoleConfig(ModelRole.Main, fbId)
        assertNull(setups.last().reasoningEffort)
    }

    private fun connected(s: ProviderStore, name: String = "P", key: String = "k") =
        s.connect(name, ProviderConfig.Kind.OpenAiCompat, "https://${name.lowercase()}.test/v1", key, listOf(ListedModel("m1"), ListedModel("m2")))

    @Test fun overlappingLegacyRolesSurviveRestartAndRefreshUntilTheUserChooses() {
        val s = store()
        val provider = connected(s)
        assertTrue(s.use(ModelRole.Main, provider.id, "m1", none))
        assertTrue(s.use(ModelRole.Vision, provider.id, "m2", none))
        val existing = File(tmp.root, "providers.json")
        val stored = existing.readText()
        val entryStart = "\"id\":\"${provider.id}\",\"name\""
        assertTrue(entryStart in stored)
        existing.writeText(stored.replace(entryStart, "\"ttsModels\":[\"m1\"],$entryStart"))

        val reopened = store()
        // The old ttsModels field is still readable as legacy data; no longer filtering the use of running using it
        assertEquals(setOf("m1"), reopened.provider(provider.id)?.ttsModels)
        reopened.rememberModels(provider.id, listOf(ListedModel("m1"), ListedModel("m2")))
        assertEquals("m1", reopened.configFor(ModelRole.Main)?.model)
        assertEquals("m2", reopened.configFor(ModelRole.Vision)?.model)
        assertEquals(reopened.roles.value, store().roles.value)
    }

    @Test fun ttsAdapterBuildsForAnyNonBlankModel() {
        val s = store()
        val p = connected(s)
        val choice = VoiceChoice(p.id, " manual-tts ", TtsProtocol.OpenAiSpeech)
        val capabilities = TtsCapabilities()
        // The model is no longer required to be marked as TTS; the model name can be created directly after removing spaces.
        assertEquals("manual-tts", s.ttsModel(choice, capabilities)?.name)
        assertEquals("m1", s.ttsModel(choice.copy(model = "m1"), capabilities)?.name)
    }

    /** The address read back is illegal (manually modified file): no reading model is built, no throwing is done, and the audition and reading are processed as unselected. */
    @Test fun ttsAdapterIsNullForAnInvalidBaseUrl() {
        val s = store()
        val p = connected(s)
        val file = File(tmp.root, "providers.json")
        file.writeText(file.readText().replace("https://p.test/v1", "not a url"))
        val reopened = store()
        assertEquals("not a url", reopened.provider(p.id)?.baseUrl)
        assertNull(reopened.ttsModel(VoiceChoice(p.id, "tts-1", TtsProtocol.OpenAiSpeech), TtsCapabilities()))
        assertNull(reopened.ttsModel(VoiceChoice(p.id, "tts-1", TtsProtocol.GeminiTts), TtsCapabilities()))
    }

    /** The blank names already in the file are discarded when reading. */
    @Test fun blankTypedModelsAreDroppedOnRead() {
        val s = store()
        val p = connected(s)
        s.markTyped(p.id, "manual-tts")
        val file = File(tmp.root, "providers.json")
        file.writeText(file.readText().replace("\"typedModels\":[\"manual-tts\"]", "\"typedModels\":[\"\",\" \",\"manual-tts\"]"))
        assertEquals(setOf("manual-tts"), store().provider(p.id)?.typedModels)
    }

    @Test fun keyChangeInvalidatesAllowanceForOnlyThatProvider() {
        val store = store()
        val first = connected(store)
        val other = connected(store, "Other")
        val revisions = store.providerKeyRevisions.value
        val providers = store.providers.value

        store.updateProviderKey(first.id, "new-key")

        assertEquals(providers, store.providers.value)
        assertEquals(revisions.getValue(first.id) + 1, store.providerKeyRevisions.value[first.id])
        assertEquals(revisions[other.id], store.providerKeyRevisions.value[other.id])
        assertNull(store.allowanceKey(first, revisions.getValue(first.id)))
        assertEquals("new-key", store.allowanceKey(first, store.providerKeyRevisions.value.getValue(first.id)))
        store.removeProvider(first.id)
        assertNull(store.providerKeyRevisions.value[first.id])
    }

    // ---------- Usage selection ----------

    @Test fun modelContextSurvivesPruningAndIsSharedOnlyWithinTheSameProviderAndModel() {
        val s = store()
        val first = connected(s)
        val second = connected(s, "Other")
        s.use(ModelRole.Main, first.id, "m1", none)
        s.use(ModelRole.Vision, second.id, "m1", none)
        val cfg = s.configFor(ModelRole.Main)!!
        val saved = ModelContextSettings(1_000_000, 600_000)
        assertTrue(s.setModelContext(cfg.id, saved))
        for (role in listOf(ModelRole.Main, ModelRole.Light)) {
            val caps = s.modelFor(role)!!.capabilities
            assertEquals(1_000_000, caps.contextTokens)
            assertEquals(600_000, caps.compactionTriggerTokens)
        }
        assertEquals(64_000, s.modelFor(ModelRole.Vision)!!.capabilities.contextTokens)
        assertNull(s.modelFor(ModelRole.Vision)!!.capabilities.compactionTriggerTokens)
        s.use(ModelRole.Main, first.id, "m2", none)
        assertNull(s.modelFor(ModelRole.Main)!!.capabilities.compactionTriggerTokens)
        assertFalse(s.setModelContext(cfg.id, ModelContextSettings()))
        val reloaded = store()
        reloaded.use(ModelRole.Main, first.id, "m1", none)
        assertEquals(saved, reloaded.provider(first.id)!!.contextSettings["m1"])
        assertEquals(600_000, reloaded.modelFor(ModelRole.Main)!!.capabilities.compactionTriggerTokens)
        assertTrue(reloaded.setModelContext(reloaded.configFor(ModelRole.Main)!!.id, ModelContextSettings()))
        assertNull(store().provider(first.id)!!.contextSettings["m1"])
    }

    @Test fun perModelReadTimeoutFlowsIntoTheClientSetupAndPersists() {
        // #295: Slow local inference services (e.g. accessed via tunnels) can exceed the global default read timeout of 120 seconds at a time;
        // Read timeout for each model configuration with ModelContextSettings access and enter the ClientSetup for model construction.
        val s = store()
        val first = connected(s)
        s.use(ModelRole.Main, first.id, "m1", none)
        val cfg = s.configFor(ModelRole.Main)!!
        val saved = ModelContextSettings(readTimeoutSeconds = 600)
        assertTrue(s.setModelContext(cfg.id, saved))
        s.modelFor(ModelRole.Main)
        assertEquals(600, setups.last().readTimeoutSeconds)
        val reloaded = store()
        reloaded.use(ModelRole.Main, first.id, "m1", none)
        assertEquals(saved, reloaded.provider(first.id)!!.contextSettings["m1"])
        reloaded.modelFor(ModelRole.Main)
        assertEquals(600, setups.last().readTimeoutSeconds)
    }

    /** The silent upper limit of the small application ai is based on the actual model used: if it is not configured, the read timeout is the default 120 seconds, if it is configured, it will be the configured one; if it is not configured, there will be no. */
    @Test fun readTimeoutForARoleFollowsTheModelItResolvesTo() {
        val s = store()
        assertNull(s.readTimeoutMsFor(ModelRole.Main))
        val first = connected(s)
        s.use(ModelRole.Main, first.id, "m1", none)
        assertEquals(120_000L, s.readTimeoutMsFor(ModelRole.Main))
        assertTrue(s.setModelContext(s.configFor(ModelRole.Main)!!.id, ModelContextSettings(readTimeoutSeconds = 600)))
        assertEquals(600_000L, s.readTimeoutMsFor(ModelRole.Main))
        // Follow the main model when light is not matched
        assertEquals(600_000L, s.readTimeoutMsFor(ModelRole.Light))
    }

    @Test fun configuredReadTimeoutAppliesToTheRealHttpClient() = runTest {
        MockWebServer().use { server ->
            server.start()
            // The response head is intentionally read late than a single second of the model; if the configuration does not enter OkHttp, it does not throw Network.
            server.enqueue(MockResponse().setHeadersDelay(2, TimeUnit.SECONDS).setBody("{}"))
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key })
            val p = s.connect("Local", ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString(), "k", listOf(ListedModel("m")))
            s.use(ModelRole.Main, p.id, "m", none)
            val cfg = s.configFor(ModelRole.Main)!!
            assertTrue(s.setModelContext(cfg.id, ModelContextSettings(readTimeoutSeconds = 1)))
            try {
                s.modelFor(ModelRole.Main)!!.complete("", emptyList(), emptyList())
                fail("Expected the configured read timeout")
            } catch (_: ModelError.Network) {
                // The real adaptor saves a number while reading the response head, not just in ClientSetup.
            }
        }
    }

    @Test fun readTimeoutMustFitOkHttpRange() {
        val s = store()
        val first = connected(s)
        s.use(ModelRole.Main, first.id, "m1", none)
        val cfg = s.configFor(ModelRole.Main)!!
        assertFalse(s.setModelContext(cfg.id, ModelContextSettings(readTimeoutSeconds = 0)))
        assertFalse(s.setModelContext(cfg.id, ModelContextSettings(readTimeoutSeconds = -5)))
        assertFalse(s.setModelContext(cfg.id, ModelContextSettings(readTimeoutSeconds = 2_147_484)))
        assertTrue(s.setModelContext(cfg.id, ModelContextSettings(readTimeoutSeconds = 2_147_483)))
    }

    @Test fun previouslySavedOversizeReadTimeoutFallsBackWithoutLosingContextLimits() {
        val s = store()
        val first = connected(s)
        s.use(ModelRole.Main, first.id, "m1", none)
        val cfg = s.configFor(ModelRole.Main)!!
        assertTrue(s.setModelContext(cfg.id, ModelContextSettings(1_000_000, 600_000, 600)))
        val file = tmp.root.resolve("providers.json")
        file.writeText(file.readText().replace("\"readTimeoutSeconds\":600", "\"readTimeoutSeconds\":2147484"))

        val reloaded = store()
        assertEquals(ModelContextSettings(1_000_000, 600_000), reloaded.provider(first.id)!!.contextSettings["m1"])
        assertEquals(1_000_000, reloaded.modelFor(ModelRole.Main)!!.capabilities.contextTokens)
        assertNull(setups.last().readTimeoutSeconds)
    }

    /** After the default context is changed by default, the configuration saved by the old default will be read in; the configuration changed by the user and written in each model window will not change (see repairStaleContextDefaults). */
    @Test fun stalePresetWindowIsRepairedOnLoadButUserValuesAreNot() {
        val s = store()
        val deepseek = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", "k", listOf(ListedModel("deepseek-flash")))
        val other = connected(s)
        s.use(ModelRole.Main, deepseek.id, "deepseek-flash", none)
        s.use(ModelRole.Light, other.id, "m1", none)
        // Users write separate windows for another configuration: do not move
        assertTrue(s.setModelContext(s.configFor(ModelRole.Light)!!.id, ModelContextSettings(windowTokens = 32_000)))
        val reloaded = store()
        assertEquals(1_000_000, reloaded.configFor(ModelRole.Main)!!.capabilities.contextTokens)
        // Preset defaults (example addresses do not correspond to any preset) and user-written remains unchanged
        assertEquals(64_000, reloaded.configFor(ModelRole.Light)!!.capabilities.contextTokens)
    }

    @Test fun manualTriggerUsesCoreBoundsAndASmallerReselectedWindowKeepsTheStoredValue() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none.copy(contextTokens = 1_000_000))
        val id = s.configFor(ModelRole.Main)!!.id
        for (value in listOf(500_000, 968_000, 950_000)) {
            assertTrue(s.setModelContext(id, ModelContextSettings(triggerTokens = value)))
        }
        for (value in listOf(0, 499_999, 968_001)) {
            assertFalse(s.setModelContext(id, ModelContextSettings(triggerTokens = value)))
        }
        assertFalse(s.setModelContext(id, ModelContextSettings(windowTokens = -1)))
        s.use(ModelRole.Main, p.id, "m2", none)
        s.use(ModelRole.Main, p.id, "m1", none.copy(contextTokens = 32_000))
        val saved = store().provider(p.id)!!.contextSettings.getValue("m1")
        assertEquals(950_000, saved.triggerTokens)
        assertEquals(24_000, saved.limits(s.modelFor(ModelRole.Main)!!.capabilities.contextTokens).trigger)
    }

    @Test fun missingContextFieldsUseAutoAndMalformedEntriesDoNotDiscardOtherModels() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val file = File(tmp.root, "providers.json")
        val original = file.readText()
        assertNull(s.modelFor(ModelRole.Main)!!.capabilities.compactionTriggerTokens)
        val entries = """{"m1":{"windowTokens":1000000},"m2":{"triggerTokens":600000},"bad":{"triggerTokens":{}}}"""
        file.writeText(original.replace("\"services\":[{", "\"services\":[{\"contextSettings\":$entries,"))
        assertEquals(mapOf("m1" to ModelContextSettings(1_000_000), "m2" to ModelContextSettings(triggerTokens = 600_000)),
            store().provider(p.id)!!.contextSettings)
    }

    @Test fun failedContextSaveLeavesBothTheStoredAndActiveModelAloneAndCanBeRetried() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val id = s.configFor(ModelRole.Main)!!.id
        val saved = ModelContextSettings(triggerTokens = 40_000)
        val blocked = File(tmp.root, "providers.json.tmp")
        assertTrue(blocked.mkdir())
        assertFalse(s.setModelContext(id, saved))
        assertNull(s.modelFor(ModelRole.Main)!!.capabilities.compactionTriggerTokens)
        assertTrue(blocked.delete())
        assertNull(store().provider(p.id)!!.contextSettings["m1"])
        assertTrue(s.setModelContext(id, saved))
        assertEquals(saved, store().provider(p.id)!!.contextSettings["m1"])
    }

    @Test
    fun freshInstallHasNoMainVisionOffAndLightSameAsMain() {
        val s = store()
        assertEquals(RoleChoices(main = null, vision = RoleChoice.Off, light = RoleChoice.SameAsMain), s.roles.value)
        assertNull(s.modelFor(ModelRole.Main))
        assertNull(s.modelFor(ModelRole.Vision))
        assertNull(s.modelFor(ModelRole.Light))
    }

    @Test
    fun lightSameAsMainResolvesToMainAndVisionStaysOffEvenIfMainCanSee() {
        val s = store()
        s.saveAsMain(cfg("a", vision = true), "sk-a")
        assertEquals("a", s.configFor(ModelRole.Light)?.id)
        // There is no more hidden rule that the main model can be viewed as a map
        assertNull(s.configFor(ModelRole.Vision))
        val m = s.modelFor(ModelRole.Main)
        assertEquals("Set up measurement capability to keep the same (temporary: one turn per 16)", cfg("a", vision = true).capabilities.copy(compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS), m?.capabilities)
        assertEquals("a" to "sk-a", built.single().first.id to built.single().second)
    }

    @Test
    fun visionSameAsMainUsesMainAndMainItselfSeesUntilSwitchedAway() {
        val s = store()
        s.saveAsMain(cfg("a", vision = false), "sk-a")
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.SameAsMain))
        val v = s.configFor(ModelRole.Vision)!!
        assertEquals("a", v.id)
        assertTrue("The user says the main model can see the map, see the map, and send the screenshot", v.capabilities.vision)
        s.modelFor(ModelRole.Vision)
        assertTrue(built.last().first.capabilities.vision)
        assertEquals("sk-a", built.last().second)
        assertTrue("The user said the main model can see the map, and the main model does the same thing directly", s.configFor(ModelRole.Main)!!.capabilities.vision)
        // Reopening still
        assertEquals(RoleChoice.SameAsMain, store().roles.value.vision)
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.Off))
        assertFalse("If you change it, you'll return to the marker you've stored", s.configFor(ModelRole.Main)!!.capabilities.vision)
    }

    @Test
    fun pickingTheMainModelAsVisionModelMakesMainSeeAndSwitchingAwayUndoesIt() {
        val s = store()
        val p = connected(s)
        assertTrue(s.use(ModelRole.Main, p.id, "m1", none))
        assertTrue(s.use(ModelRole.Vision, p.id, "m1", none))
        assertTrue(s.configFor(ModelRole.Main)!!.capabilities.vision)
        s.modelFor(ModelRole.Main)
        assertTrue("The main model built with a map", built.last().first.capabilities.vision)
        assertTrue(s.use(ModelRole.Vision, p.id, "m2", none))
        assertFalse("Look at the pattern and turn it into another model. The main model goes back to the list and the beginning", s.configFor(ModelRole.Main)!!.capabilities.vision)
        assertFalse("Unreserved configuration", store().list().first { it.model == "m1" }.capabilities.vision)
    }

    @Test
    fun userSaysModelCanSeeOverridesUnknownAndPersists() {
        val s = store()
        val p = connected(s)
        assertTrue(s.use(ModelRole.Main, p.id, "m1", none))
        assertFalse("List not written. Press the beginning", s.configFor(ModelRole.Main)!!.capabilities.vision)
        assertTrue(s.setModelVision(p.id, "m1", true))
        assertTrue(s.configFor(ModelRole.Main)!!.capabilities.vision)
        val reopened = store()
        assertEquals(mapOf("m1" to true), reopened.provider(p.id)!!.visionOverrides)
        assertTrue("Reopening still", reopened.configFor(ModelRole.Main)!!.capabilities.vision)
        // The user can also turn off the main model when looking at the main model, which is the same as the user says, and the same way
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.SameAsMain))
        assertTrue(s.setModelVision(p.id, "m1", false))
        assertFalse(s.configFor(ModelRole.Main)!!.capabilities.vision)
        assertTrue(s.configFor(ModelRole.Vision)!!.capabilities.vision)
        assertFalse(s.setModelVision("missing", "m1", true))
    }

    @Test
    fun listingSaysNoVisionStaysNoUnlessTheUserOverrides() {
        val s = store()
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k", listOf(ListedModel("m1", toolCalls = true, vision = false)))
        val o = ModelOptions.ofProvider(s.provider(p.id)!!, s.list()).single()
        assertFalse(o.capabilities.vision)
        assertTrue(s.use(ModelRole.Main, p.id, "m1", o.capabilities))
        assertFalse(s.configFor(ModelRole.Main)!!.capabilities.vision)
        assertTrue(s.setModelVision(p.id, "m1", true))
        assertTrue(s.configFor(ModelRole.Main)!!.capabilities.vision)
        val after = ModelOptions.ofProvider(s.provider(p.id)!!, s.list()).single()
        assertTrue(after.capabilities.vision)
        assertEquals(true, after.visionByUser)
    }

    @Test
    fun visionSameAsMainWithoutMainHasNoVisionModel() {
        val s = store()
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.SameAsMain))
        assertNull(s.configFor(ModelRole.Vision))
    }

    @Test
    fun choicesTheRoleDoesNotTakeAreRejected() {
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        assertFalse(s.choose(ModelRole.Main, RoleChoice.SameAsMain))
        assertFalse(s.choose(ModelRole.Main, RoleChoice.Off))
        assertFalse(s.choose(ModelRole.Light, RoleChoice.Off))
        assertFalse("Cannot initialise Evolution's mail component", s.choose(ModelRole.Main, RoleChoice.Model("zzz")))
        assertEquals(RoleChoices(main = "a"), s.roles.value)
    }

    @Test
    fun explicitChoiceIsNotBlockedByCapabilityFlagsAndMarksThem() {
        val s = store()
        val p = connected(s)
        assertTrue(s.use(ModelRole.Main, p.id, "m1", none))
        assertTrue(s.use(ModelRole.Vision, p.id, "m2", none))
        val main = s.configFor(ModelRole.Main)!!
        val vision = s.configFor(ModelRole.Vision)!!
        assertEquals("m1" to "m2", main.model to vision.model)
        assertTrue("Select the master model to remember the tool call", main.capabilities.toolCalls)
        assertTrue("I can even see the picture", vision.capabilities.vision)
        // Lightly doesn't require any ability
        assertTrue(s.use(ModelRole.Light, p.id, "m2", none))
        assertEquals(vision.id, s.configFor(ModelRole.Light)?.id)
        assertFalse(s.use(ModelRole.Main, "missing", "m1", none))
    }

    @Test
    fun usingTheSameModelReusesItsConfig() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Light, p.id, "m1", none)
        assertEquals(1, s.list().size)
        assertEquals(s.roles.value.main, (s.roles.value.light as RoleChoice.Model).configId)
        assertEquals("k", s.apiKey(s.roles.value.main!!))
    }

    @Test
    fun lightUsersGetTheLightModelAndNotTheMainOne() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Light, p.id, "m2", none)
        built.clear()
        s.modelFor(ModelRole.Light)
        assertEquals("m2" to "k", built.single().first.model to built.single().second)
        built.clear()
        s.modelFor(ModelRole.Main)
        assertEquals("m1", built.single().first.model)
    }

    // ---------- Delete configurations that no one uses ----------

    @Test
    fun configsNoRoleUsesAreDeletedButTheProviderKeyStays() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Light, p.id, "m2", none)
        assertEquals(listOf("m1", "m2"), s.list().map { it.model })
        // Light to main model: m2. Nobody uses it
        assertTrue(s.choose(ModelRole.Light, RoleChoice.SameAsMain))
        assertEquals(listOf("m1"), s.list().map { it.model })
        // Switching to main model: m1. Nobody uses it
        s.use(ModelRole.Main, p.id, "m2", none)
        assertEquals(listOf("m2"), s.list().map { it.model })
        assertEquals("k", s.providerKey(p.id))
        assertEquals("k", s.apiKey(s.list().single().id))
        assertEquals(listOf("m2"), store().list().map { it.model })
    }

    @Test
    fun visionSameAsMainKeepsTheMainConfigAndNothingElse() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Vision, p.id, "m2", none)
        s.choose(ModelRole.Vision, RoleChoice.SameAsMain)
        assertEquals(listOf("m1"), s.list().map { it.model })
        assertEquals(setOf(s.roles.value.main), s.roles.value.referenced)
    }

    @Test
    fun loadDropsUnusedConfigsAndChoicesPointingNowhere() {
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        s.save(cfg("b"), null)
        assertEquals(2, s.list().size)
        val reopened = store()
        assertEquals(listOf("a"), reopened.list().map { it.id })
        // Hand-carrying file: look at the image pointing to an unexistent configuration, return it
        val f = File(tmp.root, "providers.json")
        f.writeText(f.readText().replace("\"Vision\":{\"use\":\"none\"}", "\"Vision\":{\"use\":\"model\",\"config\":\"gone\"}"))
        assertEquals(RoleChoice.Off, store().roles.value.vision)
    }

    // ---------- Key ----------

    @Test
    fun keyIsNotStoredInPlainPrefs() {
        val secret = "sk-very-secret-0123456789"
        store().saveAsMain(cfg("a"), secret)
        tmp.root.walkTopDown().filter { it.isFile }.forEach { f ->
            assertFalse("plaintext key found in ${f.name}", f.readBytes().toString(Charsets.ISO_8859_1).contains(secret))
        }
        assertEquals(secret, store().apiKey("a"))
    }

    @Test
    fun saveWithNullKeyKeepsExistingKey() {
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        s.save(cfg("a").copy(model = "other"), null)
        assertEquals("sk-a", s.apiKey("a"))
        assertEquals("other", s.list().single().model)
        assertTrue(s.hasKey(s.list().single().providerId))
    }

    @Test
    fun undecryptableKeyReadsAsMissing() {
        store().saveAsMain(cfg("a"), "sk-a")
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNull(ProviderStore(tmp.root, AesGcmKeyCipher { otherKey }).apiKey("a"))
    }

    /** The model name that passes the trial call is saved with the service provider; it is merged when connecting to the same provider again; it is empty when the old file does not have this item. */
    @Test
    fun verifiedModelsPersist() {
        val s = store()
        val p = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", emptyList(), verified = setOf("a"))
        assertEquals(setOf("a"), p.verifiedModels)
        s.markVerified(p.id, "b")
        s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", null, emptyList(), verified = setOf("c"))
        assertEquals(setOf("a", "b", "c"), store().provider(p.id)?.verifiedModels)
        val f = File(tmp.root, "providers.json")
        f.writeText(f.readText().replace(Regex(",\"verifiedModels\":\\[[^\\]]*\\]"), ""))
        assertFalse(f.readText().contains("verifiedModels"))
        assertEquals(emptySet<String>(), store().provider(p.id)?.verifiedModels)
    }

    @Test
    fun connectedProviderWithoutModelsPersistsWithItsListAndKey() {
        val s = store()
        val listed = listOf(ListedModel("a", displayName = "A", toolCalls = true, contextTokens = 128_000), ListedModel("b", vision = false))
        val p = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", "sk-d", listed)
        assertTrue("I'm connected to a model that's not yet selected", s.list().isEmpty())
        assertNull(s.roles.value.main)
        val reopened = store()
        assertEquals(listOf(p), reopened.providers.value)
        assertEquals(listed, reopened.providers.value.single().models)
        assertEquals("sk-d", reopened.providerKey(p.id))
        // Same family, repeat: update Key and list, do not add
        val again = s.connect("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com/", "sk-new", listOf(ListedModel("c")))
        assertEquals(p.id, again.id)
        assertEquals(1, s.providers.value.size)
        assertEquals("sk-new", s.providerKey(p.id))
        assertEquals(listOf("c"), store().providers.value.single().models!!.map { it.id })
        // It's not listed in null, it's listed in empty lists
        s.rememberModels(p.id, emptyList())
        assertEquals(emptyList<ListedModel>(), store().providers.value.single().models)
    }

    // ---------- Skip the test and save directly ----------

    /** Skip the marked file saved by the test; re-read the file as well (the old version of the file does not have this item, so it will be counted as tested). */
    @Test
    fun untestedProviderPersistsItsFlag() {
        val s = store()
        val p = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", emptyList(), untested = true)
        assertTrue(p.savedUntested)
        assertTrue("Read it again", store().provider(p.id)!!.savedUntested)
        //Those saved that are not skipped tests do not have this mark
        val other = s.connect("Y", ProviderConfig.Kind.OpenAiCompat, "https://y.test/v1", "k", emptyList())
        assertFalse(other.savedUntested)
        assertFalse(store().provider(other.id)!!.savedUntested)
    }

    /** A model is given once, or a model is tried, and "no" is no longer valid. */
    @Test
    fun listingOrVerifyingClearsTheUntestedFlag() {
        val s = store()
        val listed = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", emptyList(), untested = true)
        s.rememberModels(listed.id, listOf(ListedModel("m1")))
        assertFalse("If you're listed, you can check it", store().provider(listed.id)!!.savedUntested)

        val verified = s.connect("Z", ProviderConfig.Kind.OpenAiCompat, "https://z.test/v1", "k", emptyList(), untested = true)
        assertTrue(s.provider(verified.id)!!.savedUntested)
        s.markVerified(verified.id, "m1")
        assertFalse("I've checked it, but I've checked it", s.provider(verified.id)!!.savedUntested)
        assertEquals(setOf("m1"), s.provider(verified.id)!!.verifiedModels)
    }

    /** The main model gives that company when it has not passed the test (no list, manual filling, not verified); it does not count when it has been verified or the company has a list. */
    @Test
    fun untestedMainProviderFollowsTheMainModel() {
        val s = store()
        assertNull("No master model", s.untestedMainProvider())
        val p = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", emptyList(), untested = true)
        s.markTyped(p.id, "m1")
        s.use(ModelRole.Main, p.id, "m1", none)
        assertEquals(p.id, s.untestedMainProvider()?.id)
        s.markVerified(p.id, "m1")
        assertNull("It's working", s.untestedMainProvider())
        val listed = s.connect("Y", ProviderConfig.Kind.OpenAiCompat, "https://y.test/v1", "k", listOf(ListedModel("m2")))
        s.use(ModelRole.Main, listed.id, "m2", none)
        assertNull("Not from the list", s.untestedMainProvider())
    }

    /** The one who has already been modeled once more, skips the test: the list is kept, not covered by empty watch, and still "detected." */
    @Test
    fun savingUntestedAgainKeepsAnExistingModelList() {
        val s = store()
        val p = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", listOf(ListedModel("m1")))
        val again = s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k2", emptyList(), untested = true)
        assertEquals(p.id, again.id)
        assertEquals(listOf("m1"), again.models!!.map { it.id })
        assertFalse("The list that's been drawn up doesn't mean it's not undetected", again.savedUntested)
        assertEquals("k2", s.providerKey(p.id))
    }

    @Test
    fun modelsOfOneProviderShareOneKey() {
        val s = store()
        val p = connected(s, key = "k1")
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Light, p.id, "m2", none)
        s.updateProviderKey(p.id, "k2")
        assertEquals(listOf("k2", "k2"), s.list().map { s.apiKey(it.id) })
        s.modelFor(ModelRole.Main)
        assertEquals("k2", built.last().second)
        // There is only one copy of the Key file (saved according to the service provider)
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(File(tmp.root, "provider-keys.json").readText())
        assertEquals(setOf(p.id), (keys as kotlinx.serialization.json.JsonObject).keys)
    }

    @Test
    fun localServiceWithoutKeyHasNoKey() {
        val s = store()
        val p = s.connect("local", ProviderConfig.Kind.OpenAiCompat, "http://192.168.1.5:8000/v1", "", emptyList())
        assertFalse(s.hasKey(p.id))
    }

    @Test
    fun configsExposeCurrentList() {
        val s = store()
        s.saveAsMain(cfg("a"), "sk-a")
        assertEquals(s.list(), s.configs.value)
        assertEquals(1, s.configs.value.size)
    }

    // ---------- Delete service provider ----------

    @Test
    fun removeProviderDropsItsModelsAndKeyAndResetsItsRoles() {
        val s = store()
        val p = connected(s, key = "k1")
        s.save(cfg("other"), "sk-o")
        s.choose(ModelRole.Main, RoleChoice.Model("other"))
        s.use(ModelRole.Vision, p.id, "m2", none)
        s.use(ModelRole.Light, p.id, "m1", none)
        s.removeProvider(p.id)
        assertEquals(listOf("other"), s.list().map { it.id })
        assertEquals(RoleChoices(main = "other", vision = RoleChoice.Off, light = RoleChoice.SameAsMain), s.roles.value)
        assertNull(s.providerKey(p.id))
        assertEquals(listOf("P other"), s.providers.value.map { it.name })
        // Data consistency after restart
        val reopened = store()
        assertEquals(listOf("other"), reopened.list().map { it.id })
        assertEquals(s.roles.value, reopened.roles.value)
        assertNull(reopened.providerKey(p.id))
        assertEquals("sk-o", reopened.apiKey("other"))
    }

    @Test
    fun removingTheMainProviderLeavesMainUnsetAndKeepsOtherRoles() {
        val s = store()
        val a = connected(s, "A")
        val b = connected(s, "B")
        s.use(ModelRole.Main, a.id, "m1", none)
        s.use(ModelRole.Vision, b.id, "m1", none)
        s.removeProvider(a.id)
        assertNull(s.roles.value.main)
        assertEquals(b.id, s.configFor(ModelRole.Vision)?.providerId)
        // When you reopen, you don't think of the rest of the article as the main model
        assertNull(store().roles.value.main)
        assertEquals(b.id, store().configFor(ModelRole.Vision)?.providerId)
    }

    // ---------- Older version of the file ----------

    private fun enc(k: String): String = java.util.Base64.getEncoder().encodeToString(AesGcmKeyCipher { key }.encrypt(k.toByteArray()))

    private fun legacy(id: String, name: String, url: String, model: String, vision: Boolean = false) =
        """{"id":"$id","name":"$name","kind":"OpenAiCompat","baseUrl":"$url","model":"$model","toolCalls":true,"vision":$vision,""" +
            """"contextTokens":64000,"reasoning":false,"groundingVerified":false,"promptCaching":"implicit"}"""

    /** Older version of the file: only model configuration, Key is stored according to configuration id, and only explicitly specified roles are remembered. */
    private fun writeLegacyFiles(roles: String = """{"Main":"c2","Vision":"c3"}""") {
        File(tmp.root, "providers.json").writeText(
            """{"providers":[""" +
                legacy("c1", "DeepSeek", "https://api.deepseek.com", "deepseek-chat") + "," +
                legacy("c2", "DeepSeek", "https://api.deepseek.com/", "deepseek-reasoner") + "," +
                legacy("c3", "", "http://192.168.1.5:8000/v1", "local", vision = true) +
                """],"roles":$roles}""",
        )
        File(tmp.root, "provider-keys.json").writeText("""{"c1":"${enc("sk-ds")}","c2":"${enc("sk-ds")}","c3":"${enc("sk-local")}"}""")
    }

    @Test
    fun legacyConfigsAreGroupedIntoProvidersOnLoad() {
        writeLegacyFiles()
        val s = store()
        assertEquals(listOf("DeepSeek", "192.168.1.5"), s.providers.value.map { it.name })
        val ds = s.providers.value[0]
        val local = s.providers.value[1]
        assertNull("I haven't shown a model yet", ds.models)
        // Key is returned to the service provider
        assertEquals("sk-ds", s.providerKey(ds.id))
        assertEquals("sk-local", s.providerKey(local.id))
        // Remark visible; no one uses c1 to delete
        assertEquals(RoleChoices(main = "c2", vision = RoleChoice.Model("c3"), light = RoleChoice.SameAsMain), s.roles.value)
        assertEquals(listOf("c2", "c3"), s.list().map { it.id })
        assertEquals(listOf(ds.id, local.id), s.list().map { it.providerId })
        assertEquals("deepseek-reasoner", s.configFor(ModelRole.Main)?.model)
        s.modelFor(ModelRole.Vision)
        assertEquals("c3" to "sk-local", built.last().first.id to built.last().second)
        // Clear old Key by configuration of id
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(File(tmp.root, "provider-keys.json").readText())
        assertEquals(setOf(ds.id, local.id), (keys as kotlinx.serialization.json.JsonObject).keys)
    }

    @Test
    fun legacyDefaultsAreWrittenOutAsTheyWorked() {
        // No master model specified: at that time, it was using the first configuration; it was unable to read the map, so it was not used; it followed the master model lightly
        writeLegacyFiles(roles = "{}")
        val s = store()
        assertEquals(RoleChoices(main = "c1", vision = RoleChoice.Off, light = RoleChoice.SameAsMain), s.roles.value)
        assertEquals(listOf("c1"), s.list().map { it.id })
        assertTrue(File(tmp.root, "providers.json").readText().contains("\"uses\""))
    }

    @Test
    fun legacyMainThatCanSeeKeepsServingVision() {
        writeLegacyFiles(roles = """{"Main":"c3","Light":"c1"}""")
        val s = store()
        assertEquals(RoleChoices(main = "c3", vision = RoleChoice.SameAsMain, light = RoleChoice.Model("c1")), s.roles.value)
        assertEquals("c3", s.configFor(ModelRole.Vision)?.id)
        assertEquals(listOf("c1", "c3"), s.list().map { it.id })
    }

    @Test
    fun legacyRolesPointingToMissingConfigsFallBackToTheOldDefaults() {
        writeLegacyFiles(roles = """{"Main":"gone","Vision":"gone"}""")
        val s = store()
        assertEquals(RoleChoices(main = "c1", vision = RoleChoice.Off, light = RoleChoice.SameAsMain), s.roles.value)
    }

    @Test
    fun migrationRunsOnceAndRepeatsWithoutSideEffects() {
        writeLegacyFiles(roles = """{"Main":"c3"}""")
        val first = store()
        val providers = first.providers.value
        val configs = first.list()
        val roles = first.roles.value
        val configText = File(tmp.root, "providers.json").readText()
        val keyText = File(tmp.root, "provider-keys.json").readText()
        repeat(2) {
            val again = store()
            assertEquals(providers, again.providers.value)
            assertEquals(configs, again.list())
            assertEquals(roles, again.roles.value)
            assertEquals(configText, File(tmp.root, "providers.json").readText())
            assertEquals(keyText, File(tmp.root, "provider-keys.json").readText())
        }
    }

    @Test
    fun interruptedMigrationIsRedoneWithoutLosingKeys() {
        writeLegacyFiles()
        store()
        // Simulation Break: Profile back to old format, both new and old in Key files
        val migratedKeys = File(tmp.root, "provider-keys.json").readText()
        writeLegacyFiles()
        val legacyKeys = kotlinx.serialization.json.Json.parseToJsonElement(File(tmp.root, "provider-keys.json").readText())
            as kotlinx.serialization.json.JsonObject
        val newKeys = kotlinx.serialization.json.Json.parseToJsonElement(migratedKeys) as kotlinx.serialization.json.JsonObject
        File(tmp.root, "provider-keys.json").writeText(kotlinx.serialization.json.JsonObject(legacyKeys + newKeys).toString())
        val s = store()
        assertEquals(2, s.providers.value.size)
        assertEquals(listOf("sk-ds", "sk-local"), listOf("c2", "c3").map { s.apiKey(it) })
        val keys = kotlinx.serialization.json.Json.parseToJsonElement(File(tmp.root, "provider-keys.json").readText())
        assertEquals(s.providers.value.map { it.id }.toSet(), (keys as kotlinx.serialization.json.JsonObject).keys)
    }

    // ---------- Picture positioning has been verified ----------

    @Test
    fun groundingVerifiedFollowsTheVisionModelAndPersists() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        // Don't move without looking at the pattern
        s.setVisionGroundingVerified(true)
        assertFalse(s.list().single().capabilities.groundingVerified)
        s.use(ModelRole.Vision, p.id, "m2", none)
        s.setVisionGroundingVerified(true)
        assertTrue(s.configFor(ModelRole.Vision)!!.capabilities.groundingVerified)
        assertFalse(s.configFor(ModelRole.Main)!!.capabilities.groundingVerified)
        assertTrue(store().configFor(ModelRole.Vision)!!.capabilities.groundingVerified)
        // The main model was changed to the main model
        s.choose(ModelRole.Vision, RoleChoice.SameAsMain)
        assertFalse(s.configFor(ModelRole.Vision)!!.capabilities.groundingVerified)
        s.setVisionGroundingVerified(true)
        assertTrue(s.configFor(ModelRole.Main)!!.capabilities.groundingVerified)
    }

    @Test
    fun roleChoicesResolveAndValidate() {
        val r = RoleChoices(main = "a", vision = RoleChoice.SameAsMain, light = RoleChoice.Model("b"))
        assertEquals("a", r.resolve(ModelRole.Vision))
        assertEquals("b", r.resolve(ModelRole.Light))
        assertFalse(r.sameModel(ModelRole.Main, ModelRole.Light))
        assertTrue(r.sameModel(ModelRole.Main, ModelRole.Vision))
        assertTrue(RoleChoices(main = "a").sameModel(ModelRole.Main, ModelRole.Light))
        assertFalse(RoleChoices().sameModel(ModelRole.Main, ModelRole.Light))
        // The main model is a group: the main model is counted as the same when the lightweight model is used, and the model or other group selected by the lightweight model is not counted.
        assertTrue(RoleChoices(mainGroup = "g").sameModel(ModelRole.Main, ModelRole.Light))
        assertFalse(RoleChoices(mainGroup = "g", light = RoleChoice.Model("b")).sameModel(ModelRole.Main, ModelRole.Light))
        assertFalse(RoleChoices(mainGroup = "g", light = RoleChoice.Group("h")).sameModel(ModelRole.Main, ModelRole.Light))
        assertTrue(RoleChoices(mainGroup = "g", light = RoleChoice.Group("g")).sameModel(ModelRole.Main, ModelRole.Light))
        assertFalse(RoleChoices(main = "a", light = RoleChoice.Group("g")).sameModel(ModelRole.Main, ModelRole.Light))
        assertFalse(RoleChoices(mainGroup = "g").sameModel(ModelRole.Main, ModelRole.Vision))
        assertEquals(setOf("a", "b"), r.referenced)
        assertNull(RoleChoices().resolve(ModelRole.Light))
        assertNull(r.with(ModelRole.Light, RoleChoice.Off))
        assertNull(r.with(ModelRole.Main, RoleChoice.SameAsMain))
        assertEquals(RoleChoices(main = null, vision = RoleChoice.SameAsMain, light = RoleChoice.SameAsMain), r.keepOnly(emptySet()))
    }

    // ---------- Interface specified by model ----------

    private val chat = ModelEndpoint(ModelProtocol.ChatCompletions, "https://x.test/openai/v1", "reasoning_content")
    private val messages = ModelEndpoint(ModelProtocol.Messages, "https://x.test/anthropic/v1")
    private val generate = ModelEndpoint(ModelProtocol.GenerateContent, "https://x.test/google/v1beta")
    private val responses = ModelEndpoint(ModelProtocol.Responses, "https://x.test/openai/v1/")

    @Test
    fun perModelEndpointsPersistWithTheList() {
        val s = store()
        val listed = listOf(
            ListedModel("a", endpoint = chat), ListedModel("b", endpoint = messages), ListedModel("c", endpoint = generate),
            ListedModel("r", endpoint = responses), ListedModel("u", unsupportedApis = listOf("realtime")), ListedModel("plain"),
        )
        s.connect("X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k", listed)
        assertEquals(listed, store().providers.value.single().models)
    }

    @Test
    fun eachModelIsBuiltWithTheEndpointItsListingNamed() = runTest {
        val s = store()
        val p = s.connect(
            "X", ProviderConfig.Kind.OpenAiCompat, "https://x.test/v1", "k",
            listOf(ListedModel("a", endpoint = chat), ListedModel("b", endpoint = messages), ListedModel("plain")),
        )
        s.use(ModelRole.Main, p.id, "b", none)
        s.use(ModelRole.Light, p.id, "plain", none)
        store().modelFor(ModelRole.Main)
        store().modelFor(ModelRole.Light)
        assertEquals(listOf(messages, null), endpoints)
        assertEquals(listOf("k", "k"), built.map { it.second })
        // Relist, change address, next model
        val moved = messages.copy(baseUrl = "https://y.test/anthropic/v1")
        s.rememberModels(p.id, listOf(ListedModel("b", endpoint = moved)))
        s.modelFor(ModelRole.Main)
        assertEquals(moved, endpoints.last())
    }

    @Test
    fun adapterAndBaseUrlFollowTheProtocolWithoutRepeatingTheVersionPath() {
        val c = cfg("1")
        assertEquals(ProviderConfig.Kind.OpenAiCompat to "https://example.test/v1", ProviderStore.adapterFor(c, null))
        assertEquals(ProviderConfig.Kind.OpenAiCompat to "https://x.test/openai/v1", ProviderStore.adapterFor(c, chat))
        assertEquals(ProviderConfig.Kind.Anthropic to "https://x.test/anthropic", ProviderStore.adapterFor(c, messages))
        assertEquals(ProviderConfig.Kind.Gemini to "https://x.test/google", ProviderStore.adapterFor(c, generate))
        assertEquals(ProviderConfig.Kind.OpenAiResponses to "https://x.test/openai/v1", ProviderStore.adapterFor(c, responses))
        val anthropicConfig = c.copy(kind = ProviderConfig.Kind.Anthropic, baseUrl = "https://api.anthropic.com")
        assertEquals(ProviderConfig.Kind.Anthropic to "https://api.anthropic.com", ProviderStore.adapterFor(anthropicConfig, null))
    }

    // ---------- Request header ----------

    /** Declared the service provider of the session header: the model built in the same conversation will have the same session number, and it will be changed when the conversation is changed; User-Agent will be included in each one. */
    @Test
    fun sessionHeaderIsStableWithinAConversationAndDiffersAcross() {
        val s = store()
        val p = s.connect("Go", ProviderConfig.Kind.OpenAiCompat, "https://go.test/v1", "k", listOf(ListedModel("m1")), sessionHeader = "x-test-session")
        s.use(ModelRole.Main, p.id, "m1", none)
        val a = ModelSession.of("conv-a")
        s.modelFor(ModelRole.Main, a); s.modelFor(ModelRole.Light, a); s.modelFor(ModelRole.Main, ModelSession.of("conv-b"))
        val sent = setups.map { it.headers["x-test-session"] }
        assertEquals(listOf(a.id, a.id, ModelSession.of("conv-b").id), sent)
        assertTrue(sent[0] != sent[2])
        assertTrue(setups.all { it.headers["User-Agent"] == "ULTRON-PRO/1.2.3" })
    }

    /** The list points the model to Responses (only models of this protocol are mentioned under the same service provider): the real Responses adapter still has the client ID and session number. */
    @Test
    fun responsesRoutedModelCarriesTheSessionHeader() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
        try {
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val responsesBase = server.url("/v1").toString()
            val listed = ListedModel("r-only", endpoint = ModelEndpoint(ModelProtocol.Responses, responsesBase))
            val p = s.connect("Go", ProviderConfig.Kind.OpenAiCompat, "https://go.test/v1", "k", listOf(listed), sessionHeader = "x-test-session")
            s.use(ModelRole.Main, p.id, "r-only", none)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"))
            val session = ModelSession.of("conv-a")
            s.modelFor(ModelRole.Main, session)!!.complete("s", emptyList(), emptyList())
            val req = server.takeRequest()
            assertEquals("/v1/responses", req.path)
            assertEquals("ULTRON-PRO/1.2.3", req.getHeader("User-Agent"))
            assertEquals(session.id, req.getHeader("x-test-session"))
            assertEquals("Bearer k", req.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    /** No need to declare the session header: each service provider gets the session number of the session as `prompt_cache_key` when building the model. The main model, lightweight and backup are the same as the same session, and they can be changed when changing the session. */
    @Test
    fun promptCacheKeyFollowsTheConversationForEveryProvider() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val a = ModelSession.of("conv-a")
        s.modelFor(ModelRole.Main, a); s.modelFor(ModelRole.Light, a); s.modelFor(ModelRole.Main, ModelSession.of("conv-b"))
        assertEquals(listOf(a.id, a.id, ModelSession.of("conv-b").id), setups.map { it.promptCacheKey })
    }

    @Test
    fun noSessionHeaderForProvidersThatDoNotDeclareIt() {
        val s = store()
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.modelFor(ModelRole.Main, ModelSession.of("conv-a"))
        assertEquals(mapOf("User-Agent" to "ULTRON-PRO/1.2.3"), setups.single().headers)
    }

    /** The session header is saved with the service provider; if it is saved in the old version (without this item), fill it in with the default address that matches the address, and the default address will be brought. */
    @Test
    fun sessionHeaderPersistsAndIsFilledFromThePresetForOldFiles() {
        val goUrl = ProviderPresets.all.first { it.sessionHeader != null }
        val s = store()
        val p = s.connect(goUrl.label, goUrl.kind, goUrl.baseUrl, "k", emptyList())
        assertEquals(goUrl.sessionHeader, p.sessionHeader)
        assertEquals(goUrl.sessionHeader, store().provider(p.id)?.sessionHeader)
        val f = File(tmp.root, "providers.json")
        f.writeText(f.readText().replace(",\"sessionHeader\":\"${goUrl.sessionHeader}\"", ""))
        assertFalse(f.readText().contains("sessionHeader"))
        assertEquals(goUrl.sessionHeader, store().provider(p.id)?.sessionHeader)
        assertTrue("written back", f.readText().contains("sessionHeader"))
    }

    /** Trial call to the real adapter: session header with client identification and declaration, and a trial tool; the tool call is passed only after the tool call is returned, and the server-side error report is brought back unchanged. */
    @Test
    fun probeGoesThroughTheRealAdapterWithHeaders() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
        try {
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val url = server.url("/v1").toString()
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function",""" +
                    """"function":{"name":"get_time","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""",
            ))
            assertEquals(ProbeResult.ToolCalled, s.probe(ProviderConfig.Kind.OpenAiCompat, url, "sk", "x-test-session", "m", null, none))
            val req = server.takeRequest()
            assertEquals("/v1/chat/completions", req.path)
            assertEquals("ULTRON-PRO/1.2.3", req.getHeader("User-Agent"))
            assertTrue(req.getHeader("x-test-session").orEmpty().isNotEmpty())
            assertEquals("Bearer sk", req.getHeader("Authorization"))
            val body = req.body.readUtf8()
            assertTrue(body, body.contains("\"tools\"") && body.contains("get_time"))
            assertFalse("Chat Completions does not give response limit", body.contains("max_tokens"))

            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(400).setBody("""{"error":{"type":"MissingSessionID"}}"""))
            val e = s.probe(ProviderConfig.Kind.OpenAiCompat, url, "sk", null, "m", null, none) as ProbeResult.Failed
            assertTrue(e.error.message.orEmpty(), e.error.message.orEmpty().contains("MissingSessionID"))
            assertNull(server.takeRequest().getHeader("x-test-session"))

            // Responses does not give a reply upper limit; the function call will be passed even if it is returned
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.output_item.done\",\"item\":{\"type\":\"function_call\",\"call_id\":\"c1\",\"name\":\"get_time\",\"arguments\":\"{}\"}}\n\n" +
                    "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n",
            ))
            assertEquals(ProbeResult.ToolCalled, s.probe(ProviderConfig.Kind.OpenAiResponses, url, "sk", null, "m", null, none))
            val responses = server.takeRequest()
            assertEquals("/v1/responses", responses.path)
            assertEquals("ULTRON-PRO/1.2.3", responses.getHeader("User-Agent"))
            val responsesBody = responses.body.readUtf8()
            assertFalse(responsesBody.contains("max_output_tokens"))
            assertTrue(responsesBody.contains("get_time"))
        } finally {
            server.shutdown()
        }
    }

    /** The interface is connected and the model only replies without calling the tool: it is not a failure, but it must be distinguished. */
    @Test
    fun probeThatGetsOnlyTextReportsNoToolCall() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
        try {
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"choices":[{"message":{"role":"assistant","content":"It is noon."},"finish_reason":"stop"}]}"""))
            assertEquals(ProbeResult.NoToolCall, s.probe(ProviderConfig.Kind.OpenAiCompat, server.url("/v1").toString(), "sk", null, "m", null, none))
        } finally {
            server.shutdown()
        }
    }

    /** The upper limit of the reply to Messages is left enough for one tool call (16 tokens cannot be accommodated). */
    @Test
    fun probeLeavesRoomForAToolCall() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
        try {
            val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"content":[{"type":"tool_use","id":"t1","name":"get_time","input":{}}],"stop_reason":"tool_use","usage":{"input_tokens":1,"output_tokens":1}}""",
            ))
            assertEquals(ProbeResult.ToolCalled, s.probe(ProviderConfig.Kind.Anthropic, server.url("/").toString(), "sk", null, "m", null, none))
            val body = server.takeRequest().body.readUtf8()
            assertTrue(body, body.contains("\"max_tokens\":1024"))
            assertTrue(body.contains("get_time"))
        } finally {
            server.shutdown()
        }
    }

    // ---------- Usage ----------

    @Test
    fun everyModelHandedOutIsMeteredUnderTheRoleItWasAskedFor() = runTest {
        val seen = mutableListOf<Pair<UsageSource, Usage?>>()
        val s = ProviderStore(tmp.root, AesGcmKeyCipher { key }, usage = { src, u -> seen += src to u }) { cfg, _, _, _ -> FakeModel(cfg.capabilities) }
        val p = connected(s, name = "Ace")
        s.use(ModelRole.Main, p.id, "m1", none)
        s.choose(ModelRole.Vision, RoleChoice.SameAsMain)
        s.use(ModelRole.Light, p.id, "m2", none)
        s.modelFor(ModelRole.Main)!!.complete("s", emptyList(), emptyList())
        s.modelFor(ModelRole.Vision)!!.complete("s", emptyList(), emptyList())
        s.modelFor(ModelRole.Light)!!.complete("s", emptyList(), emptyList())
        assertEquals(
            listOf(
                UsageSource(p.id, "Ace", "m1", UsagePurpose.Main),
                UsageSource(p.id, "Ace", "m1", UsagePurpose.Vision),
                UsageSource(p.id, "Ace", "m2", UsagePurpose.Light),
            ),
            seen.map { it.first },
        )
        assertEquals(Usage(3, 2), seen.first().second)
    }

    /** Active budget: kept in real books and checked from it for current usage. */
    private class Budgets(dir: File) {
        var clock = java.time.Instant.parse("2026-11-10T04:00:00Z").toEpochMilli()
        val ledger = UsageLedger(File(dir, "usage.json"), now = { clock }, flushDelayMs = 60_000, zone = { java.time.ZoneOffset.UTC })
        var proactiveLimit = ProactiveBudget.DEFAULT_DAILY_LIMIT
    }

    private fun budgeted(b: Budgets) = ProviderStore(
        tmp.root, AesGcmKeyCipher { key }, usage = b.ledger,
        proactiveUsage = b.ledger::proactiveTokensToday, proactiveLimit = { b.proactiveLimit },
        proactiveCalls = b.ledger::proactiveCallsToday,
    ) { cfg, _, _, _ -> FakeModel(cfg.capabilities) }

    @Test fun proactiveCallIsRecordedAsProactiveUnderTheMainConfig() = runTest {
        val b = Budgets(tmp.newFolder())
        val s = budgeted(b)
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.proactiveModel()!!.complete("s", emptyList(), emptyList())

        assertEquals(5L, b.ledger.proactiveTokensToday())
        val proactive = b.ledger.snapshot().rows.single { it.key.purpose == UsagePurpose.Proactive }
        assertEquals("The lightweight master model is recorded under the configuration name of the main model", UsageKey(p.id, "m1", UsagePurpose.Proactive), proactive.key)
    }

    @Test fun exhaustedProactiveBudgetRefusesOnlyProactiveCalls() = runTest {
        val b = Budgets(tmp.newFolder())
        val s = budgeted(b)
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        s.use(ModelRole.Light, p.id, "m2", none)
        b.proactiveLimit = 10_000
        // The other one's active capacity is also included in the same budget
        b.ledger.record(UsageSource("other", "O", "x", UsagePurpose.Proactive), Usage(10_000, 0))
        val before = b.ledger.snapshot()

        try {
            s.proactiveModel()!!.complete("s", emptyList(), emptyList())
            fail("The initiative is out of budget today")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertEquals(10_000L, e.limit)
            assertEquals(10_000L, e.used)
        }
        assertEquals("Do not remember any calls that do not exist when rejecting", before, b.ledger.snapshot())

        s.modelFor(ModelRole.Main)!!.complete("s", emptyList(), emptyList())
        assertEquals("Main model calls as usual", 5L, b.ledger.snapshot().rows.single { it.key.purpose == UsagePurpose.Main }.counts.let { it.input + it.output })

        // Restored the next day
        b.clock += 24 * UsageLedger.HOUR_MS
        s.proactiveModel()!!.complete("s", emptyList(), emptyList())
        assertEquals("The lightweight model is selected", "m2", b.ledger.snapshot().rows.last { it.key.purpose == UsagePurpose.Proactive && it.key.providerId == p.id }.key.model)
    }

    /** When the service provider does not report the usage, the number of Tokens will not increase and will stop based on the upper limit of the number of requests (the default is 800 times when 200,000 Tokens are used); the call of the main model is not affected. */
    @Test fun proactiveCallsStopAtTheDailyCallLimitWhenNoUsageIsReported() = runTest {
        val b = Budgets(tmp.newFolder())
        val s = budgeted(b)
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val cap = ProactiveBudget.callLimit(b.proactiveLimit)
        assertEquals(800L, cap)
        repeat(cap.toInt()) {
            b.ledger.record(UsageSource(p.id, "P", "m1", UsagePurpose.Proactive), null)
        }
        assertEquals(0L, b.ledger.proactiveTokensToday())
        assertEquals(cap, b.ledger.proactiveCallsToday())

        try {
            s.proactiveModel()!!.complete("s", emptyList(), emptyList())
            fail("Active capacity today reached the limit")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertTrue(e.byCalls)
        }
        s.modelFor(ModelRole.Main)!!.complete("s", emptyList(), emptyList())
    }

    /**
     * When there is only the last request quota left, the adapter will send another request in the same call (here is the Responses service that does not recognize the include parameter: after 400, remove the parameter and resend):
     * If not issued, the number of times will stop at the upper limit; the one that has been issued will be recorded as it is. Real adapters and ledgers are used.
     */
    @Test fun proactiveRetryInsideOneCallStopsAtTheCallLimit() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer().also { it.start() }
        try {
            val b = Budgets(tmp.newFolder())
            val s = ProviderStore(
                tmp.root, AesGcmKeyCipher { key }, usage = b.ledger,
                proactiveUsage = b.ledger::proactiveTokensToday, proactiveLimit = { b.proactiveLimit },
                proactiveCalls = b.ledger::proactiveCallsToday,
            )
            val listed = ListedModel("r-only", endpoint = ModelEndpoint(ModelProtocol.Responses, server.url("/v1").toString()))
            val p = s.connect("Go", ProviderConfig.Kind.OpenAiCompat, "https://go.test/v1", "k", listOf(listed))
            s.use(ModelRole.Main, p.id, "r-only", none)
            val cap = ProactiveBudget.callLimit(b.proactiveLimit)
            repeat(cap.toInt() - 1) { b.ledger.record(UsageSource(p.id, "Go", "r-only", UsagePurpose.Proactive), null) }
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(400)
                .setBody("""{"error":{"param":"include","message":"reasoning.encrypted_content unsupported"}}"""))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n"))
            try {
                s.proactiveModel()!!.complete("s", emptyList(), emptyList())
                fail("Only one request, the request that was reissued, should not have been sent")
            } catch (e: ModelError.ProactiveBudgetExceeded) {
                assertTrue(e.byCalls)
            }
            assertEquals(1, server.requestCount)
            assertEquals(cap, b.ledger.proactiveCallsToday())
        } finally {
            server.shutdown()
        }
    }

    /** Stop by itself when the judgment reaches 80% (in TriageRunner); direct active ability calls can still use the entire copy. */
    @Test fun directProactiveCallsMayUseTheWholeBudgetPastTheTriageShare() = runTest {
        val b = Budgets(tmp.newFolder())
        val s = budgeted(b)
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        val src = UsageSource(p.id, "P", "m1", UsagePurpose.Proactive)
        b.ledger.record(src, Usage(ProactiveBudget.triageShare(b.proactiveLimit).toInt(), 0))
        repeat(ProactiveBudget.triageShare(ProactiveBudget.callLimit(b.proactiveLimit)).toInt() - 1) { b.ledger.record(src, null) }
        assertEquals(ProactiveBudget.Limit.Tokens,
            ProactiveBudget.triageExhausted(b.ledger.proactiveTokensToday(), b.ledger.proactiveCallsToday(), b.proactiveLimit))
        s.proactiveModel()!!.complete("s", emptyList(), emptyList())
    }

    /** The upper limit of requests follows the upper limit of Token: after raising the upper limit of Token, service providers that do not report usage will not stop at 200 times. */
    @Test fun raisingTheTokenLimitRaisesTheDerivedCallLimit() = runTest {
        val b = Budgets(tmp.newFolder())
        b.proactiveLimit = 50_000
        val s = budgeted(b)
        val p = connected(s)
        s.use(ModelRole.Main, p.id, "m1", none)
        repeat(200) { b.ledger.record(UsageSource(p.id, "P", "m1", UsagePurpose.Proactive), null) }
        try {
            s.proactiveModel()!!.complete("s", emptyList(), emptyList())
            fail("5 10,000 Token requests the upper limit of 200 times")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertTrue(e.byCalls)
            assertEquals(200L, e.limit)
        }
        b.proactiveLimit = 2_000_000
        s.proactiveModel()!!.complete("s", emptyList(), emptyList())
        repeat((8_000 - b.ledger.proactiveCallsToday()).toInt()) { b.ledger.record(UsageSource(p.id, "P", "m1", UsagePurpose.Proactive), null) }
        assertEquals(8_000L, b.ledger.proactiveCallsToday())
        try {
            s.proactiveModel()!!.complete("s", emptyList(), emptyList())
            fail("200 10,000 Token is requested maximum 8000 times")
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            assertEquals(8_000L, e.limit)
        }
    }

    @Test fun proactiveModelIsNullWithoutAnyModel() {
        assertNull(budgeted(Budgets(tmp.newFolder())).proactiveModel())
    }

    /** Active ability model: The response is limited to a short time; if the service provider specifies the gear, take the lowest gear, and if it is not specified, the gear selected for this purpose will be used; other than active abilities will not be affected. */
    @Test fun proactiveModelIsBuiltWithACapAndTheLowestDeclaredEffort() {
        val s = store()
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k", listOf(
            ListedModel("m1", reasoningEfforts = listOf("high", "low", "minimal", "weird")),
            ListedModel("m2"),
        ))
        s.use(ModelRole.Main, p.id, "m1", none)
        assertTrue(s.setReasoningEffort(ModelRole.Main, "high"))
        s.proactiveModel()
        assertEquals("minimal", setups.last().reasoningEffort)
        assertEquals(ProactiveModelSetup.CAP_THINKING, setups.last().maxOutputTokens)
        // Which one of the requests was brought to the modeling setup: the response is long (and then summarized) without a ceiling, and the slot is lowest
        for (call in listOf(ProactiveCall.Notes, ProactiveCall.Day, ProactiveCall.Span)) {
            s.proactiveTargeted(call)
            assertNull(call.name, setups.last().maxOutputTokens)
            assertEquals("minimal", setups.last().reasoningEffort)
        }
        s.proactiveTargeted(ProactiveCall.Learn)
        assertEquals(ProactiveModelSetup.CAP_THINKING, setups.last().maxOutputTokens)
        s.modelFor(ModelRole.Main)
        assertEquals("User Job-based Selection", "high", setups.last().reasoningEffort)
        assertNull(setups.last().maxOutputTokens)
        assertEquals(TriageTargetOf(p.id, "P", "m1"), s.proactiveTarget())

        // The lightweight model was selected separately for m2: no guess, no slot
        s.use(ModelRole.Light, p.id, "m2", none)
        s.proactiveModel()
        assertNull(setups.last().reasoningEffort)
        assertEquals(TriageTargetOf(p.id, "P", "m2"), s.proactiveTarget())
    }

    @Test fun proactiveCapIsSmallOnlyWhenThinkingIsOff() {
        val short = ProactiveCall.Triage
        val listed = ReasoningOptions(listOf("none", "low", "high"), fromProvider = true)
        assertEquals("none" to ProactiveModelSetup.CAP, ProactiveModelSetup.of(ProviderConfig.Kind.Gemini, listed, "high", short))
        assertEquals(null to ProactiveModelSetup.CAP, ProactiveModelSetup.of(ProviderConfig.Kind.Anthropic, null, null, short))
        assertEquals(null to ProactiveModelSetup.CAP_THINKING, ProactiveModelSetup.of(ProviderConfig.Kind.Gemini, null, null, short))
        val guessed = ReasoningOptions(listOf("none", "low"), fromProvider = false)
        assertEquals("We're not guessing", "high" to ProactiveModelSetup.CAP_THINKING, ProactiveModelSetup.of(ProviderConfig.Kind.OpenAiResponses, guessed, "high", short))
        assertNull(ProactiveModelSetup.lowestDeclared(ReasoningOptions(listOf("ultra"), fromProvider = true)))
        assertEquals(ProactiveModelSetup.CAP, ProactiveModelSetup.of(ProviderConfig.Kind.Anthropic, null, null, ProactiveCall.Learn).second)
    }

    // The responses summarized in the subparagraphs, the day, week and month are a dozen words and a hundred words each: no ceiling (no matter what agreement is open, no matter what agreement is taken) and defaults with adapters, as is the case for ordinary tasks.
    // Short caps only for determination and generalization; it must be available for a full set of decisions (8, the longest reason for each sentence)
    @Test fun longProactiveCallsAreNotCapped() {
        val listed = ReasoningOptions(listOf("none", "low", "high"), fromProvider = true)
        for (call in listOf(ProactiveCall.Notes, ProactiveCall.Day, ProactiveCall.Span)) {
            assertTrue(call.long)
            assertEquals("none" to null, ProactiveModelSetup.of(ProviderConfig.Kind.Gemini, listed, "high", call))
            assertEquals(null to null, ProactiveModelSetup.of(ProviderConfig.Kind.Anthropic, null, null, call))
            assertEquals("high" to null, ProactiveModelSetup.of(ProviderConfig.Kind.Anthropic, null, "high", call))
        }
        assertFalse(ProactiveCall.Triage.long || ProactiveCall.Learn.long)
        val fullBatch = com.wangzan101.ultronpro.core.proactive.NoticeTriage.MAX_BATCH * (com.wangzan101.ultronpro.core.proactive.NoticeTriage.REASON_MAX + 60)
        assertTrue("A full set of decisions can be put down", ProactiveModelSetup.CAP >= fullBatch * 3 / 2)
    }

    @Test fun proactiveTargetIsNullWithoutAnyModel() {
        assertNull(store().proactiveTarget())
    }

    // The target and the model are the same reading configuration: the target given is the configuration used to build the model
    @Test fun proactiveTargetedModelIsBuiltFromTheTargetItNames() {
        val s = store()
        assertNull(s.proactiveTargeted(ProactiveCall.Triage))
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k", listOf(ListedModel("m1"), ListedModel("m2")))
        s.use(ModelRole.Main, p.id, "m1", none)
        val main = s.proactiveTargeted(ProactiveCall.Triage)!!
        assertEquals(TriageTargetOf(p.id, "P", "m1"), main.target)
        assertEquals(main.target.providerId to main.target.model, built.last().first.providerId to built.last().first.model)
        s.use(ModelRole.Light, p.id, "m2", none)
        val light = s.proactiveTargeted(ProactiveCall.Triage)!!
        assertEquals(TriageTargetOf(p.id, "P", "m2"), light.target)
        assertEquals("m2", built.last().first.model)
        assertEquals(s.proactiveTarget(), light.target)
    }

    @Test fun geminiDeveloperApiKeyOnlyUsesValidGeminiProviderAndPrefersMain() {
        val s = store()
        assertNull(s.geminiDeveloperApiKey())

        val openAi = s.connect(
            "OpenAI", ProviderConfig.Kind.OpenAiCompat, "https://api.openai.com/v1",
            "sk-openai-key", listOf(ListedModel("gpt-5")),
        )
        val anthropic = s.connect(
            "Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com",
            "sk-ant-key", listOf(ListedModel("claude-sonnet-4-5")),
        )
        assertTrue(s.use(ModelRole.Main, openAi.id, "gpt-5", none))
        assertNull(s.geminiDeveloperApiKey())

        s.connect(
            "Gemini Whitespace", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza bad key", listOf(ListedModel("gemini-2.5-flash")),
        )
        s.connect(
            "Gemini Blank", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "   ", listOf(ListedModel("gemini-2.5-flash")),
        )
        assertNull(s.geminiDeveloperApiKey())

        val gemFirst = s.connect(
            "Gemini First", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "  AIza-first  ", listOf(ListedModel("gemini-2.5-flash")),
        )
        val gemMain = s.connect(
            "Gemini Main", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-main", listOf(ListedModel("gemini-2.5-pro")),
        )
        assertEquals("AIza-first", s.geminiDeveloperApiKey())

        assertTrue(s.use(ModelRole.Main, gemMain.id, "gemini-2.5-pro", none))
        assertEquals("AIza-main", s.geminiDeveloperApiKey())

        assertTrue(s.use(ModelRole.Main, anthropic.id, "claude-sonnet-4-5", none))
        assertEquals("AIza-first", s.geminiDeveloperApiKey())

        s.removeProvider(gemFirst.id)
        s.removeProvider(gemMain.id)
        assertNull(s.geminiDeveloperApiKey())
    }

    /** Sets the page with the "first, second" comma and spaces, and the text that you can paste, or the line change: it's all just a single loan. */
    @Test fun geminiDeveloperApiKeyTakesOneKeyFromAMultiKeyProvider() {
        val s = store()
        val gem = s.connect(
            "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-1, AIza-2, AIza-3", listOf(ListedModel("gemini-2.5-flash")),
        )
        assertTrue(s.use(ModelRole.Main, gem.id, "gemini-2.5-flash", none))
        assertEquals("AIza-1", s.geminiDeveloperApiKey())
        assertEquals(listOf("AIza-1", "AIza-2", "AIza-3"), s.providerKeys(gem.id))

        val multiline = s.connect(
            "Gemini Multiline", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "AIza-a\nAIza-b", listOf(ListedModel("gemini-2.5-pro")),
        )
        assertTrue(s.use(ModelRole.Main, multiline.id, "gemini-2.5-pro", none))
        assertEquals("AIza-a", s.geminiDeveloperApiKey())
    }

    @Test fun googleGroundingAvailabilityFollowsMainModelProviderKind() {
        val s = store()
        assertEquals(GroundingStatus(available = false, providerName = null), s.groundingStatus())
        assertNull(s.googleGroundingSearch())

        val gemini = s.connect(
            "Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "gem-key", listOf(ListedModel("gemini-2.5-flash")),
        )
        assertTrue(s.use(ModelRole.Main, gemini.id, "gemini-2.5-flash", none))
        assertEquals(GroundingStatus(available = true, providerName = "Gemini"), s.groundingStatus())
        assertTrue(s.googleGroundingSearch() is GoogleGroundingSearch)

        val gemNoKey = s.connect(
            "Gemini Empty", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com",
            "", listOf(ListedModel("gemini-2.5-flash")),
        )
        assertTrue(s.use(ModelRole.Main, gemNoKey.id, "gemini-2.5-flash", none))
        assertEquals(GroundingStatus(available = false, providerName = "Gemini Empty"), s.groundingStatus())
        assertNull(s.googleGroundingSearch())

        val local = s.connect(
            "LM Studio", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:1234/v1",
            "local-key", listOf(ListedModel("qwen-local")),
        )
        assertTrue(s.use(ModelRole.Main, local.id, "qwen-local", none))
        assertEquals(GroundingStatus(available = false, providerName = "LM Studio"), s.groundingStatus())
        assertNull(s.googleGroundingSearch())

        val anthropic = s.connect(
            "Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com",
            "sk-ant", listOf(ListedModel("claude-sonnet-4-6")),
        )
        assertTrue(s.use(ModelRole.Main, anthropic.id, "claude-sonnet-4-6", none))
        assertEquals(GroundingStatus(available = false, providerName = "Anthropic"), s.groundingStatus())
        assertNull(s.googleGroundingSearch())

        val responses = s.connect(
            "OpenAI Responses", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1",
            "sk-oai", listOf(ListedModel("gpt-5")),
        )
        assertTrue(s.use(ModelRole.Main, responses.id, "gpt-5", none))
        assertEquals(GroundingStatus(available = false, providerName = "OpenAI Responses"), s.groundingStatus())
        assertNull(s.googleGroundingSearch())
    }

    @Test fun googleGroundingSearchExecutesGeminiRequestAndSessionHeadersAgainstMockServer() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val dir = tmp.newFolder("grounding-gem")
            val s = ProviderStore(dir, AesGcmKeyCipher { key }, userAgent = "ULTRON-PRO/1.2.3")
            val base = server.url("/").toString().trimEnd('/')
            val p = s.connect(
                "Gemini", ProviderConfig.Kind.Gemini, base, "gem-secret",
                listOf(ListedModel("gemini-2.5-flash")), sessionHeader = "x-test-session",
            )
            assertTrue(s.use(ModelRole.Main, p.id, "gemini-2.5-flash", none))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"candidates":[{"content":{"parts":[{"text":"Sunny in Tokyo."}]},"groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://example.com/wx","title":"Tokyo Weather"}}],"groundingSupports":[{"segment":{"text":"Sunny in Tokyo."},"groundingChunkIndices":[0]}]}}]}""",
                ),
            )
            val result = s.googleGroundingSearch(ModelSession.of("conv-g"))!!.search("tokyo weather", 3)
            val success = result as WebSearchResult.Success
            assertEquals(1, success.hits.size)
            assertEquals("Tokyo Weather", success.hits[0].title)
            assertEquals("https://example.com/wx", success.hits[0].url)

            val req = server.takeRequest()
            assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", req.path)
            assertEquals("gem-secret", req.getHeader("x-goog-api-key"))
            assertEquals("ULTRON-PRO/1.2.3", req.getHeader("User-Agent"))
            assertEquals(ModelSession.of("conv-g").id, req.getHeader("x-test-session"))
            assertTrue(req.body.readUtf8().contains("googleSearch"))
        } finally {
            server.shutdown()
        }
    }

    @Suppress("TestFunctionName")
    private fun TriageTargetOf(id: String, name: String, model: String) = com.wangzan101.ultronpro.core.proactive.TriageTarget(id, name, model)

    private class FakeModel(override val capabilities: Capabilities) : ChatModel {
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            ModelReply(emptyList(), StopReason.EndTurn, Usage(3, 2))
    }
}
