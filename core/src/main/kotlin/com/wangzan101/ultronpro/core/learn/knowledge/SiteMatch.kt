package com.wangzan101.ultronpro.core.learn.knowledge

/**
 * Knowledge of which site the hostname belongs to: According to the domains of the entry, the hostname matches a domain name or its subdomain;
 * When multiple copies are matched, the longest domain name (the most specific, e.g., shop.example.com is better than example.com).
 * Inject site knowledge (KnowledgeStore.byDomain) and find site commands (GuideCatalog.siteCommands) both use it; both sides recognize the same copy.
 */
object SiteMatch {
    /** [host] to the length of the longest domain name in [domains]; Mismatch is null. */
    fun score(host: String, domains: List<String>): Int? {
        val h = host.lowercase().removePrefix("www.")
        return domains.map { it.lowercase() }.filter { h == it || h.endsWith(".$it") }.maxOfOrNull { it.length }
    }

    /** [items] and above [host] are the most specific ones (keep all parallel ones, the order unchanged); None of these match up to be empty. */
    fun <T> best(host: String, items: List<T>, domains: (T) -> List<String>): List<T> {
        val scored = items.mapNotNull { i -> score(host, domains(i))?.let { i to it } }
        val top = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == top }.map { it.first }
    }
}
