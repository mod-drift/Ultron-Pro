package com.wangzan101.ultronpro.core.search

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A web search result; The main text is only unreliable information and should not be taken as an instruction. */
data class WebSearchHit(val title: String, val url: String, val snippet: String)

sealed interface WebSearchResult {
    data class Success(val hits: List<WebSearchHit>) : WebSearchResult
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null) : WebSearchResult
}

/** Web search port. Implement service providers selected by users (see [WebSearchProvider]); No search tools are provided without configuration. */
interface WebSearch {
    suspend fun search(query: String, count: Int): WebSearchResult

    companion object {
        /** At most, you need a few items at a time: each company has different limits, so set this to avoid sending too much untrustworthy content into the model's context. */
        const val MAX_COUNT = 10

        /** Only HTTP(S) is accepted, without adding query or fragment in addresses, and no account passwords to avoid conflicts with request parameters. */
        fun parseEndpoint(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
            (it.scheme == "https" || it.scheme == "http") && it.query == null && it.fragment == null &&
                it.username.isEmpty() && it.password.isEmpty()
        }
    }
}
