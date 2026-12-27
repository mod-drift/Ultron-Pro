package com.wangzan101.ultronpro.download

import com.wangzan101.ultronpro.about.UltronProLinks
import com.wangzan101.ultronpro.about.UpdateMirror
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Download whitelists, app updates, and voice pack sharing. The address can only be the "official address" itself, or "built-in/user-added image prefix + official address."
 * The image itself remains trusted by the user; After downloading, the file still checks size and summary (update packages also check signatures). Address relaxation prevents other files from being installed.
 *
 * - Update package ([suffix] as `.apk`): Official addresses can only be HTTPS release attachments from the ULTRON-PRO repository.
 * - Voice packet ([suffix] is empty): The official address is the Release address or upstream address provided in the list, the exact address of the file passed by the caller.
 *   The release address is also the release attachment in the ULTRON-PRO repository; Upstream addresses only accept HuggingFace fixed commits ('/resolve/<Submit>/'),
 *   and the GitHub source files (original license text) that are separately listed and also permanently committed. Mirroring only mirrors GitHub release attachments.
 */
object DownloadUrls {
    private val release = "${UltronProLinks.RELEASES}/download/".toHttpUrl()
    private val commit = "[0-9a-f]{40}"
    /** Upstream host and its fixed commit path form: '/<Author><Warehouse>//resolve/<Submit>/...', ['/<Author><Warehouse>/<Submit>//...'. */
    private val upstream = mapOf(
        "huggingface.co" to Regex("/[^/]+/[^/]+/resolve/$commit/.+"),
        "raw.githubusercontent.com" to Regex("/[^/]+/[^/]+/$commit/.+"),
    )

    /** [url] is the HTTPS publishing attachment for the ULTRON-PRO repository, ending with [suffix] (case-insensitive; is empty without restriction). */
    fun requireRelease(url: String, suffix: String?) {
        val parsed = url.toHttpUrl()
        requireHttps(parsed)
        require(parsed.host == release.host)
        require(parsed.encodedPath.startsWith(release.encodedPath))
        requireSuffix(parsed, suffix)
    }

    /**
     * [url] can only be [official] itself, or a prefix in [mirrors] + [official].
     * [suffix] is the update package rule when it is `.apk`; When empty, it is the rule for voice packets; [official] can be a Release or an upstream address.
     * Failing to qualify [IllegalArgumentException].
     */
    fun requireTrusted(url: String, official: String, mirrors: List<UpdateMirror>, suffix: String?) {
        if (url == official) {
            if (suffix != null) requireRelease(url, suffix) else requireOfficialPackUrl(url)
            return
        }
        require(mirrors.any { url == it.prefix + official }) { "not an official or configured mirror URL" }
        // The official address of the update package has already been verified by the caller; Voice packs have two official addresses, and the mirror can only be placed at the Release address.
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
