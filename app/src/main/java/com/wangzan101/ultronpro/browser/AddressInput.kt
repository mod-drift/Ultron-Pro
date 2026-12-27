package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * A sentence entered in the address bar and homepage search box → the URL to open.
 * - Open the `://` as is (whether it can be opened depends on [[[1]]);
 * - localhost, IPv4, and IPv6 (which can include ports and paths) in square brackets http://;
 * - For domain names (English letters, numbers, hyphens separated by dots, with the last paragraph starting with at least two letters or xn-- and can include port and path), add https://;
 * - For others (including spaces, Chinese, single word, email, etc.), search with [engine], default to Byes.
 */
object AddressInput {
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val LABEL = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val TLD = Regex("^([A-Za-z]{2,63}|xn--[A-Za-z0-9-]{1,59})$")
    private val IPV4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")
    private val IPV6 = Regex("^\\[[0-9A-Fa-f:.]+]$")
    private val PORT = Regex("^\\d{1,5}$")

    /** Input is null when empty (only blank). */
    fun resolve(input: String, engine: SearchEngineSpec = SearchEngine.Bing): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (s.any { it.isWhitespace() }) return search(s, engine)
        if (SCHEME.containsMatchIn(s)) return s
        val (host, port) = authority(s) ?: return search(s, engine)
        if (port != null && (!PORT.matches(port) || port.toInt() !in 1..65535)) return search(s, engine)
        return when {
            host.equals("localhost", ignoreCase = true) || IPV4.matches(host) || IPV6.matches(host) -> "http://$s"
            domain(host) -> "https://$s"
            else -> search(s, engine)
        }
    }

    fun search(query: String, engine: SearchEngineSpec = SearchEngine.Bing): String = engine.searchUrl(query)

    /** If the URL is the search results page of a search engine in [engines], it is a search word; otherwise, it is null. */
    fun searchQuery(url: String, engines: List<SearchEngineSpec> = SearchEngine.entries): String? =
        SearchEngineSpec.match(url, engines)?.second

    /** From the beginning to the first / ? # Hostname and port; If it contains characters like @ that don't resemble a hostname, it is considered null. */
    private fun authority(s: String): Pair<String, String?>? {
        val auth = s.substringBefore('/').substringBefore('?').substringBefore('#')
        if (auth.isEmpty() || '@' in auth) return null
        if (auth.startsWith("[")) {
            val end = auth.indexOf(']')
            if (end < 0) return null
            val rest = auth.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return null
            return auth.substring(0, end + 1) to rest.removePrefix(":").ifEmpty { null }
        }
        val parts = auth.split(':')
        return when (parts.size) {
            1 -> parts[0] to null
            2 -> parts[0] to parts[1]
            else -> null
        }
    }

    private fun domain(host: String): Boolean {
        val labels = host.split('.')
        if (labels.size < 2) return false
        return labels.all { LABEL.matches(it) } && TLD.matches(labels.last())
    }
}
