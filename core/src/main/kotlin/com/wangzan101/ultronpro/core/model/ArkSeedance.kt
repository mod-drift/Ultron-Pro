package com.wangzan101.ultronpro.core.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Statement from the Volcano Ark Seedance video. According to the official Ark documentation (verified November 2026):
 * - The data surface Base URL only has 'https://ark.cn-beijing.volces.com/api/v3`(「Base URL and authentication'; Coding Plan uses a different address and cannot generate videos.
 * - Values for each model (resolution / ratio / duration for "Create Video Generation Task"):
 *   Seedance 2.5: 4–30 seconds, 480p/720p/1080p/4k; Seedance 2.5 flash: 4–30 seconds, 480p/720p;
 *   Seedance 2.0: 4–15 seconds, 480p/720p/1080p/4k; Seedance 2.0 fast / mini: 4–15 seconds, 480p/720p.
 *   Aspect ratios are all selectable: 16:9, 4:3, 1:1, 3:4, 9:16, 21:9; Seedance 2.5 first frame raw video only supports adaptive (retaining the scale of the first frame image).
 *   Supported generate_audio 2.x (default true).
 * The full model ID for flash / fast / mini is not provided in the documentation; recognize it by the word in the name; Unrecognized models (inference access point ep -...、older versions) are given according to the portion supported by each model.
 */
object ArkSeedance : VideoBackend {
    override val id = "ark-seedance"
    override val modelHint = "doubao-seedance-2-0-260128"

    private const val HOST = "ark.cn-beijing.volces.com"
    private const val PATH = "/api/v3"

    private val ASPECTS = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "21:9")
    private val BASIC_RESOLUTIONS = setOf("480p", "720p")
    private val ALL_RESOLUTIONS = setOf("480p", "720p", "1080p", "4k")

    /** Unrecognized models: values accepted by both 2.0 and 2.5; Send adaptive when the first frame is present (accepted by both generations), do not send generate_audio (default by service provider). */
    internal val COMMON = VideoCapabilities(
        durations = 4..15, aspects = ASPECTS, resolutions = BASIC_RESOLUTIONS,
        supportsFirstFrame = true, firstFrameKeepsAspect = true, supportsAudio = false,
    )

    override fun serves(baseUrl: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host == HOST && url.port == 443 && url.encodedPath.trimEnd('/') == PATH
    }

    override fun capabilities(model: String): VideoCapabilities {
        val id = model.trim().lowercase()
        val light = listOf("flash", "fast", "mini").any { it in id }
        return when {
            "seedance-2-5" in id -> VideoCapabilities(
                durations = 4..30, aspects = ASPECTS, resolutions = if (light) BASIC_RESOLUTIONS else ALL_RESOLUTIONS,
                supportsFirstFrame = true, firstFrameKeepsAspect = true, supportsAudio = true,
            )
            "seedance-2-0" in id -> VideoCapabilities(
                durations = 4..15, aspects = ASPECTS, resolutions = if (light) BASIC_RESOLUTIONS else ALL_RESOLUTIONS,
                supportsFirstFrame = true, firstFrameKeepsAspect = false, supportsAudio = true,
            )
            else -> COMMON
        }
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = ArkSeedanceModel(
        endpoint.baseUrl, endpoint.apiKey, endpoint.model, capabilities(endpoint.model), endpoint.http, endpoint.headers,
        keySupplier = endpoint.nextKey, keyLedger = endpoint.keyLedger,
    )
}
