package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.prompt.Feedback

private val GENERIC = setOf("app", "apps", "web", "www", "site", "browser")

// Too general Chinese words: only when "open/enter/go" + words are clearly named does it count as a hit ("setting an alarm" does not).
private val GENERIC_ZH = setOf(
    "Settings", "Browser", "Search", "Map", "Camera", "Photo album", "Calendar", "Clock", "Weather", "Music",
    "Video", "Documents", "Text messages", "Phone", "Mail", "Mall", "Applications", "mobile phone",
)
private val NAMING_PREFIXES = listOf("Open", "Enter", "Go")

// Common system class app names. When the brand term is immediately followed by it ('a certain brand app market'), it refers to the app, not the brand's own store or similar items
private val APP_KINDS = listOf(
    "App marketplace", "App Store", "Browser", "Wallet", "Calendar", "Clock", "Camera", "Gallery", "File management", "Theme", "Cloud space",
    "Exercise and health", "Calculator", "Note", "Memorandum", "Tape recorder", "Game Center", "Mobile Butler", "Weather",
)

/**
 * Built-in knowledge + [learnedNotes]: ULTRON-PRO self-study app knowledge supplement, attached to the corresponding entry text by entry title and marked as trial or verified.
 * Matching is a deterministic string match without calling the model.
 */
class KnowledgeStore(private val bundled: List<KnowledgeEntry>, learnedNotes: Map<String, LearnedNote> = emptyMap()) {
    private val entries: List<KnowledgeEntry> = bundled.map { e ->
        val learned = learnedNotes[e.name] ?: return@map e
        e.copy(body = listOfNotNull(e.body,
            Feedback.format(if (learned.trial) "knowledge.learned_trial" else "knowledge.learned", "notes" to learned.text)).joinToString("\n\n"),
            trial = learned.trial)
    }

    /** The built-in main text of the entry [name] (without self-study supplements); When drafting the self-study supplement, treat it as an 'existing explanation.' */
    fun builtIn(name: String): String? = bundled.firstOrNull { it.name == name && it.body != null }?.body

    private fun pick(c: List<KnowledgeEntry>): KnowledgeEntry? = c.firstOrNull { it.body != null } ?: c.firstOrNull()

    fun byPackage(pkg: String): KnowledgeEntry? = pick(entries.filter { pkg in it.packages })

    /** Knowledge of sites on hostname pairs (the most specific domain name is prioritized, see [SiteMatch]). */
    fun byDomain(host: String): KnowledgeEntry? = pick(SiteMatch.best(host, entries) { it.domains })

    /**
     * Entries that hit the task text. Entries with installed apps are listed first, followed by those with main text, then by the length of the hit word (the longer the more specific).
     * [installed] is the installed app (package name, display name): when the hit word is immediately followed by the name of an installed app,
     * This refers to the app (such as "Certain Brand" + "App Market"), which is not considered a hit.
     */
    fun matchTask(text: String, limit: Int = 2, installed: List<Pair<String, String>> = emptyList()): List<KnowledgeEntry> {
        val t = text.lowercase()
        val packages = installed.map { it.first }.toSet()
        val followers = (APP_KINDS + installed.map { it.second.trim().lowercase() }.filter { it.length >= 2 }).distinct()
        return entries.mapNotNull { e -> score(e, t, followers)?.let { e to it } }
            .sortedWith(compareBy({ it.first.packages.none(packages::contains) }, { it.first.body == null }, { -it.second }))
            .map { it.first }
            .distinctBy { it.service } // Apps and sites within the same service are only given to the top-ranked ones; The other copy is given by package name/domain name upon entering the app/site
            .take(limit)
    }

    private fun score(e: KnowledgeEntry, text: String, followers: List<String>): Int? {
        var best = -1
        val terms = (listOf(e.display, e.name) + e.aliases).map { it.trim().lowercase() }
        // The article's own name (e.g., "Brand Mall") does not count as "another app"
        val others = followers.filter { f -> terms.none { it.endsWith(f) } }
        for (x in terms) {
            if (x.length < 2 || x in GENERIC || (x.all { it.isDigit() } && x.length < 3)) continue
            val hit = if (x in GENERIC_ZH) NAMING_PREFIXES.any { text.contains(it + x) } else containsTerm(text, x, others)
            if (hit) best = maxOf(best, x.length)
        }
        for (d in e.domains) {
            val x = d.trim().lowercase()
            // Domain names are also English terms, and boundaries are also required: otherwise, x.com will hit xx.com, zhihu.com will hit nzhihu.com
            if (x.length >= 3 && containsTerm(text, x)) best = maxOf(best, x.length)
        }
        return best.takeIf { it >= 0 }
    }

    // English/numeric words require word boundaries to prevent "mm" from hitting "command"; Direct substring in Chinese
    // [others] is the name of another app: when a hit word is immediately followed by it, the hit word is only part of that app's name
    private fun containsTerm(text: String, term: String, others: List<String> = emptyList()): Boolean {
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return false
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            val namesOther = others.any { text.startsWith(it, i + term.length) }
            if (leftOk && rightOk && !namesOther) return true
            from = i + 1
        }
    }

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    companion object {
        /**
         * Read the knowledge of the App (APP.md, Android) and site (SITE.md, web pages) in the index generated during construction; The main text takes the main file and removes the header,
         * Apps and sites are associated with each other via [KnowledgeEntry.related].
         */
        fun loadBundled(loader: ClassLoader = KnowledgeStore::class.java.classLoader): List<KnowledgeEntry> {
            val catalog = GuideCatalog.loadBundled(loader)
            val infos = catalog.items.associateBy { it.kind to it.name }
            val siteDomains = catalog.rows.filter { it.kind == KnowledgeIndex.SITE }.associate { it.name to it.domains }
            return catalog.rows.filter { it.kind == KnowledgeIndex.APP || it.kind == KnowledgeIndex.SITE }.map { e ->
                val app = e.kind == KnowledgeIndex.APP
                KnowledgeEntry(
                    name = e.name, display = e.display, surface = if (app) Surface.Android else Surface.Web,
                    packages = e.packages, domains = e.domains, aliases = e.aliases,
                    open = e.open, description = e.description,
                    body = catalog.fullText(infos.getValue(e.kind to e.name))?.trim()?.ifEmpty { null },
                    packageAliases = e.packageAliases,
                    links = e.links.map { raw -> raw.split('|').map(String::trim).let { Link(it[0], it[1], it.getOrNull(2)) } },
                    related = if (app) e.sites else e.apps,
                    webDomains = if (app) e.sites.flatMap { siteDomains[it].orEmpty() }.distinct() else emptyList(),
                    commands = e.commands,
                )
            }
        }
    }
}
