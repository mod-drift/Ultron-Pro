package com.wangzan101.ultronpro.core.search

/**
 * Which service provides web search? Each vendor has different request methods and return formats, and there is no universal convention, so implementation is done separately by service provider, without setting "custom endpoints":
 * To connect to other search engines, you can build your own SearXNG (which can aggregate dozens of search engines by itself) or connect to an MCP server that provides search tools.
 * Several managed services have fixed addresses and only enter the key; SearXNG Fill in the instance address, no key. [wire] Save to settings; you can only add later, rename or delete files.
 */
enum class WebSearchProvider(val wire: String) {
    /** Google Search grounding via Gemini API (`tools: [{googleSearch: {}}]`). */
    Google("google"),
    /** You.com: Entered free access without a key (100 times per day), entered paid access only. */
    You("you"),
    /** Jina Search (s.jina.ai): A key is required. */
    Jina("jina"),
    /** Exa Search (api.exa.ai): A key is required. */
    Exa("exa"),
    /** DeepSeek Search (api.deepseek.com/v1/tools/search): A key is required, and the same DeepSeek API Key used for the conversation is used. */
    DeepSeek("deepseek"),
    /** Custom SearXNG instance: enter the instance address, no key; The instance needs to enable JSON output. */
    SearXNG("searxng"),
    /** Ollama Web Search (ollama.com/api/web_search): Keys required; When selected, web_fetch also reads the page through Ollama first. */
    Ollama("ollama");

    /** Address for users: instance address of SearXNG. */
    val needsEndpoint: Boolean get() = this == SearXNG

    /** There is a keybox. */
    val takesKey: Boolean get() = this != SearXNG && this != Google

    /** If you don't enter a key, you can't use it or save it. */
    val keyRequired: Boolean get() = this == Jina || this == Exa || this == DeepSeek || this == Ollama

    /** Can [endpoint], [apiKey], [[groundingAvailable] be used; Can be used as null. */
    fun problem(endpoint: String, apiKey: String, groundingAvailable: Boolean = true): Problem? = when {
        this == Google && !groundingAvailable -> Problem.UnsupportedProvider
        needsEndpoint && WebSearch.parseEndpoint(endpoint) == null -> Problem.Endpoint
        keyRequired && apiKey.isBlank() -> Problem.Key
        else -> null
    }

    enum class Problem { Endpoint, Key, UnsupportedProvider }

    companion object {
        /** Set the stored values; Null when unrecognized. */
        fun of(wire: String?): WebSearchProvider? = entries.firstOrNull { it.wire == wire }
    }
}
