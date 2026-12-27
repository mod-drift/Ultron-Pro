package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.learn.skills.ImportedSkillNote
import com.wangzan101.ultronpro.core.learn.skills.PLUGIN_KIND
import com.wangzan101.ultronpro.core.learn.skills.SkillMeta
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.PluginSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.core.learn.teach.TeachSkill
import com.wangzan101.ultronpro.core.model.takeWhole

/** Built-in app knowledge (kind `app`), site knowledge ([`site`), skills ([`skill`), user's personal skills (`personal`), or plugin skills (`plugin`); [files] is a readable file (the main file comes first, the rest are attachments). */
data class GuideInfo(
    val kind: String,
    val name: String,
    val display: String,
    val description: String,
    val aliases: List<String>,
    val terms: List<String>,
    val files: List<String>,
    /** The associated app/site name. */
    val apps: List<String> = emptyList(),
    val sites: List<String> = emptyList(),
    /** Entry or not: Opening index: The original text marked import skills that can only be called manually (you can also skill_search find and call them aloud). */
    val indexed: Boolean = true,
    /** Imported from elsewhere (last when the start index exceeds budget). */
    val imported: Boolean = false,
)

/** A skill sheet specifying the app (package name) and website (domain name) to be used; All empty means no writing is done. */
data class SkillPlaces(val packages: Set<String> = emptySet(), val domains: Set<String> = emptySet()) {
    val declared: Boolean get() = packages.isNotEmpty() || domains.isNotEmpty()
}

sealed interface GuideView {
    data class Found(
        val info: GuideInfo, val file: String, val content: String, val truncated: Boolean, val totalChars: Int,
    ) : GuideView

    data class Failed(val error: String, val message: String) : GuideView
}

private const val SKILL_FILE = "SKILL.md"
/** The documentation may mention tools not available on the local machine; Reminders at the boundary between injection and knowledge_read/skill_read. */
const val UNAVAILABLE_TOOLS_NOTE = "(Note: scripts mentioned in the text and tools this phone does not have are not available; use only the tools in your tool list.)"
/** Note when devices support sandboxes: skill scripts can be run according to the list. */
const val SANDBOX_TOOLS_NOTE = "(Note: scripts marked runnable can be run with run_bundled_script; other scripts and tools this phone does not have are not available.)"

/** Inject references, notes when knowledge_read / skill_read, depending on whether sandbox tools are available. */
fun toolsNote(sandboxAvailable: Boolean): String = if (sandboxAvailable) SANDBOX_TOOLS_NOTE else UNAVAILABLE_TOOLS_NOTE
const val VIEW_LIMIT = 12_000
const val FIND_LIMIT = 10
/** At the start of the task, assign the app/site knowledge index score threshold based on the task text: name/display name/alias at least partially matched. */
const val RECOMMEND_MIN_SCORE = 60
const val PERSONAL_KIND = "personal"
/** App and website knowledge (knowledge_search / knowledge_read management); Skills are a separate set (built-in skills versus personal skills). */
val KNOWLEDGE_KINDS = setOf(KnowledgeIndex.APP, KnowledgeIndex.SITE)
val SKILL_KINDS = setOf(KnowledgeIndex.SKILL, PERSONAL_KIND, PLUGIN_KIND)

/**
 * Read-only table of contents: Find and read text by name/alias/description. The built-in part comes from the [KnowledgeIndex.RESOURCE] generated at build time and their respective directories,
 * Then merge the user's personal skills (kind = `personal`, only those currently in use count; Built-in overall coverage with the same name).
 */
