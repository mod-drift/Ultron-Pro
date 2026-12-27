package com.wangzan101.ultronpro.cap.web

import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.wangzan101.ultronpro.core.cap.web.PageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.coroutines.resume

/** Check by number before clicking: click to get ([x], [[y] is the top-level viewport CSS pixel), covered by another element, outside the viewport, or no longer present. */
sealed interface HitResult {
    data class Hit(val x: Int, val y: Int) : HitResult
    data class Obscured(val byName: String) : HitResult
    data object Offscreen : HitResult
    data object Gone : HitResult
}

/** Obstacle determination: whether the page has a password box and the full address of the cross-source frame. */
data class PageFacts(val passwordField: Boolean, val frameUrls: List<String>)

/** Current value of the input box; Password boxes only provide length. */
sealed interface FieldValue {
    data class Text(val value: String) : FieldValue
    data class Password(val length: Int) : FieldValue
    data object NotAField : FieldValue
}

/**
 * App side of the page script assets/web/page.js: inject, call, and poll asynchronous results. The script written by the model does not go through here
 * (Read scripts and page scripts run in their own isolated worlds), only our own fixed code is called here.
 * The system supports injecting at the start of each document (before the page's own script; the original entry point is not modified by the page first); otherwise, it is injected after loading is complete.
 * There is only one randomly named bridge function on the page, and you need a key known only here to access the interface; The page doesn't provide any entry points to the app,
 * All results are retrieved here via evaluateJavascript. If the main document is changed but the script is absent, the next call will automatically inject the auto-inject.
 */
/**
 * [useDocumentStart] If set to false, injection is only done after loading is complete (the system does not support injecting documents when they start; Testing also uses it).
 * [downloadsOnly] When set to true, only the parts needed for download are installed on the page (read blob:, get the download name), and do not use the DOM for screen reading: the user's own browser uses it.
 */
class PageScript(private val tab: WebTab, private val useDocumentStart: Boolean = true, private val downloadsOnly: Boolean = false) {
    /** The name of the bridge function on the page; After loading is complete, each document is replaced with one (including the key) during injection, and the document is fixed to the same pair as when injected. */
    @Volatile internal var bridgeName = newBridgeName()
        private set
    @Volatile private var secret = UUID.randomUUID().toString()
    private val source: String by lazy {
        tab.view.context.assets.open(ASSET).bufferedReader().use { it.readText() }
    }
    private val bootstrap: String get() =
        "(\n$source\n)(${quote(bridgeName)},${quote(secret)}${if (downloadsOnly) ",{downloadsOnly:true}" else ""})"
    private var documentStartRegistered = false

    /** Whether to start injection via the document; When false, the page script may modify the global object before this script. */
    var documentStart: Boolean = false
        private set

    /** Register documents to start injection (only once) and inject if the current document is not yet present. */
    suspend fun install() {
        withContext(Dispatchers.Main) { registerDocumentStart() }
        if (!present()) inject()
    }

    /**
     * Register only the document to start injection (only once; Main thread), the current document does not matter: tags are just created but not loaded yet, but they are present from page one.
     * If the system doesn't support it, do nothing; leave the script for the first call to inject it.
     */
    fun registerDocumentStart() {
        if (documentStartRegistered) return
        documentStartRegistered = true
        if (useDocumentStart && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(tab.view, bootstrap, setOf("*"))
            documentStart = true
        }
    }

    private suspend fun present(): Boolean =
        raw("(function(){var g=window[${quote(bridgeName)}];return typeof g==='function'&&!!g(${quote(secret)});})()") == "true"

    // After loading is complete, inject: each new document uses a new name and key; the name leaked in the previous document is useless for the new document
    private suspend fun inject() {
        if (!documentStart) {
            bridgeName = newBridgeName()
            secret = UUID.randomUUID().toString()
        }
        raw(bootstrap)
    }

    /**
     * JSON (input format for PageTree) of visible elements within the viewport; Give an empty tree when the page cannot be read.
     * The numbering table is stored by [key] (snapshot number), and the page keeps the most recent ones; [key] is read-only without registration when null.
     */
    suspend fun tree(key: String? = DEFAULT_KEY): String =
        call("tree(${key?.let(::quote) ?: "null"})")?.takeIf { it is JsonObject }?.toString() ?: EMPTY_TREE

    /**
     * Expression evaluated by DevTools in the main page environment: returns an array of elements in the numbered table [key] (null is the most recent screen read); null when the script is absent.
     * Only for DevTools (returns element objects), without going through [call].
     */
    internal fun refNodesExpression(key: String?): String =
        "(function(){var g=window[${quote(bridgeName)}];var m=typeof g==='function'&&g(${quote(secret)});" +
            "return m?m.refNodes(${key?.let(::quote) ?: "null"}):null;})()"

