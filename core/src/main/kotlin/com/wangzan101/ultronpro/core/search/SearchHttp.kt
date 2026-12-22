package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.net.JsonHttp
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * The section shared by all search service providers: sending requests, changing common HTTP statuses to model failures, and reading JSON.
 * Each of the special situations is pre-identified by [special]: it can be a failure (e.g. SearXNG) or a result (e.g. Jina Zero Return 422).
 */
internal object SearchHttp {
    /** A summary can be as long as this: the endpoint is not trusted and the entire page of text cannot be stuffed into the model context. */
    private const val MAX_SNIPPET_CHARS = 600

    fun json(body: JsonObject): RequestBody = JsonHttp.json(body)

    /**
     * When there are characters in the key that cannot fit in the request header, directly give the model an authentication failure: otherwise the exception message thrown by OkHttp will carry the entire key.
     * Returns null if legal.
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

    /** No results without URL; summary truncated. */
    fun hit(title: String, url: String, snippet: String): WebSearchHit? =
        if (url.isBlank()) null else WebSearchHit(title, url, snippet.trim().let(::clip))

    /** Truncated by code point: The summary comes from untrusted endpoints, and surrogate pairs such as emoji cannot be cut into half characters. */
    private fun clip(s: String): String =
        if (s.codePointCount(0, s.length) <= MAX_SNIPPET_CHARS) s
        else s.substring(0, s.offsetByCodePoints(0, MAX_SNIPPET_CHARS)) + "…"
}