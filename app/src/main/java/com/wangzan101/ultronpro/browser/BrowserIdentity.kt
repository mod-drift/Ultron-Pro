package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 *Whether the browser page uses the mobile version or the computer version:
 * - Users view the default mobile phone version themselves; the website that is changed to a "more" version is posted on [UserSiteModes] and will be used on the next version;
 * - The entire tag is taken (ULTRON-PRO) while the identity of the ULTRON-PRO is gone ([agentMobile]) when it is "to get ULTRON-PRO login" (opening an unlogged site from a common site)
 * The cookie left by logging in is the same version of the website you see when ULTRON-PRO is serving, and ULTRON-PRO is also logged in there.
 * Agent does not look here, press the same old copy (default computer version) as the site.
 */
object BrowserIdentity {
    /** Returns true to use the mobile version. */
    fun mobile(loginForUltronPro: Boolean, agentMobile: Boolean, userDesktop: Boolean): Boolean =
        if (loginForUltronPro) agentMobile else !userDesktop

    /** Open from a common website: Unlogged-in "to ULTRON-PRO login" */
    fun loginFlow(site: FavoriteSite): Boolean = !site.loggedIn
}

/**
 * The user switches to the computer version of the website in the browser page (default mobile version). According to the host name, remove the www. at the beginning; follow the superior subdomain name
 * (example.com, m.example.com is also in computer version). The Agent is separated and not affected.
 * There is a JSON file in a private App directory, broken from an empty table.
 */
class UserSiteModes(dir: File) {
    private val file = File(dir, FILE)
    private val desktop = LinkedHashSet<String>()

    init {
        runCatching {
            if (file.isFile) {
                (Json.parseToJsonElement(file.readText()) as? JsonArray)?.forEach { e ->
                    (e as? JsonPrimitive)?.contentOrNull?.let(::key)?.let { desktop += it }
                }
            }
        }
    }

    @Synchronized
    fun isDesktop(host: String?): Boolean {
        var h = host?.let(::key) ?: return false
        while (true) {
            if (h in desktop) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** Note which version of this website is used; when switching back to the mobile version, delete the record of the upper-level domain name together, otherwise it will follow the higher-level domain name. */
    @Synchronized
    fun set(host: String, desktop: Boolean) {
        val k = key(host) ?: return
        if (desktop) this.desktop += k
        else this.desktop.removeAll { k == it || k.endsWith(".$it") }
        save()
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, JsonArray(desktop.map(::JsonPrimitive)).toString(), durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
    }

    private companion object {
        const val FILE = "browser_site_modes.json"

        fun key(host: String): String? =
            host.trim().trimEnd('.').lowercase().removePrefix("www.").takeIf { it.isNotEmpty() && ' ' !in it && '/' !in it }
    }
}
