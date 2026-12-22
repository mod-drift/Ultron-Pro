package com.wangzan101.ultronpro.about

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Check the latest version from one source.[source] It's a mirror prefix.(Empty string means straight chain GitHub),The full request address is `source + Official address`。
 *
 * Ask GitHub API first (the most complete information, with update description, size and summary); if the image does not support the API, return to the release page:
 * Get the latest tag from the jump or page of `/releases/latest`, and then read the APK file name and SHA-256 from `/releases/expanded_assets/<tag>`.
 * If both methods fail, even if the source is not found, use [UpdateChecker] to change the next source.
 *
 * The request uses the asynchronous interface of OkHttp, and the response body remains cancelable during reading.
 */
internal object UpdateProbe {
    private const val MAX_METADATA_BYTES = 2L * 1024 * 1024

    /** The latest version link in the release page. The `releases/tag/' + ...` spliced ​​out in the script will not match. */
    private val TAG = Regex("""releases/tag/([A-Za-z0-9._+-]+)""")

    /** The APK file name in the attachment line; only the file name is taken, and the download address is based on the official warehouse. */
    private val APK = Regex("""releases/download/[^"'\s<>]+?/([^"'/\s<>]+\.apk)""", RegexOption.IGNORE_CASE)

    private val DIGEST = Regex("""sha256:[0-9a-fA-F]{64}""")
    private val ROW = Regex("<li\\b", RegexOption.IGNORE_CASE)

    suspend fun fetch(
        client: OkHttpClient,
        source: String,
        apiUrl: String,
        releasesUrl: String,
        deviceAbis: List<String>,
        userAgent: String,
    ): ReleaseInfo? {
        var apiFailure: Throwable? = null
        val api = try {
            get(client, source + apiUrl, userAgent, json = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MetadataTooLarge) {
            return null
        } catch (e: Exception) {
            apiFailure = e
            null
        }
        if (api != null) {
            try {
                Releases.fromGitHub(api, deviceAbis)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }?.let { return it }
        }
        // API has given a clear response (for example, restricted flow 403): GitHub is a go, this time it's not found, not a single page.
        // The mirrored 403 is usually just "not acting API" and is also on a trial release page.
        if (source.isEmpty() && apiFailure is HttpFailure) return null

        val base = releasesUrl.trimEnd('/')
        val tag = try {
            latestTag(client, source + base + "/latest", userAgent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        val assetsPage = try {
            get(client, source + base + "/expanded_assets/$tag", userAgent, json = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: MetadataTooLarge) {
            return null
        } catch (_: Exception) {
            null
        }
        val assets = assetsPage?.takeIf(String::isNotBlank)?.let { parseAssets(it, tag, base) }
        return Releases.fromPage(tag, assets, deviceAbis, base)
    }

    private val testClient by lazy { UpdateChecker.defaultClient() }

    /** For "test mirror": whole test time and re-use the client. */
    // ULTRON-PRO release endpoints are provided by UltronProLinks for compatibility with existing update flows.
    suspend fun test(
        prefix: String,
        client: OkHttpClient = testClient,
        apiUrl: String = UltronProLinks.LATEST_RELEASE_API,
        releasesUrl: String = UltronProLinks.RELEASES,
        timeoutMs: Long = 12_000L,
    ): ReleaseInfo? = withTimeoutOrNull(timeoutMs) {
        try {
            fetch(client, prefix, apiUrl, releasesUrl, emptyList(), "ULTRON-PRO")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Latest tag: Some images jump to `/releases/latest` as is, with the tag in `Location`;
     * Some mirrors can be followed to the end by themselves, return to the release page of 200, and then search from the page. Recognize both.
     */
    private suspend fun latestTag(client: OkHttpClient, url: String, userAgent: String): String? {
        val noRedirect = client.newBuilder().followRedirects(false).build()
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        return execute(noRedirect, request) { resp ->
            if (resp.code in 300..399) resp.header("Location")?.let(::tagIn)
            else if (!resp.isSuccessful) null
            else tagIn(resp.readMetadata())
        }
    }

    private fun tagIn(text: String): String? = TAG.find(text)?.groupValues?.get(1)

    private suspend fun get(client: OkHttpClient, url: String, userAgent: String, json: Boolean): String {
        val builder = Request.Builder().url(url).header("User-Agent", userAgent)
        if (json) {
            builder.header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
        }
        return execute(client, builder.build()) { resp ->
            if (!resp.isSuccessful) throw HttpFailure(resp.code)
            resp.readMetadata()
        }
    }

    /** Known lengths can be rejected in advance, and the actual read limit also covers the chunked and decompressed response. */
    private fun Response.readMetadata(): String {
        val metadata = body ?: throw IOException("empty body")
        if (metadata.contentLength() > MAX_METADATA_BYTES || metadata.source().request(MAX_METADATA_BYTES + 1)) {
            throw MetadataTooLarge()
        }
        return metadata.string()
    }

    private suspend fun <T> execute(client: OkHttpClient, request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use(read)
                        continuation.resume(result)
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }

    /**
     * Read an attachment to each row of APK: from the GitHub attachment list page, with download paths and `sha256:...` in the row.
     * If the structure of the web page changes, return to the full text to find the file name (there is no summary at this time, and the signature will still be verified before installation).
     */
    private fun parseAssets(html: String, tag: String, base: String): List<Releases.ReleaseAsset> {
        val byName = LinkedHashMap<String, String?>()
        for (row in ROW.split(html).drop(1)) {
            val name = APK.find(row)?.groupValues?.get(1) ?: continue
            val digests = DIGEST.findAll(row).map { it.value }.distinct().toList()
            if (name !in byName) byName[name] = digests.singleOrNull()
            if (byName.size >= 32) break
        }
        if (byName.isEmpty()) {
            APK.findAll(html).forEach { match ->
                val name = match.groupValues[1]
                if (name !in byName) byName[name] = null
            }
        }
        return byName.map { (name, digest) ->
            Releases.ReleaseAsset(name, "$base/download/$tag/$name", null, digest)
        }
    }

    private class HttpFailure(val code: Int) : IOException("HTTP $code")
    private class MetadataTooLarge : IOException("update metadata exceeds $MAX_METADATA_BYTES bytes")
}
