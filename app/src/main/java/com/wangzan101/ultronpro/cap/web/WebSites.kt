package com.wangzan101.ultronpro.cap.web

import android.content.Context
import android.webkit.WebView

/** Site registration form and web page cache; the registration form is the one in the process (given by the App, shared by the browser and tag pool). */
object WebSites {
    fun registry(context: Context): SiteRegistry = WebOwner.of(context).webSites

    /**
     * Clear the cache of ultronpro web page configuration. The cache is shared by the entire configuration. If you give one view, clear it all: If there is one open in [open], use it.
     * When not available, temporarily open an invisible tag with the same configuration to clear, and close it after use. Called by the main thread.
     */
    fun clearCache(context: Context, open: List<WebView> = emptyList()) {
        open.firstOrNull()?.let {
            runCatching { it.clearCache(true) }
            return
        }
        val tmp = WebTab(context.applicationContext, "clear", "settings")
        try {
            runCatching { tmp.view.clearCache(true) }
        } finally {
            tmp.destroy()
        }
    }
}
