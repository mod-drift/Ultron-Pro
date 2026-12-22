package com.wangzan101.ultronpro.core.search

/**
 * The search is done by the service provider
 * To connect to other searches, you can build your own SearXNG (which itself can aggregate dozens of search engines), or connect to an MCP server that provides search tools.
 * Several hosting services have fixed addresses, and only fill in the key; SearXNG fills in the instance address, without the key. [wire] Save settings, you can only add them later and cannot rename or delete them.
 */
enum class WebSearchProvider(val wire: String) {
    /** Google Search grounding via Gemini API (`tools: [{googleSearch: {}}]`). */
    Google("google"),
    /** You.com: If you don’t fill in the key, you can use the free interface (100 times a day), if you fill in the key, you can use the paid interface. */
    You("you"),
    /** Jina Search (s.jina.ai): Must have a key. */
    Jina("jina"),
    /** Exa Search (api.exa.ai): Must have a key. */
    Exa("exa"),
    /** DeepSeek search (api.deepseek.com/v1/tools/search): There must be a key, which is the same DeepSeek API Key used in the conversation. */
    DeepSeek("deepseek"),
    /** Self-built SearXNG instance: fill in the instance address, no key; the instance must turn on JSON output. */
    SearXNG("searxng"),
    /** Ollama web search (ollama.com/api/web_search): A key is required; when it is selected, web_fetch also reads the page through Ollama first. */
    Ollama("ollama");

    /** The user is required to fill in the address: the instance address of SearXNG. */
    val needsEndpoint: Boolean get() = this == SearXNG

    /** Has key box. */
    val takesKey: Boolean get() = this != SearXNG && this != Google

    /** If the key is not filled in, it cannot be used, and it is not allowed to be saved. */
    val keyRequired: Boolean get() = this == Jina || this == Exa || this == DeepSeek || this == Ollama

    /** According to [endpoint], [apiKey], [groundingAvailable], whether this one can be used; can be used as null. */
    fun problem(endpoint: String, apiKey: String, groundingAvailable: Boolean = true): Problem? = when {
        this == Google && !groundingAvailable -> Problem.UnsupportedProvider
        needsEndpoint && WebSearch.parseEndpoint(endpoint) == null -> Problem.Endpoint
        keyRequired && apiKey.isBlank() -> Problem.Key
        else -> null
    }

    enum class Problem { Endpoint, Key, UnsupportedProvider }

    companion object {
        /** The value stored in the setting; it is null if it is not recognized. */
        fun of(wire: String?): WebSearchProvider? = entries.firstOrNull { it.wire == wire }
    }
}
