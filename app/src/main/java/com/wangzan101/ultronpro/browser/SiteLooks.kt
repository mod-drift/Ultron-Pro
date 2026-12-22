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
 * What a website looks like on a browser page: name ([name], null if not read) and its origin ([rank], see [SiteNames]),
 * The time the website icon is saved ([iconAtMs], if there is no icon, it is null; the interface uses it to determine whether to reread the icon file).
 */
data class SiteLook(val name: String?, val rank: Int, val iconAtMs: Long?)

/** Everything you need to draw a website on the interface: name, first character of the name, background color (used when there is no icon), icon file and its version. */
data class SiteFace(val host: String, val name: String, val initial: String, val color: Long, val icon: File?, val iconAtMs: Long)

/**
 * The name and icon of the website: The user takes note of the page when opening the page on the browser page (name from page, icon from website icon received by WebView) for the Common Website "Recently Open".
 * According to the host name; at the same time, note it on the registrable domain name (if there is no better one there), and the pages of other sub-domain names of the same website will also be recognized.
 * The name is stored in a JSON file in the App private directory, and the icon is a PNG in the icons directory next to it; if the file is damaged, start over from the empty list.
 */
class SiteLooks(dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, FILE)
    private val iconDir = File(dir, ICONS)
    private val _entries = MutableStateFlow(load())

    /** hostname → looks like. */
    val entries: StateFlow<Map<String, SiteLook>> = _entries.asStateFlow()

    /** Write down the name given on the page: change it only if the origin is no worse than the existing one. */
    @Synchronized
    fun named(host: String, name: String, rank: Int) {
        val n = name.trim().takeIf { it.isNotEmpty() } ?: return
        var map = _entries.value
        keys(host).forEachIndexed { i, h ->
            val cur = map[h]
            // The host name itself: also changes to new names that are equally reliable; registrable domain names: only change when more reliable (pages with other subdomain names do not compete for the name of the homepage)
            val replace = cur?.name == null || (if (i == 0) rank >= cur.rank else rank > cur.rank)
            if (replace && cur?.name != n) map = map + (h to SiteLook(n, rank, cur?.iconAtMs))
        }
        if (map != _entries.value) save(map)
    }

    /**
     * Before writing the icon into [iconFile], ask here: which host names should be saved to. The host name itself does not have an icon, or it exceeds [ICON_REFRESH_MS];
     * A register domain name is also stored when there is no icon. An icon is received every page that is opened, so that it is not rewrited every time.
     */
    @Synchronized
    fun iconTargets(host: String): List<String> = keys(host).filterIndexed { i, h ->
        val at = _entries.value[h]?.iconAtMs
        at == null || (i == 0 && clock() - at >= ICON_REFRESH_MS)
    }

    /** The icon file for this hostname (may not exist yet). */
    fun iconFile(host: String): File = File(iconDir, "${host.lowercase()}.png")

    /** The icon has been written into [iconFile]. */
    @Synchronized
    fun iconSaved(host: String) {
        val h = host.lowercase()
        val cur = _entries.value[h]
        save(_entries.value + (h to SiteLook(cur?.name, cur?.rank ?: 0, clock())))
    }

    /** Draw the desired look of this website: first find the host name itself, and then find the registrable domain name; when neither is found, the name and background color are recommended according to the host name. */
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
                // Earlier names that were named under different page headings may be wrong (see SiteNames): drop them, wait for the front page or the declared website to be renamed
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
        // Write the temporary file first and then rename it. If it is killed halfway through writing, half of the file will not be left.
        AtomicFiles.write(file, json, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
    }

    companion object {
        private const val FILE = "browser_sites.json"
        private const val ICONS = "browser_icons"
        /** The icon of the same host name is only re-saved after such a long time (when the website changes the icon). */
        const val ICON_REFRESH_MS = 24L * 60 * 60 * 1000

        /** The hostname itself, plus its registrable domain name (not simultaneously). */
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
 * Where does the name of the website come from, the more reliable the [rank] is: the website name (og:site_name, application-name) declared on the page is the most reliable;
 * The title of the home page comes second (mostly starting with the website name). The titles of other pages are not used for naming: it is not clear which paragraph is the website name, and the titles of pages such as login and error
 * The last paragraph is often a page name like "Unional Login" and it misnames the website.
 */
object SiteNames {
    const val RANK_DECLARED = 3
    /** The name whose origin is below it (recorded earlier according to the title of other pages) is no longer used and is discarded when read in (see [SiteLooks]). */
    const val RANK_HOME_TITLE = 2
    /** So many characters are cut off when the name is too long (no more can fit in one cell in the grid). */
    const val MAX_LEN = 12

    /** Commonly used separations between the website name and the page name in the title: horizontal lines with spaces on both sides, colons, or vertical lines, underlines, and spacers. */
    private val SEPARATORS = Regex("""\s+[-–—:：]\s+|\s*[|｜_·•]\s*""")

    /** Select a name and its origin from what is read on the page: the declared website name, or the first paragraph of the homepage title; null if not selected. */
    fun pick(declared: String?, title: String?, homePage: Boolean): Pair<String, Int>? {
        clean(declared)?.let { return it to RANK_DECLARED }
        if (!homePage) return null
        val first = title?.split(SEPARATORS)?.firstNotNullOfOrNull(::clean) ?: return null
        return first to RANK_HOME_TITLE
    }

    /** A read-only script that reads the website name and title in the main frame of the page. The result is the JSON of {site, title} (wrapped with a layer of string through evaluateJavascript). */
    val SCRIPT = """(function(){try{function m(s){var e=document.querySelector(s);return e&&e.content?String(e.content):'';}
return JSON.stringify({site:m('meta[property="og:site_name"]')||m('meta[name="application-name"]')||m('meta[name="apple-mobile-web-app-title"]'),title:String(document.title||'')});}catch(x){return null;}})()"""

    /** Result of parsing [SCRIPT]: (declared website name, title); cannot be read as null. */
    fun parse(raw: String?): Pair<String?, String?>? {
        val inner = runCatching { (Json.parseToJsonElement(raw ?: return null) as? JsonPrimitive)?.takeIf { it.isString }?.content }.getOrNull() ?: return null
        val o = runCatching { Json.parseToJsonElement(inner) as? JsonObject }.getOrNull() ?: return null
        fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        return str("site") to str("title")
    }

    /** When the path is empty or /, the homepage is calculated. */
    fun isHomePage(url: String): Boolean {
        val path = runCatching { java.net.URI(url.trim()).rawPath }.getOrNull().orEmpty()
        return path.isEmpty() || path == "/"
    }

    /** When the name is not read: the registered domain name can be removed with the suffix (shop.example.com → example); the IP, etc. remain unchanged. */
    fun fallback(host: String): String {
        val h = host.trim().lowercase().removePrefix("www.")
        if ('.' !in h || h.startsWith("[") || h.all { it.isDigit() || it == '.' }) return h
        WebUrlPolicy.registrable(h)?.let { return it.substringBefore('.') }
        return h.substringBeforeLast('.')
    }

    /** The first character of the name (in Western capital letters). */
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

/** The background color of the website box when there is no icon: Fixed selection according to the host name (excluding www), the same website will be the same every time. */
object SiteTiles {
    /** Several colors (ARGB) that can suppress white text in both dark and light colors. */
    val PALETTE = listOf(
        0xFFE5533D, 0xFFF08A24, 0xFFC9A100, 0xFF2E9E5B, 0xFF16A0A0,
        0xFF2F7DE1, 0xFF5B5BD6, 0xFF9A4FD0, 0xFFD6457F, 0xFF6B7280,
    )

    fun color(host: String): Long {
        val key = host.trim().lowercase().removePrefix("www.")
        // FNV-1a: Similar host names can also be separated, and the results will be the same every time.
        var h = 0x811C9DC5.toInt()
        for (ch in key) h = (h xor ch.code) * 0x01000193
        return PALETTE[Math.floorMod(h, PALETTE.size)]
    }
}
