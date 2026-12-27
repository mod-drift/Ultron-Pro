package com.wangzan101.ultronpro.cap.web

import android.content.Context
import android.webkit.WebView

/** Site registration forms and webpage caching; The registration form is the one in the process (provided by the app, shared by the browser and tag pool). */
object WebSites {
    fun registry(context: Context): SiteRegistry = WebOwner.of(context).webSites

    /**
     * Clear the cache of the ultronpro web configuration settings. The cache is shared by the entire configuration; just give one view and clear them all: if there are any open in [open], use it.
     * If not, temporarily open an invisible tag with the same configuration to clear it, then close it when used. Main thread call.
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
