package com.wangzan101.ultronpro.core.learn.knowledge

/**
 * Knowledge of which site the host name belongs to: According to the domains of the entry, the host name is equal to a certain domain name or its subdomain name;
 * When several copies are matched, the longest matching domain name will be selected (the most specific one, such as shop.example.com is better than example.com).
 * Use it to inject site knowledge (KnowledgeStore.byDomain) and find site commands (GuideCatalog.siteCommands), both sides recognize the same copy.
 */
object SiteMatch {
    /** [host] Matches the length of the longest domain name in [domains]; if not matched, it is null. */
    fun score(host: String, domains: List<String>): Int? {
        val h = host.lowercase().removePrefix("www.")
        return domains.map { it.lowercase() }.filter { h == it || h.endsWith(".$it") }.maxOfOrNull { it.length }
    }

    /** The most specific ones that match [host] in [items] (the ones that are parallel are kept, the order remains unchanged); if they don’t match, they are empty. */
    fun <T> best(host: String, items: List<T>, domains: (T) -> List<String>): List<T> {
        val scored = items.mapNotNull { i -> score(host, domains(i))?.let { i to it } }
        val top = scored.maxOfOrNull { it.second } ?: return emptyList()
        return scored.filter { it.second == top }.map { it.first }
    }
}