    suspend fun facts(): PageFacts {
        val r = call("facts()") as? JsonObject ?: return PageFacts(false, emptyList())
        val frames = (r["frames"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        return PageFacts(r["password"]?.jsonPrimitive?.booleanOrNull == true, frames)
    }

    suspend fun mutationCount(): Long = (call("mutationCount()") as? JsonPrimitive)?.long ?: 0L

    /** First, roll the element into the center of the viewport, then center the visible part (the top-level viewport CSS pixels); The element is no longer null. */
    suspend fun centerOf(ref: String, key: String = DEFAULT_KEY): Pair<Int, Int>? = pair(call("centerOf(${quote(ref)},${quote(key)})"))

    suspend fun hitTest(ref: String, key: String = DEFAULT_KEY): HitResult {
        val r = call("hitTest(${quote(ref)},${quote(key)})") as? JsonObject ?: return HitResult.Gone
        return when (r["k"]?.jsonPrimitive?.content) {
            "hit" -> HitResult.Hit(r["x"]!!.jsonPrimitive.int, r["y"]!!.jsonPrimitive.int)
            "obscured" -> HitResult.Obscured(r["by"]?.jsonPrimitive?.content.orEmpty())
            "offscreen" -> HitResult.Offscreen
            else -> HitResult.Gone
        }
    }

    /** [ref] reads the input box where the current focus is located when it is null. */
    /** A blob on the page: the content of the URL; Cannot read or exceeds [maxBytes] and gives a reason. */
    sealed interface Blob {
        class Ok(val mime: String?, val bytes: ByteArray) : Blob
        class Failed(val error: String) : Blob
    }

    /**
     * Have the page script read the blob: content as base64, retrieve it in segments, and then decode it. The length of the page report and each paragraph of content are set according to the upper limit of [BlobChunks];
     * For the blob: URL that has been revoked on the webpage, the page script reads the content recorded during injection (see page.js "blob: download").
     * Each message of about 2MB parsing, splicing, and decoding is handled by background threads. If the result times out, errors, or is canceled, the page will discard the content (the page will have a self-clearing due date).
     */
    suspend fun readBlob(url: String, maxBytes: Long): Blob = withContext(Dispatchers.Default) { readBlobChunks(url, maxBytes) }

    private suspend fun readBlobChunks(url: String, maxBytes: Long): Blob {
        val token = nextToken()
        try {
            if (call("startBlob(${quote(token)},${quote(url)},$maxBytes)") == null) return Blob.Failed(BlobChunks.UNREADABLE)
            val meta = poll(token, BLOB_TIMEOUT_MS) as? JsonObject ?: return Blob.Failed(BlobChunks.UNREADABLE)
            if ((meta["ok"] as? JsonPrimitive)?.booleanOrNull != true) return Blob.Failed((meta["error"] as? JsonPrimitive)?.content ?: BlobChunks.UNREADABLE)
            val length = (meta["length"] as? JsonPrimitive)?.intOrNull ?: return Blob.Failed(BlobChunks.UNREADABLE)
            val chunks = BlobChunks(length, maxBytes)
            chunks.refusal()?.let { return Blob.Failed(it) }
            while (!chunks.complete) {
                val part = (call("blobChunk(${quote(token)},${chunks.received})") as? JsonPrimitive)?.content ?: return Blob.Failed(BlobChunks.UNREADABLE)
                if (part.isEmpty()) break
                chunks.add(part)?.let { return Blob.Failed(it) }
            }
            return when (val o = chunks.finish()) {
                is BlobChunks.Outcome.Ok -> Blob.Ok((meta["mime"] as? JsonPrimitive)?.content?.ifBlank { null }, o.bytes)
                is BlobChunks.Outcome.Failed -> Blob.Failed(o.error)
            }
        } finally {
            if (!tab.destroyed) withContext(NonCancellable) { call("blobDone(${quote(token)})") }
        }
    }

    /**
     * The download name given by the page on the link pointing to [[url]]): recorded in the page script when clicked, or on the link in the document pointing to it.
     * Not null. The name is provided by the webpage and is cleaned by the download side according to the filename rules. Long data: URLs are not used for comparison.
     */
    suspend fun downloadName(url: String): String? {
        if (url.length > MAX_NAMED_URL_CHARS) return null
        return (call("downloadName(${quote(url)})") as? JsonPrimitive)?.takeIf { it.isString }?.content
    }

    /** HTTP status of the main document response; Cannot be obtained as null. */
    suspend fun navStatus(): Int? = (call("navStatus()") as? JsonPrimitive)?.intOrNull

    /** The current focus is not on this element (or within its editable area). */
    suspend fun isActive(ref: String, key: String = DEFAULT_KEY): Boolean =
        (call("isActive(${quote(ref)},${quote(key)})") as? JsonPrimitive)?.booleanOrNull == true

    suspend fun fieldValue(ref: String?, key: String = DEFAULT_KEY): FieldValue {
        val r = call("fieldValue(${ref?.let(::quote) ?: "null"},${quote(key)})") as? JsonObject ?: return FieldValue.NotAField
        return when (r["k"]?.jsonPrimitive?.content) {
            "password" -> FieldValue.Password(r["len"]!!.jsonPrimitive.int)
            "text" -> FieldValue.Text(r["v"]?.jsonPrimitive?.content.orEmpty())
            else -> FieldValue.NotAField
        }
    }

    /**
     * Full-page readable text (JSON of PageText). [scroll] When true, scroll down to 5 screens before reading the first page, trigger lazy loading, and reset after reading;
     * Use false when verifying results, and do not touch the page's scrolling position. [whole] reads the entire body when true, not just the main content area.
     */
    suspend fun readPage(maxChars: Int, offset: Int, scroll: Boolean = true, whole: Boolean = false): String {
        val token = nextToken()
        val max = maxChars.coerceIn(1, MAX_READ_CHARS)
        if (call("startRead(${quote(token)},$max,${offset.coerceAtLeast(0)},$scroll,$whole)") == null) return error("read_failed", "page script unavailable")
        val r = poll(token, READ_TIMEOUT_MS)
        if (r == null) {
            call("discard(${quote(token)})")
            return error("read_failed", "page did not finish reading")
        }
        return r.toString()
    }

    /** Match the entire page of visible text within the page; Returns null if not read. */
    suspend fun containsText(value: String): Boolean? =
        (call("containsText(${quote(value)})") as? JsonPrimitive)?.booleanOrNull

    /** web_read_page full-page read (segments, collapsible list blocks, quality indicators; Format see PageDigest), no scrolling; Cannot read as null. */
    suspend fun digest(): JsonObject? {
        val token = nextToken()
        if (call("startDigest(${quote(token)},${PageDigest.scriptOptions})") == null) return null
        val r = poll(token, READ_TIMEOUT_MS)
        if (r == null) call("discard(${quote(token)})")
        return (r as? JsonObject)?.takeIf { it["error"] == null }
    }

    /** Main text (length, summary), used to check the stability of the main text; Cannot read as null. */
    suspend fun contentSample(): Pair<Int, Int>? = runCatching { pair(call("contentSample()")) }.getOrNull()

    /**
     * Scroll down a few screens to trigger lazy loading, then return after finishing; You must then adjust the [endLazy] reset scroll position. Return token; Null when the page script is absent.
     */
    suspend fun startLazy(): String? {
        val token = nextToken()
        if (call("startLazy(${quote(token)})") == null) return null
        poll(token, LAZY_TIMEOUT_MS)
        return token
    }

    suspend fun endLazy(token: String) {
        call("endLazy(${quote(token)})")
    }

    /** Scroll position (CSS pixels); [ref] is the page itself when null. The element is no longer null. */
    suspend fun scrollState(ref: String?, key: String = DEFAULT_KEY): Pair<Int, Int>? =
        pair(call("scrollState(${ref?.let(::quote) ?: "null"},${quote(key)})"))

    private suspend fun poll(token: String, timeoutMs: Long): JsonElement? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val r = call("take(${quote(token)})")
            if (r != null && r !is JsonNull) return r
            if (tab.crashed) return null
            delay(POLL_MS)
        }
        return null
    }

