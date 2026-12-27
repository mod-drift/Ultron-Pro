package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.net.LocalHosts
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A page retrieved; The title, body, and links are only unreliable sources and should not be considered directives. */
data class WebPage(
    val url: String,
    val finalUrl: String,
    val title: String,
    val text: String,
    val links: List<String> = emptyList(),
    /** The response exceeds the read limit, [text] is just the earlier part. */
    val cut: Boolean = false,
)

sealed interface WebFetchResult {
    data class Success(val page: WebPage) : WebFetchResult
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null) : WebFetchResult
}

/**
 * Port that takes a page as text. By default, direct fetch ([DirectFetch]); When selecting Ollama in a web search, first go through Ollama; if not, go directly ([[FallbackFetch]).
 * When the main text cannot be retrieved (script required, blocked, error), web_fetch has the model switch to the built-in browser.
 */
interface WebFetch {
    suspend fun fetch(url: String): WebFetchResult

    companion object {
        /** Only HTTP(S) is accepted, and no account or password is added to the address (query strings and anchors are kept as usual). */
        fun parseUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
            (it.scheme == "https" || it.scheme == "http") && it.username.isEmpty() && it.password.isEmpty()
        }
    }
}

/**
 * First retrieved by [service] (external scraping service); if not found, return [direct]]; If external services cannot reach the local or LAN address, it can be accessed directly.
 * If the new route fails, it can still be used as before, unlike just taking the wrong route.
 */
class FallbackFetch(private val service: WebFetch, private val direct: WebFetch) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val host = WebFetch.parseUrl(url)?.host
        if (host != null && !LocalHosts.bypassesProxy(host)) {
            val first = service.fetch(url)
            if (first is WebFetchResult.Success) return first
        }
        return direct.fetch(url)
    }
}
