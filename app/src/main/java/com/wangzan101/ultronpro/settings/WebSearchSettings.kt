package com.wangzan101.ultronpro.settings

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.ultronpro.core.search.DeepSeekSearch
import com.wangzan101.ultronpro.core.search.DirectFetch
import com.wangzan101.ultronpro.core.search.ExaSearch
import com.wangzan101.ultronpro.core.search.FallbackFetch
import com.wangzan101.ultronpro.core.search.JinaSearch
import com.wangzan101.ultronpro.core.search.OllamaFetch
import com.wangzan101.ultronpro.core.search.OllamaSearch
import com.wangzan101.ultronpro.core.search.SearxngSearch
import com.wangzan101.ultronpro.core.search.WebFetch
import com.wangzan101.ultronpro.core.search.WebSearch
import com.wangzan101.ultronpro.core.search.WebSearchProvider
import com.wangzan101.ultronpro.core.search.YouSearch
import java.util.Base64

/** A search service sets its own settings: address (only for the few companies that need to fill in the address) and the key. */
data class WebSearchEntry(val endpoint: String = "", val apiKey: String = "")

/** Whether Google Search grounding is available for the current main model. */
data class GroundingStatus(
    val available: Boolean = false,
    val providerName: String? = null,
)

/**
 * Web search settings. Off by default; Only after the user has clearly selected the service provider, filled in the required information, and enabled the service will the service be created.
 * Each company's address and key are stored separately ([entries]), and the switching service provider does not send one company's key to another.
 */
data class WebSearchConfig(
    val enabled: Boolean = false,
    val provider: WebSearchProvider = WebSearchProvider.You,
    val entries: Map<WebSearchProvider, WebSearchEntry> = emptyMap(),
    val grounding: GroundingStatus = GroundingStatus(),
) {
    val current: WebSearchEntry get() = entries[provider] ?: WebSearchEntry()

    /**
     * The problem with which company you choose at this moment; Can be saved as null. For those that require a key, those without the key are strictly prohibited from saving it (whether it's open or not);
     * Addresses are only checked when enabled.
     */
    val problem: WebSearchProvider.Problem? get() = when {
        provider.keyRequired && current.apiKey.isBlank() -> WebSearchProvider.Problem.Key
        enabled -> provider.problem(current.endpoint, current.apiKey, grounding.available)
        else -> null
    }
}

