package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.VideoBackend
import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.core.model.VideoCapabilities

/** A service provider capable of generating videos, and the video protocol it mentions. */
data class VideoProvider(val provider: Provider, val backend: VideoBackend)

/**
 * The company that generated the video: the added service provider ([provider] does not take it for null, Key, or request header),
 * Or add services to the video page ([provider] is null, Key is [VideoSettings.serviceKey]).
 */
data class VideoTarget(val id: String, val baseUrl: String, val backend: VideoBackend, val provider: Provider? = null) {
    companion object {
        fun of(p: VideoProvider) = VideoTarget(p.provider.id, p.provider.baseUrl, p.backend, p.provider)
    }
}

/**
 * Does the available video selection match the current service provider?
 * If the match ([Stale]) does not clear, the selection is not cleared (the user can continue using the address after changing it back), but do not create a generation port or settings page in the task to explain the reason. Never send requests to addresses that do not mention such protocols.
 */
sealed interface VideoSelection {
    /** I haven't chosen a service provider yet. */
    data object None : VideoSelection

    /** I chose a service provider that could be used, but I haven't filled out the model yet. */
    data class NoModel(val target: VideoTarget) : VideoSelection

    data class Ready(val target: VideoTarget, val model: String, val capabilities: VideoCapabilities) : VideoSelection

    data class Stale(val reason: Reason) : VideoSelection

    enum class Reason {
        /** The chosen service provider has been deleted. */
        ProviderRemoved,

        /** The service provider is still there, but the address has changed, no longer mentioning the video protocol you chose (or that this version doesn't recognize that protocol). */
        NoLongerCompatible,
    }
}

/** Filter service providers by [VideoBackends] declarations and verify existing selections; Pure functions, no storage touch. */
object VideoProviders {
    fun compatible(providers: List<Provider>): List<VideoProvider> =
        providers.mapNotNull { p -> VideoBackends.forBaseUrl(p.baseUrl)?.let { VideoProvider(p, it) } }

    /**
     * [services] are services added to video pages: their addresses don't have to be official, and the protocol should be the user-chosen type;
     * Added providers still only recognize addresses specified in [VideoBackend.serves].
     */
    fun resolve(choice: VideoChoice?, providers: List<Provider>, services: List<VideoService> = emptyList()): VideoSelection {
        choice ?: return VideoSelection.None
        val target = services.firstOrNull { it.id == choice.providerId }?.let { s ->
            val backend = VideoBackends.of(s.backendId) ?: return VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible)
            VideoTarget(s.id, s.baseUrl, backend)
        } ?: run {
            val provider = providers.firstOrNull { it.id == choice.providerId }
                ?: return VideoSelection.Stale(VideoSelection.Reason.ProviderRemoved)
            val backend = VideoBackends.of(choice.backendId)?.takeIf { it.serves(provider.baseUrl) }
                ?: return VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible)
            VideoTarget.of(VideoProvider(provider, backend))
        }
        val model = choice.model.trim()
        if (model.isEmpty()) return VideoSelection.NoModel(target)
        return VideoSelection.Ready(target, model, target.backend.capabilities(model))
    }
}
