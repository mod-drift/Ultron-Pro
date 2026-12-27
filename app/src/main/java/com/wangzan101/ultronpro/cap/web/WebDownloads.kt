package com.wangzan101.ultronpro.cap.web

import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.core.workspace.SandboxTree
import com.wangzan101.ultronpro.core.workspace.GatedFile
import com.wangzan101.ultronpro.core.workspace.SandboxError
import com.wangzan101.ultronpro.core.workspace.WorkspaceFileGate
import com.wangzan101.ultronpro.core.cap.web.DownloadAddressPolicy
import com.wangzan101.ultronpro.core.cap.web.DownloadInfo
import com.wangzan101.ultronpro.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Web download: Files are placed under downloads/ in the workspace of this dialog workspace (the sandbox shows /workspace/downloads<Name>/).
 * The workspace is just a folder in the app's private directory, and downloads do not depend on the sandbox. Downloaded files are only saved; they are neither opened nor installed (the same applies to APKs).
 *
 * - Use Content-Disposition (filename*) as the name; otherwise, use the name provided on the page link (`<a download>`, asked by the page script); otherwise, use the last paragraph of the URL
 *   (URLs of blob:/data: are not counted); For name cleaning, see [cleanName] (the built-in browser also uses this for downloads), and add "(2)" for duplicate names. The name is given by the webpage, and when handed over to the model, it is marked as webpage data.
 * - Landing Classic [gate]: Create a new one in downloads/ (never overwrite existing names), verify by handle, and write on the same handle; Failure to delete only the file itself.
 *   When downloads/ is replaced with a link (which can be done via sandbox commands), it is rejected, marked as unsafe_path.
 * - Request the cookie for the website (each redirect is retrieved from the post-redirect address), UA, and source page; Only get http/https.
 *   Each hop must pass [addressRefusal] (same rule as web_navigate, and local machines and local networks are not allowed), jumping to address blocked_redirect where it is not allowed;
 *   Domain name resolution to the internal network is also rejected ([dns]).
 * - Single file limit [maxBytes], exceeding this limit is aborted, half a file is deleted, and too_large is marked; Maximum content of blob:/data: [maxBlobBytes].
 * - A task can have up to [maxFiles] files, with a total of [maxTotalBytes](download_limit); One download (including all redirects) can be up to [timeoutMs](timed_out).
 */
