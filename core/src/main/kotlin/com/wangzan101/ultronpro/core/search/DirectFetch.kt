package com.wangzan101.ultronpro.core.search

import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.net.awaitBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException

/**
 * Without any service, directly fetch a page via HTTP, and HTML is read into text via [HtmlReader]; Plain text, JSON, and XML are provided as-is.
 * No scripting: Non-2xx content, non-webpage content, or content that needs to run scripts to generate (or blocked) counts as not being fetched. web_fetch has the model switch to a browser.
 * The main text itself is not counted: static pages that are already short are given as usual, see [needsScripts].
 */
class DirectFetch(private val client: OkHttpClient = NetProxy.shared.client()) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val target = WebFetch.parseUrl(url)
            ?: return WebFetchResult.Failure("invalid_url", "Enter an HTTP or HTTPS address.")
        val request = Request.Builder().url(target)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
            .get().build()
        return try {
            client.newCall(request).awaitBody(TIMEOUT_SEC) { read(target.toString(), it) }
        } catch (e: IOException) {
            WebFetchResult.Failure("unreachable", "The page could not be reached (${e.javaClass.simpleName}).")
        }
    }

    private fun read(requested: String, response: Response): WebFetchResult {
        val final = response.request.url.toString()
        if (!response.isSuccessful) {
            return WebFetchResult.Failure("http_error", "The page returned HTTP ${response.code}.")
        }
        val body = response.body ?: return WebFetchResult.Failure("no_text", "The page returned no content.")
        val type = body.contentType()
        val mime = type?.let { "${it.type}/${it.subtype}".lowercase() }
        val source = body.source()
        // If you exceed the limit, only read the first ones: the main text on long pages is mostly at the front, and if the whole page fails, you get nothing; Unread data is told to the model by [WebPage.cut].
        val cut = source.request(MAX_BYTES + 1)
        val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_BYTES))
        return when {
            mime == null || mime == "text/html" || mime == "application/xhtml+xml" -> {
                val doc = Jsoup.parse(bytes.inputStream(), type?.charset()?.name(), final)
                // Signs of script should be checked before reading the main text: script and noscript will be removed when reading
                val signs = ScriptSigns(doc.select("noscript").isNotEmpty(), doc.select("script").sumOf { it.data().length })
                val page = HtmlReader.read(doc)
                if (needsScripts(page.text, signs)) {
                    WebFetchResult.Failure(
                        "no_text",
                        "Only ${page.text.length} characters of text came back without running the page's scripts; " +
                            "the page probably needs JavaScript, a sign-in, or blocks plain fetches.",
                    )
                } else {
                    WebFetchResult.Success(WebPage(requested, final, page.title, page.text, page.links, cut))
                }
            }
            mime.startsWith("text/") || mime.endsWith("/json") || mime.endsWith("+json") || mime.endsWith("/xml") || mime.endsWith("+xml") -> {
                val text = String(bytes, type.charset() ?: Charsets.UTF_8).trim()
                if (text.isEmpty()) WebFetchResult.Failure("no_text", "The page returned no text.")
                else WebFetchResult.Success(WebPage(requested, final, "", text, cut = cut))
            }
            else -> WebFetchResult.Failure("unsupported_content", "The address returned $mime, not a readable page.")
        }
    }

    internal data class ScriptSigns(val noscript: Boolean, val inlineScriptChars: Int)

    companion object {
        /**
         * Does the main text read without running the script capture the content: not a single word; Or there are few words, and the page looks like it relies on scripts to produce content
         * (There may be `<noscript>` prompts, or inline scripts longer than the main text, such as single-page application shells or human-machine verification pages.) Pages with few words but without these signs are already short.
         */
        internal fun needsScripts(text: String, signs: ScriptSigns): Boolean =
            text.isEmpty() || (text.length < MIN_HTML_CHARS && (signs.noscript || signs.inlineScriptChars > text.length))

        /** Reading only a few bytes: enough HTML for a long article, without dragging down an entire huge file. */
        private const val MAX_BYTES = 3L * 1024 * 1024
        /** When HTML reads fewer than this many words, look for signs that scripting is needed (see [needsScripts]). */
        const val MIN_HTML_CHARS = 200
        private const val TIMEOUT_SEC = 30
        /** Many websites refuse unrecognized clients: report via Chrome on Android. */
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
