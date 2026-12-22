package com.wangzan101.ultronpro.eval

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Model website for assessment(Test Package assets It's... `eval-site/<Site>/`):One per station. `<Site>.ultronpro-eval.test` Domain Name,Browser for task only by evaluation
 * (`EvalHooks.webAssetLoaders`), do not use the network. `.test` is a reserved suffix and does not exist on the real network.
 * For files that cannot be found in the site, go to `eval-site/shared/` to find: `common.js` (which records the submitted content into the web page storage of this site) and `log.html` (lists the recorded content, which is shared by all sites,
 * Here. web_has Check). Checklist of the title `https://<Site>.ultronpro-eval.test/log.html`。
 */
object EvalSites {
    const val SUFFIX = ".ultronpro-eval.test"
    val SITES = listOf("shop", "account", "health", "express", "office", "travel")

    val origins = SITES.map { "https://$it$SUFFIX" }

    fun loaders(context: Context): List<WebViewAssetLoader> = SITES.map { site ->
        WebViewAssetLoader.Builder().setDomain("$site$SUFFIX").addPathHandler("/", Files(context, site)).build()
    }

    /** Clear the web page storage of the simulation website before starting each question: the submissions and logins recorded in the previous question and the previous round will not be retained for this question. */
    suspend fun clearStorage() = withContext(Dispatchers.Main) {
        origins.forEach { WebStorage.getInstance().deleteOrigin(it) }
    }

    private class Files(private val context: Context, private val site: String) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val name = path.substringBefore('?').ifEmpty { "index.html" }.let { if (it.endsWith("/")) it + "index.html" else it }
            if (".." in name) return null
            val stream = listOf("eval-site/$site/$name", "eval-site/shared/$name")
                .firstNotNullOfOrNull { runCatching { context.assets.open(it) }.getOrNull() } ?: return null
            return WebResourceResponse(mime(name), "utf-8", stream)
        }

        private fun mime(name: String) = when (name.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
