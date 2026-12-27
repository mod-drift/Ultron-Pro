package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.model.takeWhole
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File

/**
 * What a website looks like on a browser page: name ([name], not read as null) and its origin ([rank], see [[SiteNames]),
 * The time the site icon was saved ([iconAtMs], no icon is null; The interface determines whether to reread the icon file based on it).
 */
data class SiteLook(val name: String?, val rank: Int, val iconAtMs: Long?)

/** Draw everything a website needs on the interface: name, first character of the name, background color (used if no icon) is missing, icon file, and its version. */
data class SiteFace(val host: String, val name: String, val initial: String, val color: Long, val icon: File?, val iconAtMs: Long)

/**
 * Website name and icon: Recorded when users open a webpage in the browser (name from the page, icon from the WebView received website icon), for "Frequently Used Sites" and "Recently Opened".
 * Record by hostname; Also, remember to the registrable domain (if there is no better one there), and recognize pages on different subdomains on the same website.
 * The name is stored in a JSON file in the app's private directory, and the icon is a PNG from the icons directory next to it; If the file is corrupted, restart from the empty table.
 */
class SiteLooks(dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, FILE)
    private val iconDir = File(dir, ICONS)
    private val _entries = MutableStateFlow(load())

    /** Hostname → appearance. */
    val entries: StateFlow<Map<String, SiteLook>> = _entries.asStateFlow()

    /** Note the name given on the page: only replace it if the origin is no worse than the existing one. */
    @Synchronized
    fun named(host: String, name: String, rank: Int) {
        val n = name.trim().takeIf { it.isNotEmpty() } ?: return
        var map = _entries.value
        keys(host).forEachIndexed { i, h ->
            val cur = map[h]
            // The hostname itself: the same reliable new name is also changed; Eligible domain names: only change when more reliable (pages on other subdomains do not compete for the homepage name)
            val replace = cur?.name == null || (if (i == 0) rank >= cur.rank else rank > cur.rank)
            if (replace && cur?.name != n) map = map + (h to SiteLook(n, rank, cur?.iconAtMs))
        }
        if (map != _entries.value) save(map)
    }

    /**
     * Before writing the icon to [iconFile], ask here: which hostnames should be saved to. The hostname itself does not have an icon or is saved when more than [ICON_REFRESH_MS] is stored;
     * If you don't have an icon for a registered domain, you can also save a copy. An icon is received every time you open a page, so it won't be rewritten every time.
     */
    @Synchronized
    fun iconTargets(host: String): List<String> = keys(host).filterIndexed { i, h ->
        val at = _entries.value[h]?.iconAtMs
        at == null || (i == 0 && clock() - at >= ICON_REFRESH_MS)
    }

    /** The icon file for this hostname (which may not exist yet). */
    fun iconFile(host: String): File = File(iconDir, "${host.lowercase()}.png")

    /** The icon has been written to [iconFile]. */
    @Synchronized
    fun iconSaved(host: String) {
        val h = host.lowercase()
        val cur = _entries.value[h]
        save(_entries.value + (h to SiteLook(cur?.name, cur?.rank ?: 0, clock())))
    }

    /** Draw what the website looks like: first find the hostname itself, then find the domain name that can be registered; If none exist, the name and background color are determined by the host's name. */
    fun face(host: String): SiteFace = faceOf(host, _entries.value, ::iconFile)

    @Synchronized
    fun clear() {
        iconDir.listFiles()?.forEach { it.delete() }
        save(emptyMap())
    }

    private fun load(): Map<String, SiteLook> {
        if (!file.isFile) return emptyMap()
        return try {
            (Json.parseToJsonElement(file.readText()) as? JsonObject)?.mapNotNull { (h, e) ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val rank = (o["rank"] as? JsonPrimitive)?.intOrNull ?: 0
                // Earlier names based on other page titles might be wrong (see SiteNames): discard them and wait for the homepage or declared site name to be reused
                val name = (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { rank >= SiteNames.RANK_HOME_TITLE }
                h to SiteLook(name, if (name == null) 0 else rank, (o["iconAt"] as? JsonPrimitive)?.longOrNull)
            }?.toMap().orEmpty()
        } catch (e: SerializationException) {
            emptyMap()
        }
    }

    private fun save(map: Map<String, SiteLook>) {
        _entries.value = map
        file.parentFile?.mkdirs()
        val json = JsonObject(map.mapValues { (_, l) ->
            buildJsonObject {
                l.name?.let { put("name", it) }
                put("rank", l.rank)
                l.iconAtMs?.let { put("iconAt", it) }
            }
        }).toString()
        // Write the temporary file first and then rename it. If it is killed in the middle of writing, half of the file will not be left.
        AtomicFiles.write(file, json, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
    }

    companion object {
        private const val FILE = "browser_sites.json"
        private const val ICONS = "browser_icons"
        /** Icons with the same hostname are saved only once every so long (when the website changes the icons). */
        const val ICON_REFRESH_MS = 24L * 60 * 60 * 1000

        /** The hostname itself, plus its registrable domain names (not at the same time). */
        fun keys(host: String): List<String> {
            val h = host.trim().lowercase().removePrefix("www.")
            if (h.isEmpty()) return emptyList()
            val site = WebUrlPolicy.registrable(h)
            return if (site == null || site == h) listOf(h) else listOf(h, site)
        }

        fun faceOf(host: String, looks: Map<String, SiteLook>, iconFile: (String) -> File?): SiteFace {
            val found = keys(host).mapNotNull { looks[it] }
            val name = found.firstNotNullOfOrNull { it.name } ?: SiteNames.fallback(host)
            val iconKey = keys(host).firstOrNull { looks[it]?.iconAtMs != null }
            return SiteFace(
                host, name, SiteNames.initial(name), SiteTiles.color(host),
                iconKey?.let(iconFile), iconKey?.let { looks[it]?.iconAtMs } ?: 0L,
            )
        }
    }
}

/**
 * Where does the website name come from? The more reliable it is, the bigger: the website name (og:site_name, application-name) declared on the page is the most reliable;
 * The homepage title is second (usually starting with the website name). Don't use other page titles for naming: Which section is the title of the website name or login/error page
 * The last part often uses page names like "Unified Login," which can misname the website. If not, use the hostname to push one.
 */
object SiteNames {
    const val RANK_DECLARED = 3
    /** Names with origins lower than their names (previously recorded by other page titles) are no longer used; discard them when reading (see [SiteLooks]). */
    const val RANK_HOME_TITLE = 2
    /** If the name is too long, you can cut out so many characters (one grid cell can't fit more). */
    const val MAX_LEN = 12

    /** Common separators between website names and page names in titles: horizontal lines with spaces on both sides, colons, or vertical lines, underscores, and spacers. */
    private val SEPARATORS = Regex("""\s+[-\u2013\u2014:\uff1a]\s+|\s*[|\uff5c_\u00b7\u2022]\s*""")

    /** From what you read on the page, choose a name and its origin: the website name or the first paragraph of the homepage title; Cannot be selected as null. */
    fun pick(declared: String?, title: String?, homePage: Boolean): Pair<String, Int>? {
        clean(declared)?.let { return it to RANK_DECLARED }
        if (!homePage) return null
        val first = title?.split(SEPARATORS)?.firstNotNullOfOrNull(::clean) ?: return null
        return first to RANK_HOME_TITLE
    }

    /** Reading the website name and title in the main page framework results in the JSON of {site, title} (with an additional layer of string wrapped in evaluateJavascript). */
    val SCRIPT = """(function(){try{function m(s){var e=document.querySelector(s);return e&&e.content?String(e.content):'';}
return JSON.stringify({site:m('meta[property="og:site_name"]')||m('meta[name="application-name"]')||m('meta[name="apple-mobile-web-app-title"]'),title:String(document.title||'')});}catch(x){return null;}})()"""

    /** Result of parsing [SCRIPT]: (Declared website name, title); Cannot read as null. */
    fun parse(raw: String?): Pair<String?, String?>? {
        val inner = runCatching { (Json.parseToJsonElement(raw ?: return null) as? JsonPrimitive)?.takeIf { it.isString }?.content }.getOrNull() ?: return null
        val o = runCatching { Json.parseToJsonElement(inner) as? JsonObject }.getOrNull() ?: return null
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        return str("site") to str("title")
    }

    /** Homepage counts as the path is empty or / */
    fun isHomePage(url: String): Boolean {
        val path = runCatching { java.net.URI(url.trim()).rawPath }.getOrNull().orEmpty()
        return path.isEmpty() || path == "/"
    }

    /** If you don't see the name: you can register a domain without the suffix (shop.example.com → example); IP addresses and other items remain as is. */
    fun fallback(host: String): String {
        val h = host.trim().lowercase().removePrefix("www.")
        if ('.' !in h || h.startsWith("[") || h.all { it.isDigit() || it == '.' }) return h
        WebUrlPolicy.registrable(h)?.let { return it.substringBefore('.') }
        return h.substringBeforeLast('.')
    }

    /** The first character of the name (capital Western letter). */
    fun initial(name: String): String {
        val cp = name.trim().codePointAt0() ?: return "?"
        return String(Character.toChars(cp)).uppercase()
    }

    private fun String.codePointAt0(): Int? = if (isEmpty()) null else codePointAt(0)

    private fun clean(s: String?): String? {
        val t = s?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (t.length > MAX_LEN) t.takeWhole(MAX_LEN).trimEnd() else t
    }
}

/** When there is no icon, the background color of the website box: always select one by hostname (excluding www), and the same website is the same every time. */
object SiteTiles {
    /** It can cover several colors of white text (ARGB) under both light and dark colors. */
    val PALETTE = listOf(
        0xFFE5533D, 0xFFF08A24, 0xFFC9A100, 0xFF2E9E5B, 0xFF16A0A0,
        0xFF2F7DE1, 0xFF5B5BD6, 0xFF9A4FD0, 0xFFD6457F, 0xFF6B7280,
    )

    fun color(host: String): Long {
        val key = host.trim().lowercase().removePrefix("www.")
        // FNV-1a: Similar hostnames can also be separated, and the result is the same each time
        var h = 0x811C9DC5.toInt()
        for (ch in key) h = (h xor ch.code) * 0x01000193
        return PALETTE[Math.floorMod(h, PALETTE.size)]
    }
}
