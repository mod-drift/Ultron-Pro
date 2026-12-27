package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.net.UrlHost

/**
 * Facts about choosing a channel: the package name installed, the hostname of the site logged into ULTRON-PRO, whether the built-in browser works,
 * Recently, I encountered site hostnames with human-machine authentication or access interception in ULTRON-PRO.
 */
data class ChannelFacts(
    val installed: Set<String>,
    val loggedInSites: Set<String>,
    val webAvailable: Boolean,
    val challengedSites: Set<String> = emptySet(),
)

/** Assign the starting line of the task "Available Channels": Code only provides facts, which one is chosen by the model according to web rules. */
object ChannelAdvisor {
    private const val HEADER = "Available channels: "
    /** Only list the first few in the row, equivalent to the maximum number of references injected per task. */
    private const val MAX_CHANNELS = 3

    /**
     * Example: "Available channel: Xiaohongshu — App: Installed (com.xingin.xhs), app method available; Web: xiaohongshu.com, there is a web-based approach, logged in in ULTRON-PRO (m.xiaohongshu.com)."
     * [entries] Only the first [MAX_CHANNELS] channels are selected in matching order. Nothing can be said to be null.
     */
    fun line(entries: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? {
        val parts = entries.groupBy { it.service }.mapNotNull { (name, same) -> channel(name, same, skills, facts) }.take(MAX_CHANNELS)
        if (parts.isEmpty()) return null
        return HEADER + parts.joinToString(" | ")
    }

    private fun channel(name: String, same: List<KnowledgeEntry>, skills: GuideCatalog?, facts: ChannelFacts): String? {
        val packages = same.flatMap { it.packages }.distinct()
        // The site name associated with the App entry is the site's primary domain
        val domains = same.flatMap { it.domains + if (it.surface == Surface.Android) it.related else emptyList() }.map { it.trim().lowercase().removePrefix("www.") }.filter { it.isNotEmpty() }.distinct()
        val app = if (packages.isEmpty()) null else {
            val state = packages.firstOrNull { it in facts.installed }?.let { "app: installed ($it)" } ?: "app: not installed"
            if (skills?.hasRoute(name, "android") == true) "$state, known way to do it in the app" else state
        }
        val web = domains.firstOrNull()?.takeIf { facts.webAvailable }?.let { d ->
            fun ofSite(hosts: Set<String>) = hosts.firstOrNull { s -> domains.any { dd -> UrlHost.sameSite("https://$dd", "https://$s") } }
            val loggedIn = ofSite(facts.loggedInSites)
            val challenged = ofSite(facts.challengedSites)
            val notes = listOfNotNull(
                "known way to do it on the web".takeIf { skills?.hasRoute(name, "browser") == true },
                loggedIn?.let { "signed in within ULTRON-PRO ($it)" },
                challenged?.let { "recently hit a verification or block here ($it); the user can clear this site's data in settings" },
            )
            (listOf("web: $d") + notes).joinToString(", ")
        }
        if (app == null && web == null) return null
        return "${same.first().display} — " + listOfNotNull(app, web).joinToString("; ")
    }
}
