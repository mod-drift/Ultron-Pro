package com.wangzan101.ultronpro.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.wangzan101.ultronpro.core.cap.web.ExternalLink
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * What to do if app links (such as intent:, weixin:// or other custom protocols appear in the user's browser, tel:, mailto:, app store links), parse according to the common Android intent:
 * An app connects to → and asks if the user wants to open it; If there is no → site providing an alternate URL, open it in this tab; The link clearly states the package name→ and asks if you want to go to the app store; None of the → tell the user that it cannot be opened.
 * Agent tags don't go here (as usual, just tell the model).
 */
internal object AppLinks {
    /** What needs to be done. */
    sealed interface Plan {
        /** Ask the user whether to let [appName] (null = more than one app can connect, the system lets the user choose); [store] To install it from an app store. */
        class Ask(val intent: Intent, val appName: String?, val store: Boolean) : Plan
        /** Open the alternate URL provided by the website in this tab. */
        class Fallback(val url: String) : Plan
        /** Won't open. */
        data object None : Plan
    }

    fun plan(context: Context, link: ExternalLink): Plan {
        intentOf(link)?.let { i -> handlers(context, i)?.let { return Plan.Ask(i, it.ifEmpty { null }, store = false) } }
        WebUrlPolicy.fallbackUrl(link)?.let { return Plan.Fallback(it) }
        link.packageName?.let { pkg ->
            val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")).addCategory(Intent.CATEGORY_BROWSABLE)
            handlers(context, store)?.let { return Plan.Ask(store, it.ifEmpty { null }, store = true) }
        }
        return Plan.None
    }

    /**
     * Link the corresponding system Intent. intent: Parses according to system rules, and removes specified components and selectors as per the browser's usual practice (webpages can only find apps based on the purpose of links);
     * Change the app store's web address to market:// (otherwise the browser will automatically pick it up); Press VIEW to open the rest.
     */
    private fun intentOf(link: ExternalLink): Intent? {
        val u = link.url.trim()
        val intent = when {
            u.startsWith("intent:", ignoreCase = true) -> runCatching { Intent.parseUri(u, Intent.URI_INTENT_SCHEME) }.getOrNull()
                ?.apply { component = null; selector = null }
            u.startsWith("http", ignoreCase = true) ->
                link.packageName?.let { Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$it")) }
            else -> Intent(Intent.ACTION_VIEW, Uri.parse(u))
        } ?: return null
        return intent.addCategory(Intent.CATEGORY_BROWSABLE)
    }

    /** Apps that can connect [intent] (excluding ULTRON-PRO itself): not null; Only one time is its name; more than one time is an empty string. */
    private fun handlers(context: Context, intent: Intent): String? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName != context.packageName }
        if (apps.isEmpty()) return null
        return if (apps.distinctBy { it.activityInfo.packageName }.size == 1) apps.first().loadLabel(pm).toString() else ""
    }
}
