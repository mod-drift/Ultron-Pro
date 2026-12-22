package com.wangzan101.ultronpro.core.learn.knowledge

enum class Surface { Android, Web, Desktop }

/** A copy of App(APP.md,[Surface.Android]) or site(SITE.md,[Surface.Web]) knowledge. */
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
    /** In the same App, when there are multiple names, the aliases correspond to each of the respective (e.g., “American take-out” stand-alone packages). */
    val packageAliases: Map<String, String> = emptyMap(),
    /** It's authentic. It's working. open_link Straight-to-Sign Pages;Head writing `links: ["Name | uri", "Name | uri | Package Name", …]`。 */
    val links: List<Link> = emptyList(),
    /** The entry name of another running surface of the same service: the App entry writes its site, and the site entry writes its App. */
    val related: List<String> = emptyList(),
    /**
     * App entry: The domain name of the site it is associated with (taken from those SITE.md domains). https links on these domain names can be specified to be opened by this App.
     * Whether to accept or not is determined by the system on the spot according to the link range declared by the App itself (see LinkPolicy.onSite); the site entry is empty.
     */
    val webDomains: List<String> = emptyList(),
    /** Declaration of site commands (only available on sites); the script text is taken from [GuideCatalog.siteCommands]. */
    val commands: List<SiteCommandDecl> = emptyList(),
    /** Attached to the text is a trial draft of ULTRON-PRO’s self-study and unverified App knowledge. */
    val trial: Boolean = false,
) {
    /** The name shared by apps and sites of the same service: the name of the app when the site is associated with the app. */
    val service: String get() = if (surface == Surface.Web) related.firstOrNull() ?: name else name
}

/** A direct link; the web link must contain [packageName] (which App is opened by). */
data class Link(val name: String, val uri: String, val packageName: String? = null)
