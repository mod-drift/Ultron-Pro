package com.wangzan101.ultronpro.core.self

/**
 * Addresses that user browsers can open on behalf of users: only http/https, no account or password, limited length.
 * The core does not reference webpage capabilities (dependence direction: ability → core), so only basic checks are done here;
 * When the App side is opened, the implementation of [com.wangzan101.ultronpro.core.self.SelfPort] is also checked again through the browser's own WebUrlPolicy.
 */
object SelfUrlPolicy {
    const val MAX_URL = 2048

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")

    /** null = Yes; Otherwise, it's for models to see. */
    fun check(url: String): String? {
        val u = url.trim()
        if (u.length > MAX_URL) return "the URL is longer than $MAX_URL characters"
        if (u.isEmpty()) return "the URL is empty"
        if (u.any { it.isWhitespace() || it.isISOControl() }) return "the URL must not contain spaces or control characters"
        val scheme = SCHEME.find(u)?.groupValues?.get(1)?.lowercase()
            ?: return "the URL must start with http:// or https://"
        if (scheme != "http" && scheme != "https") return "only http/https URLs can be opened, not $scheme:"
        val authority = u.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return "the URL has no domain"
        if ('@' in authority) return "URLs with a username or password are not allowed"
        return null
    }

    /** Hostname (lowercase, with the starting 'www.' removed); Parses not to null. */
    fun host(url: String): String? = runCatching {
        val authority = url.trim().substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || '@' in authority) return@runCatching null
        val h = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        h.trim().trimEnd('.').lowercase().removePrefix("www.").takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** User-provided hostname or URL → hostname. */
    fun hostOf(input: String): String? {
        val s = input.trim()
        return host(if ("://" in s) s else "https://$s")
    }
}
