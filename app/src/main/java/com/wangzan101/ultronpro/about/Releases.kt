package com.wangzan101.ultronpro.about

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A released version: version number (without v), title, update description (Markdown), release date, release page, APK direct link. */
data class ReleaseInfo(
    val version: String,
    val name: String,
    /** Update instructions. */
    val notes: String,
    /** Release date yyyy-MM-dd; empty when the source is not written. */
    val date: String?,
    val pageUrl: String,
    val apkUrl: String?,
    /** The number of bytes of the APK attachment; it is empty when the interface is not provided. */
    val apkSize: Long? = null,
    /** Summary of APK attachment, in the form of `sha256:<hex>`; earlier attachments are not available, and only the package name, version number and signature are used to check. */
    val apkDigest: String? = null,
    /** The attachment list has been read. An empty apkUrl indicates that there is no compatible package in the list. */
    val apkListKnown: Boolean = false,
) {
    /** Address opened "down from GitHub": there is a APK straight chain down to APK, or open the release page without it. */
    val downloadUrl: String get() = apkUrl ?: pageUrl
}

/**
 * Read the version information of GitHub release page interface (releases/latest): tag_name, name, body, published_at, html_url,
 * and the browser_download_url of the native APK in assets (see [pickApk]).
 */
object Releases {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Releases use `Ultron-Pro-v<version>.apk` plus optional architecture-specific `-<suffix>.apk` assets.
     * The key is the Android ABI name, and the value is the attachment name suffix.
     */
    private val ABI_APK_SUFFIX = mapOf("arm64-v8a" to "arm64")

    /** An attachment in the release. When checking the update and going to the bottom of the release page, the attachment information is read from the web page, and the fields are consistent with the API. */
    internal data class ReleaseAsset(val name: String, val url: String, val size: Long? = null, val digest: String? = null)

    /** [deviceAbis] is the ABI supported by this machine, sorted by preference (Build.SUPPORTED_ABIS); when empty, only the full architecture package is taken. */
    fun fromGitHub(text: String, deviceAbis: List<String> = emptyList()): ReleaseInfo {
        val o = json.parseToJsonElement(text).jsonObject
        val tag = o.str("tag_name") ?: error("no tag_name")
        val body = o.str("body").orEmpty()
        val assets = (o["assets"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toAsset() }
        val apk = pickAsset(assets.orEmpty(), deviceAbis)
        val version = AppVersion.normalize(tag)
        return ReleaseInfo(
            version = version,
            name = o.str("name")?.takeIf { it.isNotBlank() } ?: version,
            notes = body.trim(),
            date = o.str("published_at")?.take(10)?.takeIf { it.length == 10 },
            pageUrl = o.str("html_url") ?: "${UltronProLinks.RELEASES}/tag/$tag",
            apkUrl = apk?.url,
            apkSize = apk?.size,
            apkDigest = apk?.digest,
            apkListKnown = assets != null,
        )
    }

    /**
     * The version found from the bottom of the release page: only tag, update description is empty (the description is only in the API).
     * If [assets] is null, it means that the attachment page cannot be read. At this time, the full architecture package address is inferred according to the fixed naming of ULTRON-PRO.
     * When the attachment page has been loaded, only packages in the list that are compatible with the device will be provided.
     */
    internal fun fromPage(tag: String, assets: List<ReleaseAsset>?, deviceAbis: List<String>, releasesUrl: String): ReleaseInfo {
        val base = releasesUrl.trimEnd('/')
        val apk = assets?.let { pickAsset(it, deviceAbis) }
        val version = AppVersion.normalize(tag)
        return ReleaseInfo(
            version = version,
            name = version,
            notes = "",
            date = null,
            pageUrl = "$base/tag/$tag",
            apkUrl = apk?.url ?: if (assets == null) "$base/download/$tag/ULTRON-PRO-$tag.apk" else null,
            apkSize = apk?.size,
            apkDigest = apk?.digest,
            apkListKnown = assets != null,
        )
    }

    /**
     * If the machine supports a certain architecture and there is a special package for this architecture in the release, use the special package (smaller); otherwise, use the full architecture package.
     * Only special packages for other architectures are not available (cannot be installed), and then open the release page.
     */
    internal fun pickAsset(assets: List<ReleaseAsset>, deviceAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        fun named(suffix: String) = apks.firstOrNull { it.name.endsWith("-$suffix.apk", ignoreCase = true) }
        val forDevice = deviceAbis.firstNotNullOfOrNull { abi -> ABI_APK_SUFFIX[abi]?.let(::named) }
        val universal = apks.firstOrNull { a -> ABI_APK_SUFFIX.values.none { a.name.endsWith("-$it.apk", ignoreCase = true) } }
        return forDevice ?: universal
    }

    /** Compares the selected APK fit for the machine with the same ABI priority as the attachments choose to use. */
    internal fun apkPreference(url: String?, deviceAbis: List<String>): Int {
        if (url == null) return 0
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val suffix = ABI_APK_SUFFIX.values.firstOrNull { name.endsWith("-$it.apk", ignoreCase = true) }
            ?: return 1
        val index = deviceAbis.indexOfFirst { ABI_APK_SUFFIX[it] == suffix }
        return if (index < 0) 0 else deviceAbis.size - index + 1
    }

    private fun JsonObject.toAsset(): ReleaseAsset? {
        val name = str("name") ?: return null
        val url = str("browser_download_url") ?: return null
        return ReleaseAsset(name, url, strOrNumber("size")?.toLongOrNull(), str("digest"))
    }

    /** For saving: write down the latest version found, the red dot will still be there when you open the app next time. */
    fun toJson(r: ReleaseInfo): JsonObject = buildJsonObject {
        put("version", r.version)
        put("name", r.name)
        put("notes", r.notes)
        r.date?.let { put("date", it) }
        put("pageUrl", r.pageUrl)
        r.apkUrl?.let { put("apkUrl", it) }
        r.apkSize?.let { put("apkSize", it) }
        r.apkDigest?.let { put("apkDigest", it) }
        if (r.apkListKnown) put("apkListKnown", true)
    }

    fun fromJson(o: JsonObject): ReleaseInfo? = runCatching {
        ReleaseInfo(
            version = o.str("version")!!, name = o.str("name") ?: o.str("version")!!, notes = o.str("notes").orEmpty(),
            date = o.str("date"), pageUrl = o.str("pageUrl") ?: UltronProLinks.RELEASES, apkUrl = o.str("apkUrl"),
            apkSize = o.strOrNumber("apkSize")?.toLongOrNull(), apkDigest = o.str("apkDigest"),
            apkListKnown = (o["apkListKnown"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }.getOrNull()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.strOrNumber(key: String): String? = (this[key] as? JsonPrimitive)?.content
}
