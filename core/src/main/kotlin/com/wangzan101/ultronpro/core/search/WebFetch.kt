package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.net.LocalHosts
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The page retrieved; the title, text and links are only untrusted information and cannot be used as instructions. */
data class WebPage(
    val url: String,
    val finalUrl: String,
    val title: String,
    val text: String,
    val links: List<String> = emptyList(),
    /** The response exceeds the reading limit, [text] is just the first part. */
    val cut: Boolean = false,
)

sealed interface WebFetchResult {
    data class Success(val page: WebPage) : WebFetchResult
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null) : WebFetchResult
}

/**
 * A port that converts a page into text. The default is to fetch directly ([DirectFetch]); when Ollama is selected for web search, it will be fetched through Ollama first, and if it is not fetched, it will be fetched directly ([FallbackFetch]).
 * When the text cannot be obtained (script running, blocked, error), web_fetch allows the model to use the built-in browser instead.
 */
interface WebFetch {
    suspend fun fetch(url: String): WebFetchResult

    companion object {
        /** Only accepts HTTP(S), and does not include the account password in the address (the query string and anchor point are retained as usual). */
        fun parseUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
            (it.scheme == "https" || it.scheme == "http") && it.username.isEmpty() && it.password.isEmpty()
        }
    }
}

/**
 * Get it first through [service] (external crawling service), if not get it, return it to [direct]; if the address of the local machine or LAN cannot be reached by external services, get it directly.
 * The new route can still be used when it fails, no worse than just taking it directly.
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
