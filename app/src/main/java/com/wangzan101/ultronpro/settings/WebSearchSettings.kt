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

/** A search service’s own settings: address (only those users whose addresses need to be filled in) and keys. */
data class WebSearchEntry(val endpoint: String = "", val apiKey: String = "")

/** Whether Google Search grounding is available for the current main model. */
data class GroundingStatus(
    val available: Boolean = false,
    val providerName: String? = null,
)

/**
 * Web search settings. Off by default; the service is created only after the user explicitly selects the service provider, fills in the required information, and enables it.
 * The addresses and keys of each company are stored separately ([entries]), and switching service providers will not send the keys of one company to another.
 */
data class WebSearchConfig(
    val enabled: Boolean = false,
    val provider: WebSearchProvider = WebSearchProvider.You,
    val entries: Map<WebSearchProvider, WebSearchEntry> = emptyMap(),
    val grounding: GroundingStatus = GroundingStatus(),
) {
    val current: WebSearchEntry get() = entries[provider] ?: WebSearchEntry()

    /**
     * The current issue of the selected company; can be saved as null. Those companies that must have a key will not be allowed to save it if they do not fill in the key (it does not matter whether they have opened it or not);
     * The address is only checked when enabled.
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
        // Pre-update settings: There was only one Search Endpoint Web site + Optional Key at that time. The address is the Exa, Jina interface, which one is the key and past
        // The other sites have no corresponding service provider: You.com, but turn off the old key, not the old key
        // This prevents the user from changing the search terms to another company and sending the key to another company without knowing it. The next time you save it, write it in a new way, and the old two keys will be deleted.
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

    /** Reread the settings each time the task is closed; return null when it is closed, not filled in, or the configuration is damaged, and the task will only go through the browser. */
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
     * web_fetch is used to read web pages: it can always be fetched directly; when the web search is on and Ollama is selected, it will be fetched through Ollama (same key) first, and if it is not fetched, it will be fetched directly.
     * Reread settings for each task.
     */
    fun fetch(): WebFetch {
        val config = get()
        val direct = DirectFetch()
        if (!config.enabled || config.problem != null || config.provider != WebSearchProvider.Ollama) return direct
        return FallbackFetch(OllamaFetch(config.current.apiKey), direct)
    }

    /** Check whether the URL filled in before upgrading is the official interface of Exa and Jina. */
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
        // Only one endpoint address and one key before upgrade; read only when moving and delete when saving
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