class WebDownloads(
    private val workspaceDir: File,
    private val gate: WorkspaceFileGate,
    /** The lock of the tree where the workspace is located: download the disk is written in its permission. */
    private val tree: SandboxTree,
    http: OkHttpClient,
    private val cookies: (String) -> String?,
    private val scope: CoroutineScope,
    private val maxBytes: Long = 200L shl 20,
    private val maxBlobBytes: Long = 20L shl 20,
    private val maxFiles: Int = 50,
    private val maxTotalBytes: Long = 1L shl 30,
    private val timeoutMs: Long = 10 * 60_000L,
    /** Reason for not being able to take (null = can be taken); Release the local test server during testing. */
    private val addressRefusal: (String) -> String? = DownloadAddressPolicy::refusal,
    dns: Dns = DownloadAddressPolicy.guardedDns(),
) {
    private class Entry(val file: String, val mime: String?) {
        @Volatile var bytes = 0L
        @Volatile var status = RUNNING
        @Volatile var error: String? = null
        /** Handle for writing (verified at checkpoint); Turn off when finishing (completion or failure). */
        var gated: GatedFile? = null
        /** Occupying task quota (one file + [charged] written bytes). */
        var counted = false
        var charged = 0L
    }

    private val entries = mutableListOf<Entry>()
    /** Quota: The number of files occupied and the number of bytes written are both changed in synchronized(entries). */
    private var files = 0
    private var totalBytes = 0L

    private val client = http.newBuilder()
        // Jump and jump away one by one, checking the address for each jump
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(dns)
        // Every subsequent request carries a cookie at its own address
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            val c = cookies(req.url.toString())
            chain.proceed(if (c.isNullOrEmpty()) req else req.newBuilder().header("Cookie", c).build())
        }
        .build()

    /** Asking for a name on the page, downloading not yet registered. */
    private val naming = AtomicInteger()

    /**
     * The name (`<a download>`) assigned by the page is only on the page. If the download monitor cannot be obtained, first use [pageName] to ask the page. After obtaining (or failing), submit it to [then] for registration.
     * The moment you ask for a name counts as the download has started. [awaitNamed] Wait until they finish registering. [then] runs in the permission to write `files/sandbox/` (see SandboxTree).
     */
    fun withPageName(pageName: suspend () -> String?, then: (String?) -> Unit) {
        naming.incrementAndGet()
        scope.launch {
            try {
                val name = try { pageName() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                tree.shared { then(name) }
            } finally {
                naming.decrementAndGet()
            }
        }
    }

    /** and other downloads that are asking for their names are all registered, at most [capMs]. */
    suspend fun awaitNamed(capMs: Long) {
        withTimeoutOrNull(capMs) { while (naming.get() > 0) delay(NAMING_POLL_MS) }
    }

    /**
     * Start downloading [url]; Immediately return to the sandbox path, with the status starting with running. [suggested] is the name given by the page.
     * [viaPage]: If the user cannot connect due to errors like TLS or handshake (no bytes have been written yet), the page uses the browser's own network stack to fetch it (up to the number of bytes given);
     * Retrieved as (content, type), cannot retrieve as null. If you don't give it, then you won't exchange. The caller only gives it when the URL and page share the same source (the page side also takes the same origin and does not follow the redirect);
     * Go through the address rules again before changing routes.
     */
    fun start(
        url: String, ua: String, contentDisposition: String?, mime: String?, referer: String?, suggested: String? = null,
        viaPage: (suspend (Long) -> Pair<ByteArray, String?>?)? = null,
    ): String {
        val name = fileName(contentDisposition, url, mime, suggested)
        if (WebUrlPolicy.checkNavigable(url) != null || !(url.startsWith("http://", true) || url.startsWith("https://", true))) {
            return failed(name, mime, "not_a_web_address")
        }
        addressRefusal(url)?.let { return failed(name, mime, "$BLOCKED_ADDRESS ($it)") }
        val entry = reserve(name, mime)
        if (entry.status == FAILED) return entry.file
        scope.launch {
            val unreached = try {
                tree.shared { fetch(url, ua, referer, entry) }
            } catch (e: CancellationException) {
                fail(entry, "cancelled")
                throw e
            } catch (e: Exception) {
                UltronProLog.w(TAG, "download failed", e)
                networkError(e)
            }
            if (unreached != null) fallBack(entry, url, unreached, viaPage)
        }
        return entry.file
    }

    /**
     * If you don't connect yourself ([reason] with a real error type): it's TLS/handshake, if you give [viaPage], and the address still meets the rules, then the page fetchs it instead.
     * Retrieve it and store it; Otherwise, the failure is recorded according to the reason.
     */
    private suspend fun fallBack(entry: Entry, url: String, reason: String, viaPage: (suspend (Long) -> Pair<ByteArray, String?>?)?) {
        val usable = viaPage?.takeIf { reason.startsWith(TLS_ERROR) && addressRefusal(url) == null }
        val got = usable?.let { read ->
            try { read(maxBlobBytes) } catch (e: CancellationException) { fail(entry, "cancelled"); throw e } catch (e: Exception) { null }
        }
        if (got == null) return fail(entry, reason)
        if (got.first.size > maxBlobBytes) return fail(entry, TOO_LARGE)
        tree.shared { write(entry, got.first) }
    }

    /** The blob: content read from the page script or the data: content decoded from the script can be saved directly. */
    fun save(sourceUrl: String, contentDisposition: String?, mime: String?, bytes: ByteArray, suggested: String? = null): String {
        val name = localName(sourceUrl, contentDisposition, mime, suggested)
        if (bytes.size > maxBlobBytes) return failed(name, mime, TOO_LARGE)
        val entry = reserve(name, mime)
        if (entry.status == FAILED) return entry.file
        write(entry, bytes)
        return entry.file
    }

    /**
     * blob: Download: first register (running), then [read] lets the page read the content (up to [maxBlobBytes]); Unable to read the reason.
     * [read] Returns (content, type of page report) or failure reason.
     */
    fun startFrom(
        sourceUrl: String, contentDisposition: String?, mime: String?, suggested: String? = null,
        read: suspend (Long) -> Pair<ByteArray, String?>?,
    ): String {
        val name = localName(sourceUrl, contentDisposition, mime, suggested)
        val entry = reserve(name, mime)
        if (entry.status == FAILED) return entry.file
        scope.launch {
            try {
                val got = read(maxBlobBytes) ?: return@launch fail(entry, "unreadable")
                if (got.first.size > maxBlobBytes) return@launch fail(entry, TOO_LARGE)
                tree.shared { write(entry, got.first) }
            } catch (e: CancellationException) {
                fail(entry, "cancelled")
                throw e
            } catch (e: BlobRefused) {
                fail(entry, e.reason)
            } catch (e: Exception) {
                UltronProLog.w(TAG, "blob download failed", e)
                fail(entry, "unreadable")
            }
        }
        return entry.file
    }

    /** [startFrom] The clear reason for reading the newspaper (e.g., too_large). */
    class BlobRefused(val reason: String) : Exception(reason)

    private fun localName(sourceUrl: String, contentDisposition: String?, mime: String?, suggested: String?) =
        fileName(contentDisposition, sourceUrl.takeUnless { it.startsWith("blob:", true) || it.startsWith("data:", true) }.orEmpty(), mime, suggested)

    private fun write(entry: Entry, bytes: ByteArray) {
        try {
            if (!charge(entry, bytes.size.toLong())) return fail(entry, DOWNLOAD_LIMIT)
            entry.gated!!.write(bytes)
            entry.bytes = bytes.size.toLong()
            done(entry)
        } catch (e: IOException) {
            fail(entry, "write_failed")
        }
    }

    /** data: URL: Extract and save using base64 or percent encoding; If you can't solve it, it's a failure (see [DataUrl]). */
    fun dataUrl(url: String, contentDisposition: String?, suggested: String? = null): String =
        when (val content = DataUrl.decode(url, maxBlobBytes)) {
            is DataUrl.Content.Ok -> save(url, contentDisposition, content.mime, content.bytes, suggested)
            is DataUrl.Content.Failed -> failed(fileName(contentDisposition, "", content.mime, suggested), content.mime, content.error)
        }

    fun list(): List<DownloadInfo> = synchronized(entries) {
        entries.map { DownloadInfo(it.file, it.bytes, it.mime, it.status, it.error) }
    }

    /** After this time, new downloads began; This is used to mention this in the result of the action that triggers the download. */
    fun count(): Int = synchronized(entries) { entries.size }

    fun since(count: Int): List<DownloadInfo> = list().drop(count)

    /**
     * Jump by jump to fetch: for each hop, first check the address; The total download (including redirects and reading of the main text) must not exceed [timeoutMs].
     * If the connection fails (no bytes have been written yet), it is not recorded as a failure; the return reason is left to the caller to switch routes; Record the rest yourself, then return null.
     */
    private fun fetch(url: String, ua: String, referer: String?, entry: Entry): String? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        var current = url.toHttpUrlOrNull() ?: return fail(entry, "not_a_web_address").let { null }
        var hops = 0
        while (true) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) return fail(entry, TIMED_OUT).let { null }
            val req = Request.Builder().url(current).header("User-Agent", ua).apply { referer?.let { header("Referer", it) } }.build()
            val call = client.newCall(req)
            call.timeout().timeout(left, TimeUnit.MILLISECONDS)
            val resp = try {
                call.execute()
            } catch (e: IOException) {
                val reason = failureOf(e, hops, deadline)
                // Errors like TLS / handshake, and even in the first jump: leave it to the caller to decide whether to use the page to retrieve it; Errors after address rejection, timeout, or redirection are recorded truthfully
                if (reason.startsWith(TLS_ERROR) && hops == 0) return reason
                return fail(entry, reason).let { null }
            }
            try {
                if (resp.isRedirect) {
                    val next = resp.header("Location")?.let { resp.request.url.resolve(it) } ?: return fail(entry, "http_${resp.code}").let { null }
                    if (++hops > MAX_REDIRECTS) return fail(entry, "too_many_redirects").let { null }
                    addressRefusal(next.toString())?.let { return fail(entry, "$BLOCKED_REDIRECT ($it)").let { null } }
                    current = next
                    continue
                }
                if (!resp.isSuccessful) return fail(entry, "http_${resp.code}").let { null }
                val body = resp.body ?: return fail(entry, "empty_response").let { null }
                if (body.contentLength() > maxBytes) return fail(entry, TOO_LARGE).let { null }
                val out = entry.gated ?: return null
                val input = body.byteStream()
                val buf = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    val n = try { input.read(buf) } catch (e: IOException) { return fail(entry, failureOf(e, hops, deadline)).let { null } }
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return fail(entry, TOO_LARGE).let { null }
                    if (!charge(entry, n.toLong())) return fail(entry, DOWNLOAD_LIMIT).let { null }
                    out.write(if (n == buf.size) buf else buf.copyOf(n))
                    entry.bytes = total
                    if (System.nanoTime() > deadline) return fail(entry, TIMED_OUT).let { null }
                }
                return done(entry).let { null }
            } finally {
                resp.close()
            }
        }
    }

    /** When blocked by address rules, include the address it is in, for example, blocked_address (example.com resolves to 10.0.0.2, a local or private network address). */
    private fun failureOf(e: IOException, hops: Int, deadline: Long): String {
        val blocked = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<DownloadAddressPolicy.BlockedAddress>().firstOrNull()
        return when {
            blocked != null -> "${if (hops == 0) BLOCKED_ADDRESS else BLOCKED_REDIRECT} (${blocked.message})"
            System.nanoTime() >= deadline || e is java.io.InterruptedIOException -> TIMED_OUT
            else -> networkError(e)
        }
    }

    /**
     * Network errors include the true error type (the innermost reason), such as tls_error (SSLHandshakeException: ...), network_error (UnknownHostException: ...);
     * Certificates and handshakes (SSLException) are separately called tls_error.
     */
    private fun networkError(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.toList()
        val root = chain.last()
        val detail = root.message?.lineSequence()?.firstOrNull()?.take(MAX_ERROR_DETAIL)?.let { ": $it" }.orEmpty()
        val kind = if (chain.any { it is javax.net.ssl.SSLException }) TLS_ERROR else NETWORK_ERROR
        return "$kind (${root.javaClass.simpleName}$detail)"
    }

    /**
     * Occupying a name and a share: create an empty file in downloads/ via the interface (do not follow links, do not overwrite existing ones), and keep the handle for writing.
     * Returns a failed record when the quota is insufficient or the directory is unsafe.
     */
    private fun reserve(name: String, mime: String?): Entry = synchronized(entries) {
        if (files >= maxFiles) return failedEntry(name, mime, DOWNLOAD_LIMIT)
        // Gateway refusal (downloads/ replaced with links, etc.) or unable to be built: Ji unsafe_path
        val opened = try {
            gate.createNumbered(workspaceDir, DIR, name, MAX_SAME_NAME)
        } catch (e: SandboxError) {
            null
        } catch (e: IOException) {
            null
        } ?: return failedEntry(name, mime, UNSAFE_PATH)
        files++
        Entry("$SANDBOX_DIR/${opened.first}", mime).also {
            it.gated = opened.second
            it.counted = true
            entries += it
        }
    }

    /** Note the [n] bytes just written; Total task exceeds false. */
    private fun charge(entry: Entry, n: Long): Boolean = synchronized(entries) {
        if (totalBytes + n > maxTotalBytes) return false
        totalBytes += n
        entry.charged += n
        true
    }

    private fun done(entry: Entry) = synchronized(entry) {
        if (entry.status != RUNNING) return
        entry.status = DONE
        entry.gated?.close()
        entry.gated = null
    }

    private fun failed(name: String, mime: String?, error: String): String = failedEntry(name, mime, error).file

    private fun failedEntry(name: String, mime: String?, error: String): Entry =
        Entry("$SANDBOX_DIR/$name", mime).also { it.status = FAILED; it.error = error; synchronized(entries) { entries += it } }

    /** Failure: Delete the file you downloaded and created yourself (the handle verified file; if the name is changed to something else, leave it unchanged), and refund the credit limit. */
    private fun fail(entry: Entry, error: String) {
        synchronized(entry) {
            if (entry.status != RUNNING) return
            entry.status = FAILED
            entry.error = error
            entry.gated?.let { g -> runCatching { g.delete() }; g.close() }
            entry.gated = null
        }
        synchronized(entries) {
            if (entry.counted) {
                entry.counted = false
                files--
                totalBytes -= entry.charged
            }
        }
    }

    companion object {
        const val RUNNING = "running"
        const val DONE = "done"
        const val FAILED = "failed"
        const val TOO_LARGE = "too_large"
        const val UNSAFE_PATH = "unsafe_path"
        const val BLOCKED_ADDRESS = "blocked_address"
        const val BLOCKED_REDIRECT = "blocked_redirect"
        const val DOWNLOAD_LIMIT = "download_limit"
        const val TIMED_OUT = "timed_out"
        const val NETWORK_ERROR = "network_error"
        const val TLS_ERROR = "tls_error"
        private const val MAX_ERROR_DETAIL = 120
        private const val MAX_REDIRECTS = 10
        /** The name is given by the webpage and handed over to the model before the length limit. */
        const val MAX_NAME_CHARS = 80
        private const val TAG = "UltronProDownloads"
        private const val DIR = "downloads"
        private const val SANDBOX_DIR = "/workspace/downloads"
        private const val BUFFER = 64 * 1024
        private const val MAX_SAME_NAME = 999
        private const val MAX_NAME_BYTES = 200
        private const val MAX_EXT_BYTES = 20
        private const val FALLBACK = "download"
        private const val NAMING_POLL_MS = 20L

        private val FILENAME_STAR = Regex("""filename\*\s*=\s*([^']*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
        private val FILENAME_QUOTED = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
        private val FILENAME_TOKEN = Regex("""filename\s*=\s*([^;\s]+)""", RegexOption.IGNORE_CASE)
        /** Characters not recognized in the system's public directory (FAT rules) are replaced with underscores. */
        private const val RESERVED_CHARS = ":*?\"<>|"
        /** Control characters, bidirectional control characters, and zero-width characters: can display "exe" as "pdf" or similar formats. */
        private val UNSAFE_CHARS = Regex("[\\u0000-\\u001f\\u007f-\\u009f\\u061c\\u200b-\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]")
        private val MIME_EXT = mapOf(
            "application/pdf" to "pdf", "text/csv" to "csv", "text/plain" to "txt", "application/json" to "json",
            "application/zip" to "zip", "image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif", "image/webp" to "webp",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
            "application/vnd.ms-excel" to "xls", "application/msword" to "doc", "text/html" to "html",
        )

        /** Downloaded file name: See class description. [suggested] is the name given to the page (`<a download>`), which comes after the response header and before the URL. */
        fun fileName(contentDisposition: String?, url: String, mime: String?, suggested: String? = null): String {
            val fromHeader = contentDisposition?.let { cd ->
                FILENAME_STAR.find(cd)?.let { m ->
                    val charset = m.groupValues[1].ifBlank { "UTF-8" }
                    runCatching { URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), charset) }.getOrNull()
                } ?: FILENAME_QUOTED.find(cd)?.groupValues?.get(1)?.replace(Regex("""\\(.)"""), "$1")
                    ?: FILENAME_TOKEN.find(cd)?.groupValues?.get(1)
            }
            val fromUrl = runCatching { URI(url).rawPath }.getOrNull()?.substringAfterLast('/')
                ?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull() }
            var name = clean(fromHeader ?: "").ifEmpty { clean(suggested ?: "") }.ifEmpty { clean(fromUrl ?: "") }.ifEmpty { FALLBACK }
            if (!name.contains('.')) MIME_EXT[mime?.substringBefore(';')?.trim()?.lowercase()]?.let { name = "$name.$it" }
            return fitBytes(name)
        }

        /**
         * Cleaning download file names, Agent downloads, web page downloads, and the built-in browser all use this system:
         * Leave only the last path segment, remove control characters, bidirectional control characters, and zero-width characters. Replace unrecognized `:*?"<>|` in the system public directory with underscores,
         * Remove whitespaces, beginnings, and endings; Up to [MAX_NAME_CHARS] characters, truncated by byte (preserving the extension), with blank names using download.
         */
        fun cleanName(raw: String): String = fitBytes(clean(raw).ifEmpty { FALLBACK })

        private fun clean(raw: String): String {
            // Only the last paragraph remains: both forward and backslashes count as separators
            val last = raw.substringAfterLast('/').substringAfterLast('\\')
            return last.replace(UNSAFE_CHARS, "").map { if (it in RESERVED_CHARS) '_' else it }.joinToString("")
                .trim().trimStart('.').trimEnd('.').trim().takeUnless { it == "." || it == ".." }.orEmpty()
        }

        private fun fitBytes(name: String): String {
            fun chars(t: String) = t.codePointCount(0, t.length)
            if (name.toByteArray().size <= MAX_NAME_BYTES && chars(name) <= MAX_NAME_CHARS) return name
            val ext = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.toByteArray().size <= MAX_EXT_BYTES }?.let { ".$it" }.orEmpty()
            var base = name.removeSuffix(ext)
            // Cut by code point, do not split the proxy pair
            while (((base + ext).toByteArray().size > MAX_NAME_BYTES || chars(base + ext) > MAX_NAME_CHARS) && base.isNotEmpty()) {
                base = base.substring(0, base.offsetByCodePoints(base.length, -1))
            }
            return (base + ext).ifEmpty { FALLBACK }
        }
    }
}
