package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.tool.LinkPolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.system.exitProcess

/** One of the index:App(APP.md)、Site(SITE.md)or skills(SKILL.md)Head;[files] is an attachment under the same directory(Relative Path)。 */
@Serializable
data class IndexEntry(
    val kind: String,
    val name: String,
    val display: String,
    val description: String,
    val packages: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val aliases: List<String> = emptyList(),
    val terms: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val sites: List<String> = emptyList(),
    val open: String? = null,
    val mode: String? = null,
    /** App Or site requirements for browsing fast(`careful`:Limit the speed of browsing);Do Not As null。 */
    val pace: String? = null,
    val links: List<String> = emptyList(),
    val packageAliases: Map<String, String> = emptyMap(),
    val files: List<String> = emptyList(),
    /** Site Command(`scripts/<name>.js` Head),Just the station.。 */
    val commands: List<SiteCommandDecl> = emptyList(),
)

/**
 * Directory of built-in knowledge assigns and construct period index:`knowledge/apps/<id>/APP.md`、`knowledge/sites/<Domain Name>/SITE.md`、`skills/<id>/SKILL.md`。
 * Run-time does not include resource directories,So, we'll do it once we build it.、Verify Head,Written [RESOURCE];Could not close temporary folder: %s。
 */
object KnowledgeIndex {
    const val RESOURCE = "knowledge/index.json"
    const val BODY_LIMIT = 12000
    const val DESCRIPTION_LIMIT = 240
    const val APP = "app"
    const val SITE = "site"
    const val SKILL = "skill"
    val KINDS = listOf(APP, SITE, SKILL)

