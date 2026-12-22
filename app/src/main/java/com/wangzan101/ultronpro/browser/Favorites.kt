package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.cap.web.SiteEntry
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** The main location of the site is the main location of the site, which is the main location of the site, and whether it is registered in the ULTRON-PRO (any host name of the site is on the site). */
data class FavoriteSite(val host: String, val loggedIn: Boolean)

/** User changes to "common website": added ([pinned], in order of accession) and removed from ([hidden]). */
data class FavoriteEdits(val pinned: List<String> = emptyList(), val hidden: Set<String> = emptySet())

/**
 * Browser page "A common website": Users add websites that are in front of them, followed by sites in the site registration form (Agent and user access; login is in front).
 * The same website (the same registrable domain name) only occupies one space. When opening, go to the shortest host name among them.
 *
 * Only user changes, no moving site registration form: removes only non-shows from the usual, and login status, Cookie and Agent are the same
 * (Exit login done on the set page "Web login"); add it back and then show it again.
 * There is a JSON file in the App private directory; the file is broken and restarts from the empty list.
 */
class BrowserFavorites(dir: File) {
    private val file = File(dir, FILE)
    private val _edits = MutableStateFlow(load())

    val edits: StateFlow<FavoriteEdits> = _edits.asStateFlow()

    /** Add commonly used: Put it at the end of what you add; the website that has been removed before will be redisplayed. */
    @Synchronized
    fun add(host: String) {
        val h = norm(host) ?: return
        val site = siteKey(h)
        val e = _edits.value
        save(FavoriteEdits(e.pinned.filter { siteKey(it) != site } + h, e.hidden - site))
    }

    /** Remove from common: remove the ones added by yourself, and those from the registration list will no longer be displayed. */
    @Synchronized
    fun remove(host: String) {
        val h = norm(host) ?: return
        val site = siteKey(h)
        val e = _edits.value
        save(FavoriteEdits(e.pinned.filter { siteKey(it) != site }, e.hidden + site))
    }

    private fun load(): FavoriteEdits {
        if (!file.isFile) return FavoriteEdits()
        return try {
            val o = Json.parseToJsonElement(file.readText()) as? JsonObject ?: return FavoriteEdits()
            fun list(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.let(::norm) }
            FavoriteEdits(list("pinned").distinct(), list("hidden").toSet())
        } catch (e: SerializationException) {
            FavoriteEdits()
        }
    }

    private fun save(e: FavoriteEdits) {
        _edits.value = e
        file.parentFile?.mkdirs()
        val json = buildJsonObject {
            put("pinned", JsonArray(e.pinned.map(::JsonPrimitive)))
            put("hidden", JsonArray(e.hidden.sorted().map(::JsonPrimitive)))
        }.toString()
        // Write the temporary file first and then rename it. If it is killed halfway through writing, half of the file will not be left.
        AtomicFiles.write(file, json, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
    }

    companion object {
        /** The Internet is so many (one more "+" and four in one line and three in three). */
        const val LIMIT = 11
        private const val FILE = "browser_favorites.json"

        private fun norm(host: String): String? {
            val s = host.trim()
            if (s.isEmpty()) return null
            return WebUrlPolicy.host(if ("://" in s) s else "https://$s")
        }

        /** The mark of the same website: the registrable domain name, sometimes the host name itself. */
        fun siteKey(host: String): String = WebUrlPolicy.registrable(host) ?: host

        /** Synthetic grid: Add the ones you add first (in order of joining), and then follow the order of the registration form; one grid for the same website, removed ones will not be displayed, up to [limit] grids. */
        fun combine(edits: FavoriteEdits, registry: List<SiteEntry>, limit: Int = LIMIT): List<FavoriteSite> {
            val bySite = registry.groupBy { siteKey(it.host) }
            fun loggedIn(site: String) = bySite[site].orEmpty().any { it.loggedInByUser }
            val out = LinkedHashMap<String, FavoriteSite>()
            for (h in edits.pinned) {
                val site = siteKey(h)
                if (site !in out) out[site] = FavoriteSite(h, loggedIn(site))
            }
            for (e in registry) {
                val site = siteKey(e.host)
                if (site in out || site in edits.hidden) continue
                val host = bySite[site].orEmpty().minBy { it.host.length }.host
                out[site] = FavoriteSite(host, loggedIn(site))
            }
            return out.values.take(limit)
        }

        /** [host] Is the website where it is located logged in in ULTRON-PRO (any host name of this website in the registration table is logged in). */
        fun loggedIn(registry: List<SiteEntry>, host: String): Boolean {
            val site = siteKey(host)
            return registry.any { it.loggedInByUser && siteKey(it.host) == site }
        }

        /** Is the website where [host] is located in [sites]? */
        fun contains(sites: List<FavoriteSite>, host: String): Boolean {
            val site = siteKey(host)
            return sites.any { siteKey(it.host) == site }
        }
    }
}
