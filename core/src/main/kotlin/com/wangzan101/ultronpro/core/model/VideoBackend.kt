package com.wangzan101.ultronpro.core.model

import okhttp3.OkHttpClient

/**
 * Connection information required to create a video model: address, key, model name, and request header all taken from the service provider chosen by the user.
 * The key is only placed here and handed over to the adapter; no logs or error messages are inserted.
 * [nextKey] When not null, the adapter requests one key pool each time; [keyLedger] This key is either rejected upstream (429/401/403) or recorded on success.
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
 * A declaration of a video generation interface (protocol): which service provider addresses say this protocol, what each model can do, and how to build adapters.
 *
 * Video generation is a service provider's capability, not every one has it: the settings page only lists [serves] recognized providers, and tasks only create ports for recognized providers.
 * Connecting to a new one: write a [VideoModel] adapter plus one [VideoBackend], register it in [VideoBackends.all];
 * Tools (`video_generate`), the app side spawn ports, and tasks do not need to be changed. Service providers must be mainstream and trustworthy (see project rules).
 */
interface VideoBackend {
    /** Save the name of the settings; You can only add them later, without changing your name or deleting them. */
    val id: String

    /** Example of a model input box on the settings page (model ID in the official documentation). */
    val modelHint: String

    /** The video model page directly lists the selected model (model ID in the official documentation); Users outside the list can fill in manually. */
    val models: List<String> get() = listOf(modelHint)

    /** The official address of those companies that only make videos without chat interfaces (such as Keling): used when connecting to it individually on video pages; The rest are null. */
    val defaultBaseUrl: String? get() = null

    /** The service provider's Base URL does not specify this kind of protocol. Only addresses specified in official documents are accepted; custom addresses and transit are not accepted. */
    fun serves(baseUrl: String): Boolean

    /** [model] What can be done? Specify each model according to official documentation; Unrecognized models (such as inference access point IDs) are assigned to the parts supported by each model. */
    fun capabilities(model: String): VideoCapabilities

    fun create(endpoint: VideoEndpoint): VideoModel
}

/** Connected video generation protocol. */
object VideoBackends {
    val all: List<VideoBackend> = listOf(ArkSeedance, OpenAiVideos, DashScopeWan, MiniMaxHailuo, ZhipuCogVideo, SiliconFlowVideo, KlingVideo)

    fun of(id: String?): VideoBackend? = all.firstOrNull { it.id == id }

    /** Which protocol can this service provider's address use to generate videos? None recognize it as null. */
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.firstOrNull { it.serves(baseUrl) }
}
