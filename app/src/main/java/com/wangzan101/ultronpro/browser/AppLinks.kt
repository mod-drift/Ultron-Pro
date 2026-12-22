package com.wangzan101.ultronpro.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.wangzan101.ultronpro.core.cap.web.ExternalLink
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy

/**
 * What about the connection to the App that jumps in the user browser (intent:, weixin://, tel:, mailto:, app store link) and is then sorted by the general Android Intent:
 * There is an App link → Ask the user if they want to open it; No → The website gives an alternative URL and open it in this tab; The link states the package name → Ask if they want to go to the app store; None → Tell the user that it cannot be opened.
 * The Agent label does not go here (still does not jump, tell the model).
 */
internal object AppLinks {
    /** What to do. */
    sealed interface Plan {
        /** Ask the user if he wants to open it by [appName] (null = more than one App can be connected, the system allows the user to choose); [store] means going to the app store to install. */
        class Ask(val intent: Intent, val appName: String?, val store: Boolean) : Plan
        /** Open the alternative URL provided by the website in this tab. */
        class Fallback(val url: String) : Plan
        /** It can't be opened. */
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
     * The system Intent corresponding to the link. intent: parse according to system rules, and remove specified components and selectors according to common browser practices (webpages can only find apps based on the purpose of the link);
     * Change the web address of the app store to market:// (otherwise it will be picked up by the browser itself); press VIEW to open the rest.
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

    /** Apps that can receive [intent] (not counting ULTRON-PRO itself): if there is not one, it is null; if there is only one, it is its name, if there is more than one, it is an empty string. */
    private fun handlers(context: Context, intent: Intent): String? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName != context.packageName }
        if (apps.isEmpty()) return null
        return if (apps.distinctBy { it.activityInfo.packageName }.size == 1) apps.first().loadLabel(pm).toString() else ""
    }
}
