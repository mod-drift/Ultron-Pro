package com.wangzan101.ultronpro.download

import com.wangzan101.ultronpro.about.UltronProLinks
import com.wangzan101.ultronpro.about.UpdateMirror
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Downloads the white list of addresses, App updates and voice packages. The address can only be "official address" or "inline KK1KT users add prefixes to mirrors + official address".
 * The image itself is still trusted by the user; after downloading, the size and summary are still verified (the signature of the update package is also verified), and the address is relaxed to prevent other files from being loaded in.
 *
 * - Update package ([suffix] is `.apk`): The official address can only be the HTTPS release attachment of the ULTRON-PRO warehouse.
 * - Voice package ([suffix] is empty): The official address is the Release address or upstream address given in the list, and the caller passes in the precise address of this file.
 *   Release The same address. UltronPro Repository release attachments;Only the upstream address. HuggingFace Fixed Submission(`/resolve/<Submit>/`),
 * And the GitHub original file (original license text) that is separately stated in the list and is also fixed to submit. Mirror only mirrors GitHub release attachments.
 */
object DownloadUrls {
    private val release = "${UltronProLinks.RELEASES}/download/".toHttpUrl()
    private val commit = "[0-9a-f]{40}"
    /** Upstream mainframe and its fixed submission path:`/<Author>/<Warehouse>/resolve/<Submit>/…`、`/<Author>/<Warehouse>/<Submit>/…`。 */
    private val upstream = mapOf(
        "huggingface.co" to Regex("/[^/]+/[^/]+/resolve/$commit/.+"),
        "raw.githubusercontent.com" to Regex("/[^/]+/[^/]+/$commit/.+"),
    )

    /** [url] is the HTTPS publishing attachment of the ULTRON-PRO warehouse, and ends with [suffix] (not case-sensitive; empty is not limited). */
    fun requireRelease(url: String, suffix: String?) {
        val parsed = url.toHttpUrl()
        requireHttps(parsed)
        require(parsed.host == release.host)
        require(parsed.encodedPath.startsWith(release.encodedPath))
        requireSuffix(parsed, suffix)
    }

    /**
     * [url] can only be [official] itself, or a prefix in [mirrors] + [official].
     * When [suffix] is `.apk`, it is the rule of update package; when it is empty, it is the rule of voice package. [official] can be Release or upstream address.
     * Throw [IllegalArgumentException] if not qualified.
     */
    fun requireTrusted(url: String, official: String, mirrors: List<UpdateMirror>, suffix: String?) {
        if (url == official) {
            if (suffix != null) requireRelease(url, suffix) else requireOfficialPackUrl(url)
            return
        }
        require(mirrors.any { url == it.prefix + official }) { "not an official or configured mirror URL" }
        // The official address caller for the update package has been pre-tested; the voice package has two official addresses and mirrors can only be placed on the Release address.
        if (suffix == null) requireRelease(official, null)
        val parsed = url.toHttpUrl()
        require(parsed.isHttps)
        require(parsed.username.isEmpty() && parsed.password.isEmpty())
        requireSuffix(parsed, suffix)
    }

    private fun requireOfficialPackUrl(url: String) {
        val parsed = url.toHttpUrl()
        if (parsed.host == release.host) return requireRelease(url, null)
        requireHttps(parsed)
        val path = requireNotNull(upstream[parsed.host]) { "not a trusted voice-pack host" }
        require(parsed.query == null && parsed.fragment == null)
        require(path.matches(parsed.encodedPath))
    }

    private fun requireHttps(parsed: HttpUrl) {
        require(parsed.isHttps && parsed.port == 443)
        require(parsed.username.isEmpty() && parsed.password.isEmpty())
    }

    private fun requireSuffix(parsed: HttpUrl, suffix: String?) {
        if (suffix != null) require(parsed.encodedPath.endsWith(suffix, ignoreCase = true))
    }
}
