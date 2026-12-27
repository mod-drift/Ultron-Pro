package com.wangzan101.ultronpro.cap.web

import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * Exit the site: do your best. The system interface can only read the cookie name by URL, but cannot read the path, domain, or HttpOnly details.
 * Therefore, for each cookie read from this hostname and its parent domain (up to the domain name that can be registered), write an expiration record for "Belongs only to the host" and "Belongs to the entire domain" respectively.
 * Then clear the web storage from these sources. Some websites may still be logged in; a thorough removal is done using [logoutAll].
 * [cookies], [[storage] configured with the ultronpro web page (see [WebTab.cookieManager]); Main thread call.
 */
class WebLogin(private val cookies: CookieManager, private val storage: WebStorage, private val registry: SiteRegistry?) {

    /** Returns the number of cookies that expired (by name). */
    fun logout(host: String): Int {
        val h = WebUrlPolicy.host("https://${host.trim()}") ?: return 0
        var expired = 0
        for (d in domainsFor(h)) {
            for (scheme in listOf("https", "http")) {
                val url = "$scheme://$d/"
                val names = cookieNames(cookies.getCookie(url))
                for (name in names) expiryLines(name, d).forEach { cookies.setCookie(url, it) }
                if (scheme == "https") expired += names.size
                storage.deleteOrigin("$scheme://$d")
            }
            storage.deleteOrigin("https://www.$d")
        }
        cookies.flush()
        registry?.remove(h)
        return expired
    }

    /**
     * Exit all webpage data and clear it: all cookies (including session cookies), all webpage storage and [views] cache (cache is shared by the entire webpage configuration,
     * Give a view and clear all of them), and the HTTP authentication account remembered in [database] will be cleared from the site registration form. Still doing my best.
     */
    fun logoutAll(views: List<WebView> = emptyList(), database: WebViewDatabase? = null) {
        cookies.removeSessionCookies(null)
        cookies.removeAllCookies(null)
        cookies.flush()
        storage.deleteAllData()
        views.forEach { runCatching { it.clearCache(true) } }
        database?.let { runCatching { it.clearHttpAuthUsernamePassword() } }
        registry?.clear()
    }

    companion object {
        /** hostname and its various parent domains, until the domain name can be registered; When it cannot recognize a registrable domain, it is only itself. */
        fun domainsFor(host: String): List<String> {
            val top = WebUrlPolicy.registrable(host) ?: return listOf(host)
            val out = mutableListOf<String>()
            var d = host
            while (true) {
                out += d
                if (d == top || !d.contains('.')) break
                d = d.substringAfter('.')
            }
            return out
        }

        /** Cookies with names in the head, deduplication, and order preserved. */
        fun cookieNames(header: String?): List<String> =
            header.orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct()

        /** There are two ways to make a cookie expire: one belonging only to the host and one belonging to the entire domain. */
        fun expiryLines(name: String, domain: String) = listOf(
            "$name=; Max-Age=0; Path=/",
            "$name=; Max-Age=0; Path=/; Domain=.$domain",
        )
    }
}