class WebSearchSettings(
    private val prefs: SharedPreferences,
    private val cipher: KeyCipher = KeystoreKeyCipher("ultronpro-web-search-key"),
    private val groundingStatus: () -> GroundingStatus = { GroundingStatus() },
    private val googleSearch: () -> WebSearch? = { null },
) {
    fun get(): WebSearchConfig {
        val grounding = groundingStatus()
        val stored = WebSearchProvider.entries.associateWith { p ->
            WebSearchEntry(
                if (p.needsEndpoint) prefs.getString(endpointKey(p), null).orEmpty() else "",
                if (p.takesKey) decrypt(prefs.getString(apiKeyKey(p), null)) else "",
            )
        }
        val enabled = prefs.getBoolean(ENABLED, false)
        val saved = WebSearchProvider.of(prefs.getString(PROVIDER, null))
        if (saved != null) return WebSearchConfig(enabled, saved, stored, grounding)
        // Pre-upgrade setup: At that time, there was only one "search endpoint URL + optional key." The website is the official interface of Exa and Jina, which company it belongs to, and the key is in the past
        // (They don't recognize the original request method, so after the upgrade, it can be used directly.) Other websites without corresponding service providers: revert to You.com but close them first, don't use old keys,
        // This prevents users from rerouting search terms to another company or sending the keys to other companies without knowing them. Next time you save, write it as new, and delete the two old keys.
        val legacyEndpoint = prefs.getString(LEGACY_ENDPOINT, null).orEmpty()
        val official = legacyOfficial(legacyEndpoint)
        return when {
            official != null -> WebSearchConfig(
                enabled,
                official,
                stored + (official to WebSearchEntry(apiKey = decrypt(prefs.getString(LEGACY_API_KEY, null)))),
                grounding,
            )
            legacyEndpoint.isNotBlank() -> WebSearchConfig(false, WebSearchProvider.You, stored, grounding)
            grounding.available -> WebSearchConfig(false, WebSearchProvider.Google, stored, grounding)
            else -> WebSearchConfig(enabled, WebSearchProvider.You, stored, grounding)
        }
    }

    @Synchronized
    fun set(config: WebSearchConfig) {
        require(config.problem == null) { "Invalid web search configuration: ${config.problem}" }
        val edit = prefs.edit().putBoolean(ENABLED, config.enabled).putString(PROVIDER, config.provider.wire)
            .remove(LEGACY_ENDPOINT).remove(LEGACY_API_KEY)
        for (p in WebSearchProvider.entries) {
            val entry = config.entries[p] ?: continue
            if (p.needsEndpoint) edit.putString(endpointKey(p), entry.endpoint.trim())
            if (p.takesKey) {
                val key = entry.apiKey.trim()
                if (key.isEmpty()) edit.remove(apiKeyKey(p))
                else edit.putString(apiKeyKey(p), Base64.getEncoder().encodeToString(cipher.encrypt(key.toByteArray(Charsets.UTF_8))))
            }
        }
        check(edit.commit()) { "Cannot save web search settings" }
    }

    /** Reread settings for each task; If closed, incomplete, or configured corrupted, it returns null, and the task will only run through the browser. */
    fun service(): WebSearch? {
        val config = get()
        if (!config.enabled || config.problem != null) return null
        val entry = config.current
        return when (config.provider) {
            WebSearchProvider.Google -> if (config.grounding.available) googleSearch() else null
            WebSearchProvider.You -> YouSearch(entry.apiKey)
            WebSearchProvider.Jina -> JinaSearch(entry.apiKey)
            WebSearchProvider.Exa -> ExaSearch(entry.apiKey)
            WebSearchProvider.DeepSeek -> DeepSeekSearch(entry.apiKey)
            WebSearchProvider.SearXNG -> SearxngSearch(checkNotNull(WebSearch.parseEndpoint(entry.endpoint)))
            WebSearchProvider.Ollama -> OllamaSearch(entry.apiKey)
        }
    }

    /**
     * web_fetch Uses to read web pages: always able to access directly; When web search is enabled and Ollama is selected, first use Ollama (same key); if not, go directly to it.
     * Reread settings for each task.
     */
    fun fetch(): WebFetch {
        val config = get()
        val direct = DirectFetch()
        if (!config.enabled || config.problem != null || config.provider != WebSearchProvider.Ollama) return direct
        return FallbackFetch(OllamaFetch(config.current.apiKey), direct)
    }

    /** Is the URL you filled before upgrading the official interface of Exa or Jina? */
    private fun legacyOfficial(endpoint: String): WebSearchProvider? = when (WebSearch.parseEndpoint(endpoint)?.host) {
        "api.exa.ai" -> WebSearchProvider.Exa
        "s.jina.ai" -> WebSearchProvider.Jina
        else -> null
    }

    private fun decrypt(encoded: String?): String = encoded?.let {
        runCatching { String(cipher.decrypt(Base64.getDecoder().decode(it)), Charsets.UTF_8) }.getOrDefault("")
    }.orEmpty()

    companion object {
        private const val PREFS = "web_search"
        private const val ENABLED = "enabled"
        private const val PROVIDER = "provider"
        // Before the upgrade, there was only one endpoint URL and one key; Only read during migration and delete when saving
        private const val LEGACY_ENDPOINT = "endpoint"
        private const val LEGACY_API_KEY = "api_key_encrypted"

        private fun endpointKey(p: WebSearchProvider) = "endpoint_${p.wire}"
        private fun apiKeyKey(p: WebSearchProvider) = "api_key_encrypted_${p.wire}"

        fun get(context: Context): WebSearchSettings {
            val app = context.applicationContext
            val providers = { (app as? ProviderStore.Owner)?.providers }
            return WebSearchSettings(
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
                groundingStatus = { providers()?.groundingStatus() ?: GroundingStatus() },
                googleSearch = { providers()?.googleGroundingSearch() },
            )
        }
    }
}
