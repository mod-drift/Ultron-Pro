package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.core.model.usage.AllowanceSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where to check the balance of a service provider: If the official address is recognized and the other party has an interface for checking the balance, [source]; the service record [selfHosted] in the local area network or local area network. */
internal data class AllowanceRoute(
    val source: AllowanceSource? = null,
    val selfHosted: Boolean = false,
) {
    companion object {
        fun forProvider(provider: Provider): AllowanceRoute {
            val url = provider.baseUrl.trim().toHttpUrlOrNull() ?: return AllowanceRoute()
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
                return AllowanceRoute()
            }
            val preset = ProviderPresets.forBaseUrl(url.toString())
            if (LocalHosts.bypassesProxy(url.host) && (preset?.selfHosted == true || provider.name in selfHostedNames)) {
                return AllowanceRoute(selfHosted = true)
            }
            // DeepSeek lists both addresses without /v1 and addresses with /v1 as official access addresses.
            val label = if (url.toString().trimEnd('/') == "https://api.deepseek.com/v1") "DeepSeek" else preset?.label
            return when (label) {
                "DeepSeek" -> AllowanceRoute(AllowanceSource.DeepSeek)
                "Kimi" -> AllowanceRoute(AllowanceSource.Kimi)
                "SiliconFlow" -> AllowanceRoute(AllowanceSource.SiliconFlow)
                "OpenRouter" -> AllowanceRoute(AllowanceSource.OpenRouter)
                else -> AllowanceRoute()
            }
        }

        private val selfHostedNames = ProviderPresets.all.filter { it.selfHosted }.map { it.label }.toSet()
    }
}