class GuideCatalog private constructor(
    private val loader: ClassLoader,
    internal val rows: List<IndexEntry>,
    private val personal: PersonalSkills? = null,
    /** Rewrite the main text of your personal skill (change the tool name before the change to the current one); Default as is. */
    private val rewrite: (String) -> String = { it },
    /** Read-only skills enabled for plugins; The name includes the plugin namespace and does not override built-in/personal skills. */
    private val plugins: PluginSkills? = null,
) {
    private val bundledItems: List<GuideInfo> = rows.map(::info)

    /** Personal and plugin skills can be read-for-all at any time: require, disable, or activate or stop plugins at any time. Plugins do not override built-in/personal skills. */
    val items: List<GuideInfo>
        get() {
            val mine = personalEntries().map { it.info }
            val personalNames = mine.map { it.name }.toSet()
            val bundled = bundledItems.filter { it.name !in personalNames }
            val reserved = personalNames + bundled.map { it.name }
            return mine + pluginEntries().filter { it.name !in reserved } + bundled
        }

    private fun pluginEntries(): List<GuideInfo> = plugins?.entries().orEmpty()

    /**
     * [route] is `android`: has an App knowledge named [name]; For [`browser`: There is site knowledge named [name], or an app named [name] associated with a site.
     */
    fun hasRoute(name: String, route: String): Boolean = when (route) {
        "android" -> bundledItems.any { it.kind == KnowledgeIndex.APP && it.name == name }
        "browser" -> bundledItems.any { it.name == name && (it.kind == KnowledgeIndex.SITE || (it.kind == KnowledgeIndex.APP && it.sites.isNotEmpty())) }
        else -> false
    }

    /**
     * Rating: Name/display name/alias Full word identical > Contains (or appears entirely in the query term) > Search term > Description; Each word separated by space is scored separately,
     * At least one word is correct, and the total score is not less than [minScore] before it is returned. [among] When given, only these few types are checked (see [[KNOWLEDGE_KINDS], [[SKILL_KINDS]).
     */
    fun find(query: String, kind: String? = null, limit: Int = FIND_LIMIT, minScore: Int = 0, among: Set<String>? = null): List<GuideInfo> {
        val tokens = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        return items.filter { (kind == null || it.kind == kind) && (among == null || it.kind in among) }
            .mapNotNull { s -> score(s, tokens).takeIf { it > 0 && it >= minScore }?.let { s to it } }
            .sortedByDescending { it.second }
            .take(limit).map { it.first }
    }

    private fun score(s: GuideInfo, tokens: List<String>): Int {
        val names = (listOf(s.name, s.display) + s.aliases).map { it.lowercase() }
        val terms = s.terms.map { it.lowercase() }
        val desc = s.description.lowercase()
        return tokens.map { t ->
            when {
                names.any { it == t } -> 100
                // A single ASCII character as a substring will hit almost all English names and descriptions; only exactly equal characters count
                t.length == 1 && t[0].code < 128 -> 0
                // Chinese targets usually have no spaces; the whole sentence is a word: if the name appears in the sentence, it counts as a partial match
                names.any { it.contains(t) || (it.length >= 2 && t.contains(it)) } -> 60
                terms.any { it == t } -> 50
                terms.any { it.contains(t) } -> 40
                desc.contains(t) -> 20
                else -> 0
            }
        }.sum()
    }

    /** [name] can be written as 'app:meituan' / ['site:jd.com' / 'skill:documents' / 'personal:xxx' / 'plugin:<plugin id>/<Skills>'], or only the name can be written (duplicate name is ambiguous in the Shibao ). */
    /** [note] is a note placed before the main text (see [toolsNote]). [among] When given, only these are read; when the name is from another group, specify which tool to use to pronounce. */
    fun view(name: String, file: String? = null, note: String = UNAVAILABLE_TOOLS_NOTE, among: Set<String>? = null): GuideView {
        val n = name.trim()
        val prefixed = n.substringBefore(':', "").takeIf { it in KnowledgeIndex.KINDS || it == PERSONAL_KIND || it == PLUGIN_KIND }
        val id = if (prefixed != null) n.substringAfter(':') else n
        val named = items.filter { it.name == id && (prefixed == null || it.kind == prefixed) }
        val hits = named.filter { among == null || it.kind in among }
        val knowledge = among == KNOWLEDGE_KINDS
        val info = when (hits.size) {
            0 -> return GuideView.Failed(if (knowledge) "knowledge_not_found" else "skill_not_found", when {
                named.isNotEmpty() && knowledge -> "'$n' is a skill, not App or website knowledge; read it with skill_read."
                named.isNotEmpty() -> "'$n' is App or website knowledge, not a skill; read it with knowledge_read."
                knowledge -> "No App or website knowledge named '$n'. Use knowledge_search to find it."
                else -> "No skill named '$n'. Use skill_search to find it."
            })
            1 -> hits.single()
            else -> return GuideView.Failed(if (knowledge) "ambiguous_name" else "ambiguous_skill",
                "'$n' exists as ${hits.joinToString { it.kind }}; use ${hits.joinToString(" or ") { "${it.kind}:${it.name}" }}.")
        }
        val main = info.files.first()
        val path = (file?.trim()?.takeIf { it.isNotEmpty() } ?: main).removePrefix("./")
        if (info.kind == PERSONAL_KIND) return viewPersonal(info, path, note)
        if (info.kind == PLUGIN_KIND) return viewPlugin(info, path, note)
        if (path !in info.files)
            return GuideView.Failed("file_not_found", "No file '$path' in ${info.kind}:${info.name}. Available: ${info.files.joinToString()}.")
        val text = (if (path == main) fullText(info) else read(info, path))
            ?: return GuideView.Failed("file_not_found", "File '$path' could not be read.")
        val cut = text.length > VIEW_LIMIT
        return GuideView.Found(info, path, note + "\n" + (if (cut) text.takeWhole(VIEW_LIMIT) + "\n…(truncated; use file_path to view the other files)" else text), cut, text.length)
    }

    // Broken personal skills clearly report errors and do not revert to built-in skills with the same name
    private fun viewPersonal(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) return GuideView.Failed("file_not_found",
            if (info.files.size == 1) "Personal skill ${info.name} has only $SKILL_FILE." else "No file '$path' in personal:${info.name}. Available: ${info.files.joinToString()}.")
        if (path != SKILL_FILE) {
            val bytes = personal?.readFile(info.name, path) ?: return GuideView.Failed("file_not_found", "File '$path' could not be read.")
            val text = bytes.takeIf { b -> b.none { it == 0.toByte() } }?.let { runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(it)).toString() }.getOrNull() }
                ?: return GuideView.Found(info, path, "(Binary file, ${bytes.size} bytes, at ${ImportedSkillNote.sandboxDir(info.name)}/$path; open it with a script or run_command.)", false, 0)
            val cut = text.length > VIEW_LIMIT
            return GuideView.Found(info, path, if (cut) text.takeWhole(VIEW_LIMIT) + "\n…(truncated; read the rest with read_file at ${ImportedSkillNote.sandboxDir(info.name)}/$path)" else text, cut, text.length)
        }
        val body = personalEntries().find { it.info.name == info.name }?.body
            ?: return GuideView.Failed("personal_skill_invalid",
                "The user's personal skill '${info.name}' is damaged and cannot be read; do not rely on it. The user can fix or delete it in Settings › Skills.")
        val text = if (info.imported && personal?.get(info.name)?.standardImport == true) {
            val s = personal.get(info.name)!!
            val meta = SkillMeta.of(s.markdown)
            ImportedSkillNote.note(info.name, meta, s.origin, sandbox = note == SANDBOX_TOOLS_NOTE) + "\n" +
                ImportedSkillNote.resolvePaths(body, info.name, meta.name)
        } else body
        val cut = text.length > VIEW_LIMIT
        return GuideView.Found(info, SKILL_FILE, if (cut) text.takeWhole(VIEW_LIMIT) + "\n…(truncated)" else text, cut, text.length)
    }

    // Plugin skills are third-party content: indicate the source, and the main text is treated as untrustworthy
    private fun viewPlugin(info: GuideInfo, path: String, note: String): GuideView {
        if (path !in info.files) {
            return GuideView.Failed("file_not_found", "No file '$path' in plugin skill ${info.name}. Available: ${info.files.joinToString()}.")
        }
        val body = plugins?.read(info, path)
            ?: return GuideView.Failed("file_not_found", "Plugin skill ${info.name} could not be read; the plugin may have been disabled or removed.")
        val pluginId = info.name.substringBefore('/')
        val text = "(third-party plugin skill: $pluginId)\n$note\n$body"
        val cut = text.length > VIEW_LIMIT
        return GuideView.Found(info, path, if (cut) text.takeWhole(VIEW_LIMIT) + "\n…(truncated)" else text, cut, text.length)
    }

    /** The main file (APP.md / SITE.md / SKILL.md) body and remove the header. Broken personal skill is null. */
    fun fullText(info: GuideInfo): String? {
        if (info.kind == PERSONAL_KIND) return personalEntries().find { it.info.name == info.name }?.body
        if (info.kind == PLUGIN_KIND) return plugins?.read(info, info.files.first())
        return read(info, KnowledgeIndex.fileOf(info.kind))
    }

    private fun read(info: GuideInfo, file: String): String? =
        resource("${KnowledgeIndex.dirOf(info.kind)}/${info.name}/$file")?.let { FrontMatter.parse(it.toString(Charsets.UTF_8)).second }

    /** The directory in the sandbox (under `/opt/ultronpro/skills`) is also the source parameter of the run_bundled_script, such as [`skills/documents`, [`skills/research`. Don't use this entry point for plugin skills. */
    fun scriptSource(info: GuideInfo): String = when {
        info.kind == PLUGIN_KIND -> ""
        info.kind == PERSONAL_KIND -> if (info.imported && personal?.get(info.name)?.standardImport == true) ImportedSkillNote.scriptSource(info.name) else ""
        else -> "${KnowledgeIndex.dirOf(info.kind).substringAfterLast('/')}/${info.name}"
    }

    /**
     * Scripts to synchronize into the sandbox: each entry with `scripts/manifest.json`, the list itself plus the files listed in the list.
     * The key is the relative path beneath `/opt/ultronpro/skills`.
     */
    fun scriptFiles(): Map<String, ByteArray> {
        val out = sortedMapOf<String, ByteArray>()
        for (info in bundledItems) {
            val src = "${KnowledgeIndex.dirOf(info.kind)}/${info.name}"
            val manifest = resource("$src/scripts/manifest.json") ?: continue
            val dir = scriptSource(info)
            out["$dir/scripts/manifest.json"] = manifest
            for (e in ScriptManifest.parse(manifest.toString(Charsets.UTF_8))) resource("$src/${e.file}")?.let { out["$dir/${e.file}"] = it }
        }
        return out
    }

    /** Scripts marked in the manifest as runnable (and runnable script types), such as 'directory/file', such as 'skills/documents/scripts/extract_pdf.py'. */
    fun runnableScripts(): Set<String> {
        val out = sortedSetOf<String>()
        for (info in bundledItems) {
            val manifest = resource("${KnowledgeIndex.dirOf(info.kind)}/${info.name}/scripts/manifest.json") ?: continue
            for (e in ScriptManifest.parse(manifest.toString(Charsets.UTF_8))) {
                if (e.runnable && ScriptManifest.interpreterFor(e.file) != null) out += "${scriptSource(info)}/${e.file}"
            }
        }
        return out
    }

    /** Whether there are declaring site commands in the built-in site knowledge (if not, no tools are provided to run site commands). */
    fun hasSiteCommands(): Boolean = rows.any { it.kind == KnowledgeIndex.SITE && it.commands.isNotEmpty() }

    /**
     * Site command declared by the host [host] site, with script body; Nothing is empty. When injecting site knowledge, follow the same rules ([SiteMatch], with the most specific domain name taking priority).
     * If a recognized site has no command, it means it doesn't exist and will not be reverted to another site.
     */
    fun siteCommands(host: String): List<SiteCommand> {
        val site = SiteMatch.best(host, rows.filter { it.kind == KnowledgeIndex.SITE }) { it.domains }.firstOrNull()
            ?: return emptyList()
        val dir = "${KnowledgeIndex.dirOf(KnowledgeIndex.SITE)}/${site.name}"
        return site.commands.mapNotNull { d ->
            resource("$dir/${d.file}")?.toString(Charsets.UTF_8)?.let { SiteCommand(site.name, d, SiteCommandFile.parse(d.file, it).body) }
        }
    }

    /** The pace written by the host [host] site knowledge (the rules for recognizing the site are the same as [siteCommands]); Not null. */
    fun sitePace(host: String): String? =
        SiteMatch.best(host, rows.filter { it.kind == KnowledgeIndex.SITE }) { it.domains }.firstOrNull()?.pace

    /**
     * Personal skills [name] Replace the app and website with the package name and domain name in the header. Each item is identified by the app/website knowledge name and alias (case-incorporate),
     * For recognized ones, use the package name and domain name of the knowledge register, and calculate along the association between the app and website knowledge (even if you write a website or actually do it in its app);
     * If you can't recognize it, leave the package name or domain name (with dots and no spaces) as is (self-taught skills write the package name), other ones (display names or misspelled) don't count as writing.
     * Otherwise, if one thing doesn't match, the skill will never be recognized and you have to follow it. No personal skill (or it is not used or trialed) is null.
     */
    fun skillPlaces(name: String): SkillPlaces? {
        val skill = personal?.get(name)?.takeIf { it.status == SkillStatus.active || it.status == SkillStatus.trial } ?: return null
        val meta = FrontMatter.parse(skill.markdown).first
        fun many(k: String) = (meta[k] as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull((meta[k] as? String)?.takeIf { it.isNotEmpty() })
        fun known(kind: String, entry: String) = rows.filter { r ->
            r.kind == kind && (r.name.equals(entry, true) || r.aliases.any { it.equals(entry, true) } ||
                entry in r.packages || r.domains.any { it.equals(entry, true) })
        }
        fun raw(entry: String) = entry.takeIf { '.' in it && entry.none(Char::isWhitespace) }
        val entries = many("apps") + many("sites") + many("domains")
        val apps = entries.flatMap { known(KnowledgeIndex.APP, it) }.toMutableSet()
        val sites = entries.flatMap { known(KnowledgeIndex.SITE, it) }.toMutableSet()
        // Apps and website knowledge register each other: Bilibili app writes sites: [bilibili.com], site writes apps: [bilibili]
        apps += sites.flatMap { s -> s.apps.flatMap { known(KnowledgeIndex.APP, it) } }
        sites += apps.flatMap { a -> a.sites.flatMap { known(KnowledgeIndex.SITE, it) } }
        val unresolved = entries.filter { e -> known(KnowledgeIndex.APP, e).isEmpty() && known(KnowledgeIndex.SITE, e).isEmpty() }.mapNotNull(::raw)
        return SkillPlaces(
            packages = apps.flatMap { it.packages }.toSet() + unresolved,
            domains = sites.flatMap { it.domains }.toSet() + unresolved,
        )
    }

    /** Package name [packageName] is the pace written by the app's knowledge (the package name is in its packages); Not null. */
    fun appPace(packageName: String): String? =
        rows.firstOrNull { it.kind == KnowledgeIndex.APP && packageName in it.packages }?.pace

    /** The built-in app knowledge is labeled with the package name of the app that limits browsing speed (pace: careful) (the initial content of the app operation rhythm list in settings). */
    fun carefulApps(): List<String> =
        rows.filter { it.kind == KnowledgeIndex.APP && it.pace == "careful" }.flatMap { it.packages }.sorted()

    private fun resource(rel: String): ByteArray? = loader.getResourceAsStream(rel)?.use { it.readBytes() }

    /** [body] is null:SKILL.md header missing, name mismatched, or body text is empty. */
    private class PersonalEntry(val info: GuideInfo, val body: String?)

    private fun personalEntries(): List<PersonalEntry> =
        personal?.list().orEmpty().filter { it.status == SkillStatus.active || it.status == SkillStatus.trial }.map { s ->
            val trialNote = if (s.status == SkillStatus.trial) "[Unverified personal skill draft: use it only as a trial; the result must be checked.]\n" else ""
            val trialTag = if (s.status == SkillStatus.trial) "[unverified: check the result when trying it] " else ""
            if (s.standardImport) {
                // Other standard formats: original text unchanged, names based on the stored version, missing descriptions filled in according to the same rules (see SkillMeta)
                val meta = SkillMeta.of(s.markdown)
                val text = rewrite(meta.body)
                return@map PersonalEntry(
                    GuideInfo(
                        kind = PERSONAL_KIND, name = s.name,
                        display = s.origin?.display ?: meta.display ?: meta.name?.takeIf { it != s.name } ?: s.name,
                        description = trialTag + meta.summary, aliases = meta.aliases, terms = emptyList(),
                        files = listOf(SKILL_FILE) + personal?.files(s.name).orEmpty(),
                        indexed = s.origin?.manualOnly != true && !meta.manualOnly, imported = true,
                    ),
                    text.takeIf { it.isNotBlank() || meta.description.isNotBlank() }?.let { trialNote + it },
                )
            }
            // The tool name written before the change is replaced with the current one, so the model reads only usable names
            val (meta, body) = FrontMatter.parse(s.markdown).let { (m, b) -> m to rewrite(b) }
            fun one(k: String) = meta[k] as? String
            fun many(k: String) = (meta[k] as? List<*>)?.filterIsInstance<String>() ?: listOfNotNull(one(k)?.takeIf { it.isNotEmpty() })
            val valid = one("name") == s.name && body.isNotBlank()
            val demonstrated = TeachSkill.isDemonstrated(s)
            val demoNote = if (demonstrated) TeachSkill.USE_NOTE + "\n" else ""
            PersonalEntry(
                GuideInfo(
                    kind = PERSONAL_KIND, name = s.name, display = one("display")?.takeIf { it.isNotEmpty() } ?: s.name,
                    description = trialTag + (if (demonstrated) TeachSkill.INDEX_NOTE else "") + (one("description") ?: ""),
                    aliases = many("aliases"),
                    terms = many("apps") + many("domains"), files = listOf(SKILL_FILE),
                    apps = many("apps"), sites = many("sites") + many("domains"),
                    imported = s.imported,
                ),
                body.takeIf { valid }?.let { demoNote + trialNote + it },
            )
        }

    companion object {
        fun loadBundled(loader: ClassLoader = GuideCatalog::class.java.classLoader): GuideCatalog {
            val rows = loader.getResourceAsStream(KnowledgeIndex.RESOURCE)?.use { KnowledgeIndex.decode(it.readBytes().toString(Charsets.UTF_8)) }
            return GuideCatalog(loader, rows.orEmpty())
        }

        /** Built-in catalog + personal skills + plugin skills; [rewrite] is a rewrite when loading the main text of a personal skill (the tool name before the change is changed to the current one). */
        fun withPersonal(
            bundled: GuideCatalog,
            personal: PersonalSkills,
            rewrite: (String) -> String = { it },
            plugins: PluginSkills? = null,
        ): GuideCatalog =
            GuideCatalog(bundled.loader, bundled.rows, personal, rewrite, plugins)

        /** Only built-in catalog + plugin skills (test or scenarios without personal skills). */
        fun withPlugins(bundled: GuideCatalog, plugins: PluginSkills): GuideCatalog =
            GuideCatalog(bundled.loader, bundled.rows, null, { it }, plugins)

        private fun info(e: IndexEntry) = GuideInfo(
            kind = e.kind, name = e.name, display = e.display, description = e.description,
            aliases = e.aliases, terms = e.terms, files = listOf(KnowledgeIndex.fileOf(e.kind)) + e.files,
            apps = e.apps, sites = e.sites,
        )
    }
}
