package com.wangzan101.ultronpro.core.model

import okhttp3.OkHttpClient

/**
 * The connection information required to build a video model: address, key, model name, and request header are all taken from the service provider selected by the user.
 * The Key is only placed here and handed over to the adapter, and no log or error text is entered.
 * When [nextKey] is not null, each time the adapter requests a key from the key pool; [keyLedger] is the accounting when the key is rejected by the upstream (429/401/403) or used successfully.
 */
class VideoEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val http: OkHttpClient,
    val headers: Map<String, String> = emptyMap(),
    val nextKey: (() -> String?)? = null,
    val keyLedger: KeyLedger? = null,
)

/**
 * Declaration of a video generation interface (protocol): which service providers address this protocol, what each model can do, and how to build an adapter.
 *
 * Video generation is a capability of service providers, not everyone has it: the settings page only lists service providers that are recognized by [serves], and only builds ports for recognized ones in the task.
 * New one: write a [VideoModel] adapter and add a [VideoBackend], register it in [VideoBackends.all];
 * There is no need to change the tool (`video_generate`), the generation port and tasks on the App side. Service providers must be mainstream and credible (see project rules).
 */
interface VideoBackend {
    /** Save the name of the setting; it can only be added later, not renamed or deleted. */
    val id: String

    /** Example of setting page model input box (model ID in official documentation). */
    val modelHint: String

    /** The video model page directly lists the selected models (model IDs in the official documents); users outside the list can fill them in manually. */
    val models: List<String> get() = listOf(modelHint)

    /** The official address of those companies that only make videos and have no chat interface (such as Keling): used when picking it up separately on the video page; the rest are null. */
    val defaultBaseUrl: String? get() = null

    /** This Base URL of the service provider says whether this protocol is mentioned. Only addresses stated in official documents will be recognized. Custom addresses and transfers will not be recognized. */
    fun serves(baseUrl: String): Boolean

    /** What [model] can do is stated model by model according to the official documents; unrecognizable models (such as inference access point ID) are given to the parts supported by each model. */
    fun capabilities(model: String): VideoCapabilities

    fun create(endpoint: VideoEndpoint): VideoModel
}

/** The connected video generation protocol. */
object VideoBackends {
    val all: List<VideoBackend> = listOf(ArkSeedance, OpenAiVideos, DashScopeWan, MiniMaxHailuo, ZhipuCogVideo, SiliconFlowVideo, KlingVideo)

    fun of(id: String?): VideoBackend? = all.firstOrNull { it.id == id }

    /** Which protocol can this service provider address use to generate video? If neither protocol is recognized, it will be null. */
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.firstOrNull { it.serves(baseUrl) }
}
