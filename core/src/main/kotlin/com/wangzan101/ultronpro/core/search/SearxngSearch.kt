package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.net.NetProxy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Self-built. SearXNG Examples:`GET {Example Address}/search?q=&format=json`,And the result is... `results[]`,Summary content。
 * The instance does not enable JSON output by default. If it is not enabled, 403 will be returned. You must add json to `search.formats` in settings.yml; this has nothing to do with the key and will be explained separately.
 * SearXNG does not return by number of items, only the first count items are taken here.
 */
class SearxngSearch(
    private val base: HttpUrl,
    private val client: OkHttpClient = NetProxy.shared.client(),
) : WebSearch {
    override suspend fun search(query: String, count: Int): WebSearchResult {
        val n = count.coerceIn(1, WebSearch.MAX_COUNT)
        // & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & & Q((((((((
        // pathSegments at the end of /search/, empty string to remove the last non-empty slot to not spell /search/search
        val path = if (base.pathSegments.lastOrNull { it.isNotEmpty() } == "search") base.newBuilder() else base.newBuilder().addPathSegment("search")
        val url = path.addQueryParameter("q", query).addQueryParameter("format", "json").build()
        return SearchHttp.call(client, Request.Builder().url(url).get().build(), special = { response ->
            if (response.code == 403) WebSearchResult.Failure(
                "json_disabled",
                "The SearXNG instance refused JSON output (HTTP 403); its owner must add json to search.formats in settings.yml. Use the browser meanwhile.",
            ) else null
        }) { root -> parse(root, n) }
    }

    private fun parse(root: JsonObject, count: Int): WebSearchResult {
        val results = root["results"] as? JsonArray
            ?: return WebSearchResult.Failure("invalid_response", "The SearXNG response has no results array.")
        return WebSearchResult.Success(results.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            SearchHttp.hit(SearchHttp.text(o, "title"), SearchHttp.text(o, "url"), SearchHttp.text(o, "content"))
        }.take(count))
    }
}
