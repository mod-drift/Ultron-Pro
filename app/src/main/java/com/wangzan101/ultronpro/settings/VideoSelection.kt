package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.VideoBackend
import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.core.model.VideoCapabilities

/** A service provider that can generate videos, and the video protocol it talks about. */
data class VideoProvider(val provider: Provider, val backend: VideoBackend)

/**
 * The one that generated the video: the added service provider ([provider] is not null, Key and request header are taken from it),
 * Or the service added on the video page ([provider] is null, Key is [VideoSettings.serviceKey]).
 */
data class VideoTarget(val id: String, val baseUrl: String, val backend: VideoBackend, val provider: Provider? = null) {
    companion object {
        fun of(p: VideoProvider) = VideoTarget(p.provider.id, p.provider.baseUrl, p.backend, p.provider)
    }
}

/**
 * Are the saved video selections compatible with the current service provider?
 * Do not clear the selection when it does not match ([Stale]) (the user can continue to use it by changing the address back), but there is no generated port in the task, the setting page explains the reason, and the request will never be sent to an address that does not speak this protocol.
 */
sealed interface VideoSelection {
    /** The service provider has not been selected yet. */
    data object None : VideoSelection

    /** An available service provider has been selected, but the model has not been filled in yet. */
    data class NoModel(val target: VideoTarget) : VideoSelection

    data class Ready(val target: VideoTarget, val model: String, val capabilities: VideoCapabilities) : VideoSelection

    data class Stale(val reason: Reason) : VideoSelection

    enum class Reason {
        /** The selected service provider has been deleted. */
        ProviderRemoved,

        /** The service provider is still there, but the address has been changed, and it no longer says the video protocol originally selected (or this version does not recognize that protocol). */
        NoLongerCompatible,
    }
}

/** Filter service providers according to the declaration of [VideoBackends] and check the stored selections; pure function, does not touch storage. */
object VideoProviders {
    fun compatible(providers: List<Provider>): List<VideoProvider> =
        providers.mapNotNull { p -> VideoBackends.forBaseUrl(p.baseUrl)?.let { VideoProvider(p, it) } }

    /**
     * [services] are services added on the video page: their addresses do not have to be official, the protocol is the one selected by the user;
     * The added service providers still only recognize the address specified in [VideoBackend.serves].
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