    /** A method to call a page script; The script does not retry after injection when the main document has been replaced. Result is null if not retrieved. */
    private suspend fun call(expr: String): JsonElement? {
        repeat(2) { attempt ->
            val js = "(function(){var g=window[${quote(bridgeName)}];var m=typeof g==='function'&&g(${quote(secret)});" +
                "if(!m)return {missing:1};return {v:m.$expr};})()"
            val r = raw(js) ?: return null
            if (r == "null") return null
            val o = runCatching { Json.parseToJsonElement(r) }.getOrNull() as? JsonObject ?: return null
            if (o["missing"] == null) return o["v"] ?: JsonNull
            if (attempt == 0) inject()
        }
        return null
    }

    /** evaluateJavascript's original callback string; Timeout or label has been invalidated to null. */
    private suspend fun raw(js: String, timeoutMs: Long = CALL_TIMEOUT_MS): String? {
        if (tab.crashed) return null
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { c -> tab.view.evaluateJavascript(js) { c.resume(it) } }
            }
        }
    }

    private fun pair(e: JsonElement?): Pair<Int, Int>? {
        val a = e as? JsonArray ?: return null
        if (a.size != 2) return null
        return a[0].jsonPrimitive.int to a[1].jsonPrimitive.int
    }

    private fun nextToken() = UUID.randomUUID().toString()

    private fun error(code: String, message: String) = buildJsonObject {
        put("ok", false)
        put("error", code)
        put("message", message)
    }.toString()

    private fun quote(s: String) = JsonPrimitive(s).toString()

    companion object {
        private fun newBridgeName() = "_" + UUID.randomUUID().toString().replace("-", "").take(16)
        private const val ASSET = "web/page.js"
        private const val MAX_NAMED_URL_CHARS = 100_000
        /** Numbering table used by page scripts when snapshot numbers are not specified. */
        const val DEFAULT_KEY = "default"
        private const val MAX_READ_CHARS = 30_000
        private const val READ_TIMEOUT_MS = 15_000L
        /** Scroll a few screens, wait a moment each time, normally finish within two seconds; When a page is stuck, do not drag the reading page for it. */
        private const val LAZY_TIMEOUT_MS = 5_000L
        private const val BLOB_TIMEOUT_MS = 30_000L
        private const val CALL_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 100L
        private const val EMPTY_TREE = """{"els":[],"vw":0,"vh":0,"dpr":1,"trunc":false,"mut":0}"""
    }
}
