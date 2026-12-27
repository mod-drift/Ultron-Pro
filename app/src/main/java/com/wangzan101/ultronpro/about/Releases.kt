package com.wangzan101.ultronpro.about

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A published version: version number (without v), title, update notes (Markdown), release date, release page, APK direct link. */
data class ReleaseInfo(
    val version: String,
    val name: String,
    /** Update notes. */
    val notes: String,
    /** Release date: yyyy-MM-dd; Source is blank when not written. */
    val date: String?,
    val pageUrl: String,
    val apkUrl: String?,
    /** The number of bytes in APK attachments; The interface is empty when not provided. */
    val apkSize: Long? = null,
    /** Summary of APK attachments, in the form `sha256:<hex>`; Earlier attachments do not have these; at this point, only the package name, version number, and signature are used for check-up. */
    val apkDigest: String? = null,
    /** Read into the attachment list; an empty apkUrl means there is no compatible package in the list. */
    val apkListKnown: Boolean = false,
) {
    /** "Download from GitHub" opens the link: if there is an APK, download the APK; if not, open the release page. */
    val downloadUrl: String get() = apkUrl ?: pageUrl
}

/**
 * Read the version information of the GitHub publishing page interface (releases/latest): tag_name, name, body, published_at, html_url,
 * and the browser_download_url of the locally suitable APK in assets (see [pickApk]).
 */
object Releases {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Releases use `Ultron-Pro-v<version>.apk` plus optional architecture-specific `-<suffix>.apk` assets.
     * The key is the Android ABI name, and the value is the attachment name suffix.
     */
    private val ABI_APK_SUFFIX = mapOf("arm64-v8a" to "arm64")

    /** An attachment in the release. When checking updates and using the publishing page as a backup, the attachment information is read from the webpage, with fields matching the API. */
    internal data class ReleaseAsset(val name: String, val url: String, val size: Long? = null, val digest: String? = null)

    /** [deviceAbis] is the ABI supported by the machine, sorted by preference (Build.SUPPORTED_ABIS); When null, only the full architecture package is retrieved. */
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
     * Version found from the release page bottom: only tag, update notes are empty (instructions are only in the API).
     * [assets] means the attachment page cannot be read; in this case, the full architecture package address is inferred based on ULTRON-PRO's fixed name.
     * When reading the attachment page, only packages compatible with the device from the list are provided.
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
     * If the machine locally supports a certain architecture and the release includes a dedicated package for that architecture, the dedicated package (smaller) is selected; Otherwise, take the full architecture package.
     * If you only have dedicated packages for other architectures and don't install (can't be installed), then open the release page.
     */
    internal fun pickAsset(assets: List<ReleaseAsset>, deviceAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        fun named(suffix: String) = apks.firstOrNull { it.name.endsWith("-$suffix.apk", ignoreCase = true) }
        val forDevice = deviceAbis.firstNotNullOfOrNull { abi -> ABI_APK_SUFFIX[abi]?.let(::named) }
        val universal = apks.firstOrNull { a -> ABI_APK_SUFFIX.values.none { a.name.endsWith("-$it.apk", ignoreCase = true) } }
        return forDevice ?: universal
    }

    /** Compare the compatibility of selected APKs for your device, using the same ABI priority as accessory selection. */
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

    /** For storage: note the most recent version you found; the red dot will still appear the next time you open the app. */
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
