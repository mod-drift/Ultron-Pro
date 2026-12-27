package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.core.workspace.AtomicFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Which browser page should be used for mobile or desktop versions:
 * - Users browse the default mobile version themselves; In 'More', mark the desktop version of the website as [UserSiteModes], and next time use the PC version as well;
 * - When "Log in to ULTRON-PRO" (opening a website you haven't logged in from a frequently used site), the entire label follows the identity used when using ULTRON-PRO ([agentMobile]),
 *   The cookies left after login are the same website as the one ULTRON-PRO sees when handling tasks, and ULTRON-PRO is also logged in.
 * The agent's own tags don't look at this here; just follow the site and keep the same (default is desktop version).
 */
object BrowserIdentity {
    /** Return true to mobile version. */
    fun mobile(loginForUltronPro: Boolean, agentMobile: Boolean, userDesktop: Boolean): Boolean =
        if (loginForUltronPro) agentMobile else !userDesktop

    /** Open from your commonly used website: if you haven't logged in yet, go to 'Log in to ULTRON-PRO.' */
    fun loginFlow(site: FavoriteSite): Boolean = !site.loggedIn
}

/**
 * Users switch to the desktop version of the website in the browser page (default is the mobile version). Record by hostname, remove the starting 'www.'; Subdomains follow their superiors
 * (Remembered example.com, m.example.com also uses the PC version.) Separate deposits from the Agent and do not affect each other.
 * It exists in a JSON file in the app's private directory. If it gets corrupted, it starts from an empty table.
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

    /** Note which version of the website you use; When switching back to the mobile version, remove the records of the parent domain as well; otherwise, it will follow the higher-level domain. */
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