    /** Directory in Resource。 */
    fun dirOf(kind: String) = when (kind) { APP -> "knowledge/apps"; SITE -> "knowledge/sites"; else -> "skills" }
    fun fileOf(kind: String) = when (kind) { APP -> "APP.md"; SITE -> "SITE.md"; else -> "SKILL.md" }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; prettyPrint = true; prettyPrintIndent = " " }
    private val DOMAIN = Regex("[a-z0-9]+(?:-[a-z0-9]+)*(?:\\.[a-z0-9]+(?:-[a-z0-9]+)*)+")
    private val REF = Regex("references/[A-Za-z0-9_./-]*[A-Za-z0-9_/-]")
    /** Head recognized key;Wrong-written keys(Like assistant Misspelled)Build Failed,I'll leave it behind.。 */
    val KEYS = setOf(
        "name", "display", "description", "packages", "domains", "aliases", "terms", "apps", "sites", "open", "mode", "pace",
        "links", "package_aliases", "assistant", "assistant_entries", "assistant_wait_ms",
    )
    /** App、Stand on the head. pace Values to write。 */
    val PACES = setOf("careful")
    private val ENTRY_REF = Regex("\\b(app|site|skill):([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)")

    fun encode(entries: List<IndexEntry>): String = json.encodeToString(entries) + "\n"
    fun decode(text: String): List<IndexEntry> = json.decodeFromString(text)

    class Result(val entries: List<IndexEntry>, val errors: List<String>)

    /** Sweep. [root](Resource Roots Directory)The next three trees.;License File LICENSE.md Do not check the path of this machine。 */
    fun build(root: File): Result {
        val errors = mutableListOf<String>()
        val entries = mutableListOf<IndexEntry>()
        val bodies = mutableMapOf<IndexEntry, String>()
        for (kind in KINDS) {
            val dir = File(root, dirOf(kind))
            for (sub in dir.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }) {
                val where = "${dirOf(kind)}/${sub.name}"
                val f = File(sub, fileOf(kind))
                if (!f.isFile) { errors += "$where: Missing ${fileOf(kind)}"; continue }
                val (meta, body) = FrontMatter.parse(f.readText())
                val e = parse(kind, sub, meta, body) { errors += "$where/${fileOf(kind)}: $it" } ?: continue
                entries += e
                bodies[e] = body
            }
        }
        crossCheck(root, entries, bodies) { errors += it }
        for (kind in KINDS) {
            File(root, dirOf(kind)).listFiles { f -> f.isDirectory }.orEmpty().forEach { sub ->
                sub.walkTopDown().filter { it.isFile && it.name != "LICENSE.md" }.forEach { file ->
                    val text = file.readText()
                    val rel = file.relativeTo(root).invariantSeparatorsPath
                    if (text.contains("/Users/")) errors += "$rel: We've got a path."
                }
            }
        }
        return Result(entries.sortedWith(compareBy({ KINDS.indexOf(it.kind) }, { it.name })), errors)
    }

    private fun parse(kind: String, dir: File, m: Map<String, Any>, body: String, err: (String) -> Unit): IndexEntry? {
        if (m.isEmpty()) { err("Missing head(--- Wrapped metadata)"); return null }
        var bad = 0
        fun e(msg: String) { bad++; err(msg) }
        m.keys.filter { it !in KEYS }.forEach { e("There's a key in the head that doesn't recognize. $it") }
        if (kind != SKILL && "terms" in m) e("terms Only skills can write.;App And for website aliases")
        fun one(k: String): String? = (m[k] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        fun many(k: String): List<String> = when (val v = m[k]) {
            is List<*> -> v.filterIsInstance<String>().map(String::trim).filter(String::isNotEmpty)
            is String -> listOf(v.trim()).filter(String::isNotEmpty)
            else -> emptyList()
        }
        val name = one("name") ?: run { e("Missing name"); "" }
        if (name != dir.name) e("name($name)With directory name(${dir.name})Unanimously")
        if (kind == SITE) {
            if (!DOMAIN.matches(name)) e("Site directory name must be its primary domain name(Lowercase)")
        } else if (!PersonalSkills.NAME.matches(name)) e("Only lowercase letters.、Numbers and Hyphens")
        val description = one("description") ?: run { e("Missing description"); "" }
        if (description.codePointCount(0, description.length) > DESCRIPTION_LIMIT) e("description More than $DESCRIPTION_LIMIT Word")
        if (one("display") == null) e("Missing display")
        if (body.isBlank()) e("Text is empty")
        if (kind != SKILL && body.length > BODY_LIMIT) e("Text ${body.length} Word,More than $BODY_LIMIT;Annexed information for paragraphs")
        val packages = many("packages")
        val domains = many("domains").map { it.lowercase().removePrefix("www.") }
        when (kind) {
            APP -> {
                if (packages.isEmpty()) e("Missing packages")
                if (one("open") == null) e("Missing open")
            }
            SITE -> {
                if (domains.isEmpty()) e("Missing domains")
                if (name !in domains) e("Directory Name($name)Yes. domains Lee.")
                if (one("mode") !in setOf("desktop", "mobile")) e("mode It's just... desktop/mobile")
            }
        }
        if ("pace" in m) {
            if (kind == SKILL) e("pace Only App And the website.")
            else if (one("pace") !in PACES) e("pace It's just... ${PACES.joinToString("/")}")
        }
        val links = many("links")
        links.forEach { raw ->
            val p = raw.split('|').map(String::trim)
            if (p.size !in 2..3 || p.any(String::isEmpty)) e("links Every writing「Name | uri」or「Name | uri | Package Name」:$raw")
            else LinkPolicy.check(null, p[1], p.getOrNull(2))?.let { e("links - Yes. ${p[1]} It's not working.:$it") }
        }
        val packageAliases = many("package_aliases").mapNotNull { raw ->
            val p = raw.split('|').map(String::trim)
            if (p.size != 2 || p[1] !in packages) { e("package_aliases Every writing「Alias | Package Name」,The name of the package is to be packages Lee.:$raw"); null } else p[0] to p[1]
        }.toMap()
        val commands = commands(kind, dir, ::e)
        if (bad > 0) return null
        val files = dir.walkTopDown().filter { it.isFile && it.name != fileOf(kind) }
            .map { it.relativeTo(dir).invariantSeparatorsPath }.sorted().toList()
        return IndexEntry(
            kind = kind, name = name, display = one("display")!!, description = description,
            packages = packages, domains = domains, aliases = many("aliases"), terms = many("terms"),
            apps = many("apps"), sites = many("sites"), open = one("open"), mode = one("mode"), pace = one("pace"),
            links = links, packageAliases = packageAliases, files = files,
            commands = commands,
        )
    }

    /**
     * `scripts/` Down .js:Listed scripts/manifest.json It's got sandbox scripts in it.;The rest of the site knowledge must be a site command.(- Yeah. [SiteCommandFile.MARK] Head),
     * Head check failed to build。Site orders can only be written in site knowledge.。
     */
    private fun commands(kind: String, dir: File, err: (String) -> Unit): List<SiteCommandDecl> {
        val scripts = File(dir, "scripts")
        val sandbox = File(scripts, "manifest.json").takeIf { it.isFile }?.let { f -> ScriptManifest.parse(f.readText()).map { it.file }.toSet() }.orEmpty()
        return scripts.listFiles { f -> f.isFile && f.name.endsWith(".js") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            val rel = "scripts/${f.name}"
            val text = f.readText()
            val command = SiteCommandFile.isCommand(text)
            when {
                rel in sandbox -> { if (command) err("$rel Included in scripts/manifest.json Lee.,And then he wrote the head of the station."); null }
                !command -> { if (kind == SITE) err("$rel No, I'm not. scripts/manifest.json Lee.,And no station commands for the head.(${SiteCommandFile.MARK})"); null }
                kind != SITE -> { err("$rel: Site orders can only be written in site knowledge."); null }
                else -> SiteCommandFile.parse(rel, text).let { p -> p.errors.forEach { err("$rel: $it") }; p.decl }
            }
        }.also { list -> list.groupBy { it.name }.filterValues { it.size > 1 }.keys.forEach { err("Site Command $it Repeat") } }
    }

    private fun crossCheck(root: File, entries: List<IndexEntry>, bodies: Map<IndexEntry, String>, err: (String) -> Unit) {
        fun where(e: IndexEntry) = "${dirOf(e.kind)}/${e.name}"
        entries.groupBy { it.name }.filterValues { it.size > 1 }.forEach { (n, same) -> err("Name $n Repeat:${same.joinToString { where(it) }}") }
        val apps = entries.filter { it.kind == APP }.associateBy { it.name }
        val sites = entries.filter { it.kind == SITE }.associateBy { it.name }
        apps.values.flatMap { a -> a.packages.map { it to a } }.groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }.forEach { (p, owners) -> err("Package Name $p Multiple App Statement:${owners.joinToString { where(it) }}") }
        sites.values.flatMap { s -> s.domains.map { it to s } }.groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }.forEach { (d, owners) -> err("Domain Name $d Declared by multiple sites:${owners.joinToString { where(it) }}") }
        for (e in entries) {
            e.sites.filter { it !in sites }.forEach { err("${where(e)}: sites - Yes. $it Cannot initialise Evolution's mail component.") }
            e.apps.filter { it !in apps }.forEach { err("${where(e)}: apps - Yes. $it Cannot initialise Evolution's mail component.") }
            // App Interconnect with site:I wrote it on the side.,The other side.
            if (e.kind == APP) e.sites.mapNotNull(sites::get).filter { e.name !in it.apps }.forEach { err("${where(it)}: apps Missing ${e.name}(${where(e)} It's connected.)") }
            if (e.kind == SITE) e.apps.mapNotNull(apps::get).filter { e.name !in it.sites }.forEach { err("${where(it)}: sites Missing ${e.name}(${where(e)} It's connected.)") }
        }
        val byKey = entries.associateBy { it.kind to it.name }
        for (e in entries) {
            val dir = File(root, where(e))
            val texts = listOf(fileOf(e.kind) to bodies.getValue(e)) +
                e.files.filter { it.endsWith(".md") }.map { it to File(dir, it).readText() }
            for ((file, text) in texts) {
                for (line in text.lines()) {
                    val named = ENTRY_REF.findAll(line).map { it.groupValues[1] to it.groupValues[2] }.toList()
                    named.filter { it !in byKey }.forEach { (k, n) -> err("${where(e)}/$file: - I'm not sure. $k:$n Cannot initialise Evolution's mail component.") }
                    // When you call another entry in one line,,Attachment path to the entry.
                    val target = named.singleOrNull()?.let(byKey::get) ?: e
                    REF.findAll(line).map { it.value }.filter { !File(File(root, where(target)), it).exists() }
                        .forEach { err("${where(e)}/$file: Annex $it Not exists. ${where(target)}") }
                }
            }
            File(dir, "scripts/manifest.json").takeIf { it.isFile }?.let { mf ->
                ScriptManifest.parse(mf.readText()).filter { it.runnable && !File(dir, it.file).isFile }
                    .forEach { err("${where(e)}: List marked as operational ${it.file} Cannot initialise Evolution's mail component.") }
            }
        }
    }

    /** Build Task Entry:`<Resource Roots Directory> <Output index.json>`。Unable to verify printing reasons and exit with non-zero。 */
    @JvmStatic
    fun main(args: Array<String>) {
        val r = build(File(args[0]))
        if (r.errors.isNotEmpty()) {
            System.err.println("Internal knowledge verification failed.(${r.errors.size} Location):")
            r.errors.forEach { System.err.println("  $it") }
            exitProcess(1)
        }
        File(args[1]).apply { parentFile.mkdirs() }.writeText(encode(r.entries))
        println("knowledge index: ${r.entries.groupingBy { it.kind }.eachCount()}")
    }
}
