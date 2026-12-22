package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderKeySitesTest {

    @Test
    fun `Known service providers give official names by host name Key Application page`() {
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com"))
        assertEquals("https://platform.openai.com/api-keys", ProviderKeySites.forBaseUrl("https://api.openai.com/v1"))
        assertEquals("https://aistudio.google.com/app/apikey", ProviderKeySites.forBaseUrl("https://generativelanguage.googleapis.com"))
        assertEquals("https://console.anthropic.com/settings/keys", ProviderKeySites.forBaseUrl("https://api.anthropic.com"))
        assertEquals("https://console.groq.com/keys", ProviderKeySites.forBaseUrl("https://api.groq.com/openai/v1"))
    }

    @Test
    fun `The same host path is different.`() {
        // The custom forms are filled with different official addresses, paths and presets, and are recognized by the host
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com/v1"))
    }

    @Test
    fun `Same host. Key Different access to each application page by address`() {
        // Volcanic Arks charge by volume, Coding, Agent, Plan, same host, Agent, Key, and take it in the menu
        assertEquals("https://ark.volcengine.com/region:cn-beijing/openManagement?advancedActiveKey=model",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals("https://ark.volcengine.com/region:cn-beijing/apikey",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/coding/v3/"))
        assertEquals("https://ark.volcengine.com/region:cn-beijing/subscription/agent-plan",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/plan/v3"))
    }

    @Test
    fun `No links to addresses that you can't recognize.`() {
        assertNull(ProviderKeySites.forBaseUrl("https://llm.example.com/v1"))
        assertNull(ProviderKeySites.forBaseUrl("http://127.0.0.1:11434/v1"))
        assertNull(ProviderKeySites.forBaseUrl(""))
        assertNull(ProviderKeySites.forBaseUrl("not a url"))
    }

    @Test
    fun `Every cloud service provider will recognize the application page.`() {
        // Official Key application page not confirmed: Visible exemption, confirmation, refilling the map, removing it from here
        val unmapped = setOf("OpenCode Go")
        // Self-build (in-house address) and custom (empty address) are not included; map sheets follow preset lists and fail when missing
        val missing = ProviderPresets.all
            .filter { !it.selfHosted && it.baseUrl.isNotEmpty() }
            .filter { it.label !in unmapped }
            .filter { ProviderKeySites.forBaseUrl(it.baseUrl) == null }
            .map { it.label }
        assertEquals("The following defaults for the official Key application page map:", emptyList<String>(), missing)
    }
}
