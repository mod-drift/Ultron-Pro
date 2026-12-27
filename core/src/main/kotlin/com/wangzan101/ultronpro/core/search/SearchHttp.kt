package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.net.JsonHttp
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * The segment shared by all search service providers: sending requests, replacing common HTTP states with model failures, reading JSON.
 * Each family's special state is identified by [special]: it can be a failure (for example, SearXNG's 403) or a result (for example, Jina's zero-hit 422).
 */
internal object SearchHttp {
    /** A summary can be this long at most: the endpoint is untrusted, so you cannot fit the entire page of text into the model context. */
    private const val MAX_SNIPPET_CHARS = 600

    fun json(body: JsonObject): RequestBody = JsonHttp.json(body)

    /**
     * If the key contains characters that cannot be placed in the request header, the model is directly given authentication failure; otherwise, the exception message thrown by OkHttp will carry the entire key segment.
     * Returns null when legal.
     */
    fun unusableKey(key: String): WebSearchResult.Failure? =
        if (ApiKeyText.isHeaderLegal(key)) null
        else WebSearchResult.Failure("authentication_failed", "The configured API key contains unusable characters.")

    suspend fun call(
        client: OkHttpClient,
        request: Request,
        special: (Response) -> WebSearchResult? = { null },
        parse: (JsonObject) -> WebSearchResult,
    ): WebSearchResult = JsonHttp.call(
        client, request, "search", special = special,
        failure = { WebSearchResult.Failure(it.code, it.message, it.retryAfterSeconds) },
        parse = parse,
    )

    fun text(o: JsonObject, name: String): String = JsonHttp.text(o, name)

    /** No URL results in nothing; Abstract shortened. */
    fun hit(title: String, url: String, snippet: String): WebSearchHit? =
        if (url.isBlank()) null else WebSearchHit(title, url, snippet.trim().let(::clip))

    /** Shortening by code point: Summaries come from untrusted endpoints; proxy pairs like emojis cannot be truncated to half a character. */
    private fun clip(s: String): String =
        if (s.codePointCount(0, s.length) <= MAX_SNIPPET_CHARS) s
        else s.substring(0, s.offsetByCodePoints(0, MAX_SNIPPET_CHARS)) + "…"
}