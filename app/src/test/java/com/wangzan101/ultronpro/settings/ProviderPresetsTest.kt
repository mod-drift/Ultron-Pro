package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ui.models.AddForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderPresetsTest {
    @get:Rule val texts = ChineseTexts()

    private fun preset(label: String) = ProviderPresets.all.single { it.label == label }

    /** The address and name are not repeated (default is determined by address); all cloud servers use https, and plain text http is only for running on your own machine. */
    @Test fun urlsAreUniqueAndOnlySelfHostedUsePlainHttp() {
        val withUrl = ProviderPresets.all.filter { it.baseUrl.isNotEmpty() }
        assertEquals(withUrl.size, withUrl.map { it.baseUrl }.distinct().size)
        assertEquals(ProviderPresets.all.size, ProviderPresets.all.map { it.label }.distinct().size)
        withUrl.forEach { p ->
            if (p.selfHosted) assertTrue(p.label, p.baseUrl.startsWith("http://127.0.0.1:"))
            else assertTrue(p.label, p.baseUrl.startsWith("https://"))
            assertEquals(p, ProviderPresets.forBaseUrl(p.baseUrl))
        }
    }

    /** Service run by yourself: the address can be changed, the Key can be left blank, and the name still uses the default name; the default cloud address cannot be changed, and the Key is required. */
    @Test fun selfHostedPresetsHaveEditableUrlAndOptionalKey() {
        val ollama = AddForm.of(preset("Ollama")).copy(baseUrl = "http://192.168.1.20:11434/v1")
        assertTrue(ollama.urlEditable)
        assertFalse(ollama.keyRequired)
        assertTrue("Key can be tested without filling in", ollama.canTest)
        assertEquals("Ollama", ollama.providerName)
        val openAi = AddForm.of(preset("OpenAI"))
        assertFalse(openAi.urlEditable)
        assertTrue(openAi.keyRequired)
        assertFalse(openAi.canTest)
        assertTrue(openAi.copy(apiKey = "sk").canTest)
    }

    /** If the host name matches, you can identify it (regardless of the path); services you run yourself and unrecognized addresses are not counted. */
    @Test fun presetByHost() {
        assertEquals("Gemini", ProviderPresets.forHost("https://generativelanguage.googleapis.com")?.label)
        assertEquals("Gemini", ProviderPresets.forHost(" https://generativelanguage.googleapis.com/v1beta/openai/ ")?.label)
        assertEquals("Anthropic", ProviderPresets.forHost("https://api.anthropic.com/v1")?.label)
        assertEquals("OpenAI", ProviderPresets.forHost("https://api.openai.com")?.label)
        assertEquals("DeepSeek", ProviderPresets.forHost("https://api.deepseek.com/v1")?.label)
        assertEquals("Thinking", ProviderPresets.forHost("https://open.bigmodel.cn/api/paas/v4")?.label)
        assertEquals("Thinkbook Coding Plan", ProviderPresets.forHost("https://open.bigmodel.cn/api/coding/paas/v4")?.label)
        assertNull(ProviderPresets.forHost("https://models.example.com/v1"))
        assertNull(ProviderPresets.forHost("http://127.0.0.1:11434/v1"))
        assertNull(ProviderPresets.forHost("not a url"))
        // Every preset with an address, not a run by itself, recognizes itself
        ProviderPresets.all.filter { it.baseUrl.isNotEmpty() && !it.selfHosted }.forEach {
            assertEquals(it.label, ProviderPresets.forHost(it.baseUrl)?.label)
        }
    }

    /** The DeepSeek's V4 is both of the settings of the 1M: window which compresses the frequent prefixing of the prefix when the old default 64k is used, and the prefix cache whole is disabled. */
    @Test fun deepSeekPresetUsesTheFullWindow() {
        val deepseek = preset("DeepSeek")
        assertEquals(1_000_000, deepseek.capabilities.contextTokens)
        assertFalse(deepseek.capabilities.vision)
    }

    /** Preset thought slots are only from official documents: reasoning_effort may be none/low/high/max, with no preset name. */
    @Test fun reasoningLevelsAreCuratedAndOfficialOnly() {
        assertEquals(listOf("none", "low", "high", "max"), preset("DeepSeek").reasoningLevels)
        // No unverified shop is preset and no interface is available (see ReasoningOptions)
        ProviderPresets.all.filter { it.label != "DeepSeek" }.forEach { p ->
            assertEquals(p.label, emptyList<String>(), p.reasoningLevels)
        }
    }

    /** Coding Plan’s Key and standard API are not universal; the address must fall on the official separate OpenAI compatible endpoint. */
    @Test fun codingPlanUsesItsOwnDocumentedEndpoint() {
        val standard = preset("Thinking")
        val coding = preset("Thinkbook Coding Plan")
        assertEquals("https://open.bigmodel.cn/api/coding/paas/v4", coding.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertNotEquals(standard.baseUrl, coding.baseUrl)
    }

    /** The sk-sp-Key of Bailian Token Plan only recognizes its own address: filling in the pay-as-you-go address will lead to the wrong channel, and the default is to fall on the compatible endpoint of the Token Plan. */
    @Test fun bailianTokenPlanUsesItsOwnDocumentedEndpoint() {
        val payg = preset("General Yi Chi")
        val plan = preset("Ariyun Plumbing Token Plan")
        assertEquals("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", plan.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, plan.kind)
        assertNotEquals(payg.baseUrl, plan.baseUrl)
        assertEquals(plan, ProviderPresets.forHost("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/models"))
        assertEquals(payg, ProviderPresets.forHost("https://dashscope.aliyuncs.com/compatible-mode/v1"))
    }

    /**
     * The two subscription packages for the volcano ark (#1180) have an official OpenAI compatible address, separated from /api/v3 at volume (by placing the amount of the package in error);
     * Which address is filled in by hand in customization will suggest the corresponding default.
     */
    @Test fun arkPlansUseTheirOwnDocumentedEndpoints() {
        val payg = preset("The volcano ark")
        val coding = preset("Volcanic Ark Coding Plan")
        val agent = preset("Volcanic Ark Agent Plan")
        assertEquals("https://ark.cn-beijing.volces.com/api/coding/v3", coding.baseUrl)
        assertEquals("https://ark.cn-beijing.volces.com/api/plan/v3", agent.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, agent.kind)
        assertEquals(coding, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/coding/v3/"))
        assertEquals(agent, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/plan/v3/chat/completions"))
        assertEquals(payg, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals(agent, ProviderPresets.forBaseUrl("https://ark.cn-beijing.volces.com/api/plan/v3/"))
    }

    /** Cloudflare Workers AI defaults require the user to replace {account_id}, the address is editable, and the template matches the actual endpoint. */
    @Test fun cloudflarePresetRequiresAccountIdAndHasEditableUrl() {
        val cf = preset("Cloudflare Workers AI")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, cf.kind)
        assertTrue(cf.capabilities.vision)
        assertTrue(cf.familyTokens.contains("llama-3.3"))
        assertTrue(cf.urlEditable)

        val form = AddForm.of(cf)
        assertTrue(cf.urlEditable)
        assertTrue(form.isCloudflare)
        assertFalse("Cloudflare presents the Account 2KT input item separately, hides the original URL input box", form.urlEditable)
        assertTrue(form.keyRequired)
        assertEquals(tr(com.wangzan101.ultronpro.R.string.model_url_account_id), form.urlProblem)
        assertFalse(form.canTest)

        val filledForm = form.copy(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1",
            apiKey = "test_key",
        )
        assertNull(filledForm.urlProblem)
        assertTrue(filledForm.canTest)

        assertEquals(cf, ProviderPresets.forBaseUrl("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
        assertEquals(cf, ProviderPresets.forHost("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
    }

    @Test fun forBaseUrlNormalizesHostCaseAndDefaultPortAndRejectsQueryOrFragment() {
        val go = preset("OpenCode Go")
        assertEquals(go, ProviderPresets.forBaseUrl("HTTPS://OPENCODE.AI:443/zen/go/v1/"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com?x=1"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com#x"))
    }
}
