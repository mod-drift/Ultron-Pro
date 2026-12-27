package com.wangzan101.ultronpro.core.learn.knowledge

enum class Surface { Android, Web, Desktop }

/** A piece of App (APP.md, [Surface.Android]) or Site (SITE.md, [[Surface.Web]) knowledge. */
data class KnowledgeEntry(
    val name: String,
    val display: String,
    val surface: Surface,
    val packages: List<String>,
    val domains: List<String>,
    val aliases: List<String>,
    val open: String?,
    val description: String,
    val body: String?,
    /** When the same app has multiple package names, the aliases correspond to each package name (e.g., "Meituan Waimai" → individual package for food delivery). */
    val packageAliases: Map<String, String> = emptyMap(),
    /** Pages verified by real machines and accessible open_link; Head writing 'links: ["Name | uri", "Name | uri | Package name", ...] `. */
    val links: List<Link> = emptyList(),
    /** The entry name of another running surface for the same service: the App entry describes its site, and the site entry describes its App. */
    val related: List<String> = emptyList(),
    /**
     * App entry: The domain name associated with the site (taken from those SITE.md domains). HTTPS links on these domains can be specified to be opened by this app,
     * Whether to accept is determined on the spot by the system based on the link range declared by the app itself (see LinkPolicy.onSite); The site entry is empty.
     */
    val webDomains: List<String> = emptyList(),
    /** Declaration of site commands (only available at the site); The script body is taken from [GuideCatalog.siteCommands]. */
    val commands: List<SiteCommandDecl> = emptyList(),
    /** The main text includes a self-study, unverified app knowledge trial of ULTRON-PRO. */
    val trial: Boolean = false,
) {
    /** Name shared by apps and sites of the same service: take the app's name when the site is associated with the app. */
    val service: String get() = if (surface == Surface.Web) related.firstOrNull() ?: name else name
}

/** A direct link; Web links must include [packageName] (opened by the app). */
data class Link(val name: String, val uri: String, val packageName: String? = null)
