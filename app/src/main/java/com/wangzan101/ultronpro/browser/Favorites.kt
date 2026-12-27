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

/** In the "Frequently Used Websites" section: the hostname you visited when opening and whether you are logged in in ULTRON-PRO (any hostname on this website is considered logged in). */
data class FavoriteSite(val host: String, val loggedIn: Boolean)

/** User changes to "frequently used websites": self-added ([pinned], in order of joining) and removed from ([[hidden]). */
data class FavoriteEdits(val pinned: List<String> = emptyList(), val hidden: Set<String> = emptySet())

/**
 * Browser page "Frequently Used Websites": Websites added by the user appear first, followed by the sites listed in the site registration form (those visited by the agent and the user; Those who have logged in come first).
 * The same website (same registrable domain name) occupies only one slot; when opening, remove the shortest hostname.
 *
 * Only record user changes; do not modify the site registration form: removing from Frequently Used only hides display; login status, cookies, and agent registrations remain unchanged
 * (Log out and log in in the settings page under "Website Login"); If you add it back, it shows again.
 * Stored in a JSON file in the app's private directory; If the file is corrupted, restart from the empty table.
 */
class BrowserFavorites(dir: File) {
    private val file = File(dir, FILE)
    private val _edits = MutableStateFlow(load())

    val edits: StateFlow<FavoriteEdits> = _edits.asStateFlow()

    /** Add to Frequently Used: Put it at the end of your own additions; The previously removed website reappears. */
    @Synchronized
    fun add(host: String) {
        val h = norm(host) ?: return
        val site = siteKey(h)
        val e = _edits.value
        save(FavoriteEdits(e.pinned.filter { siteKey(it) != site } + h, e.hidden - site))
    }

    /** Remove from Frequently Used: Remove the ones you added yourself, and those from the registration table will no longer be displayed. */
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
        // Write the temporary file first and then rename it. If it is killed in the middle of writing, half of the file will not be left.
        AtomicFiles.write(file, json, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
    }

    companion object {
        /** The grid can be as many as this (plus a "+", so one line has four or exactly three lines). */
        const val LIMIT = 11
        private const val FILE = "browser_favorites.json"

        private fun norm(host: String): String? {
            val s = host.trim()
            if (s.isEmpty()) return null
            return WebUrlPolicy.host(if ("://" in s) s else "https://$s")
        }

        /** Tags on the same website: domain names can be registered; if you can't get them correctly, it's the hostname itself. */
        fun siteKey(host: String): String = WebUrlPolicy.registrable(host) ?: host

        /** Composite grid: those you add first (in order of addition), then follow the order in the registration table; One cell on the same website; removed items will not be displayed, up to [limit] slots. */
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

        /** [host] Is the website logged in ULTRON-PRO (any hostname of this website listed in the registration form is logged in). */
        fun loggedIn(registry: List<SiteEntry>, host: String): Boolean {
            val site = siteKey(host)
            return registry.any { it.loggedInByUser && siteKey(it.host) == site }
        }

        /** The website where [host] is located is not in [sites]. */
        fun contains(sites: List<FavoriteSite>, host: String): Boolean {
            val site = siteKey(host)
            return sites.any { siteKey(it.host) == site }
        }
    }
}
