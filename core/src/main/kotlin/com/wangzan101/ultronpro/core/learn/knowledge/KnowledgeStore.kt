package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.prompt.Feedback

private val GENERIC = setOf("app", "apps", "web", "www", "site", "browser")

// Too broad in Chinese: only when you're calling a name "opening a / into /" +, you're counting it
private val GENERIC_ZH = setOf(
    "Setup", "Measurement instrument", "Search", "Earth map", "Side machine", "Similar", "Nippon", "Time", "Tenki", "Music",
    "viewer", "letter item", "short message", "telephone call", "item", "commerce city", "mailing", "hander",
)
private val NAMING_PREFIXES = listOf("Open", "Enter", "Go on")

// Common system type App. The word behind it is about this App, not the brand's own mall, etc
private val APP_KINDS = listOf(
    "Shipping market", "Shipping store", "Inspection equipment", "Package", "Japanese market", "Time", "Singing machine", "Management", "Text management", "Main topic", "Space",
    "Sports and Health", "Calculator", "Notes", "Memos", "Recorder", "Game Center", "Mobile Manager", "Weather",
)

/**
 * Built-in knowledge + [learnedNotes]: ULTRON-PRO self-study App knowledge supplement, attached to the end of the corresponding item text according to the item name and marked whether under trial or verified.
 * The match is a deterministic string match and does not call the model.
 */
class KnowledgeStore(private val bundled: List<KnowledgeEntry>, learnedNotes: Map<String, LearnedNote> = emptyMap()) {
    private val entries: List<KnowledgeEntry> = bundled.map { e ->
        val learned = learnedNotes[e.name] ?: return@map e
        e.copy(body = listOfNotNull(e.body,
            Feedback.format(if (learned.trial) "knowledge.learned_trial" else "knowledge.learned", "notes" to learned.text)).joinToString("\n\n"),
            trial = learned.trial)
    }

    /** The text of the entries [name] is built into it (without self-study supplements); it is used as a "present description" when drafting self-study supplements. */
    fun builtIn(name: String): String? = bundled.firstOrNull { it.name == name && it.body != null }?.body

    private fun pick(c: List<KnowledgeEntry>): KnowledgeEntry? = c.firstOrNull { it.body != null } ?: c.firstOrNull()

    fun byPackage(pkg: String): KnowledgeEntry? = pick(entries.filter { pkg in it.packages })

    /** Site knowledge on hostname pairs (most specific domain name first, see [SiteMatch]). */
    fun byDomain(host: String): KnowledgeEntry? = pick(SiteMatch.best(host, entries) { it.domains })

    /**
     * Entries that hit the task text. Entries with installed apps are ranked first, followed by those with text, and then by the length of the hit word (the longer, the more specific).
     * [installed] is an installed App (package name, display name): when the hit word is followed by the name of an installed App,
     * It's the App.
     */
    fun matchTask(text: String, limit: Int = 2, installed: List<Pair<String, String>> = emptyList()): List<KnowledgeEntry> {
        val t = text.lowercase()
        val packages = installed.map { it.first }.toSet()
        val followers = (APP_KINDS + installed.map { it.second.trim().lowercase() }.filter { it.length >= 2 }).distinct()
        return entries.mapNotNull { e -> score(e, t, followers)?.let { e to it } }
            .sortedWith(compareBy({ it.first.packages.none(packages::contains) }, { it.first.body == null }, { -it.second }))
            .map { it.first }
            .distinctBy { it.service } // For Apps and sites of the same service, only the one with the highest ranking will be given; when the other one enters the App/site, it will be given by the package name/domain name.
            .take(limit)
    }

    private fun score(e: KnowledgeEntry, text: String, followers: List<String>): Int? {
        var best = -1
        val terms = (listOf(e.display, e.name) + e.aliases).map { it.trim().lowercase() }
        // Entries your own name (e.g. "a card mall") do not count "another App"
        val others = followers.filter { f -> terms.none { it.endsWith(f) } }
        for (x in terms) {
            if (x.length < 2 || x in GENERIC || (x.all { it.isDigit() } && x.length < 3)) continue
            val hit = if (x in GENERIC_ZH) NAMING_PREFIXES.any { text.contains(it + x) } else containsTerm(text, x, others)
            if (hit) best = maxOf(best, x.length)
        }
        for (d in e.domains) {
            val x = d.trim().lowercase()
            // Domain names are also words, and they also require boundaries: otherwise, x.com will hit xx.com, zhihu.com will hit nzhihu.com
            if (x.length >= 3 && containsTerm(text, x)) best = maxOf(best, x.length)
        }
        return best.takeIf { it >= 0 }
    }

    // The English / numeric word requires word boundaries to avoid "mm" hitting "command"; direct Chinese substring
    // [others] is the name of other Apps: when the hit word is followed by it, the hit word is only part of the name of that App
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
         * Read the App (APP.md, Android) and site (SITE.md, web page) knowledge in the index generated during construction; take the main file from the main text and remove the header,
         * Apps and sites are related to each other through [KnowledgeEntry.related].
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
