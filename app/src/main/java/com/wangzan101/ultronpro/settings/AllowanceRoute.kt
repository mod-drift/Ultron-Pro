package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.core.model.usage.AllowanceSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where to check a service provider's balance: If the official address is recognized and the other party has an interface to check the balance, send [source]; Local machine and LAN service records [[selfHosted]. */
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
            // DeepSeek lists both addresses without /v1 and with /v1 as official access addresses.
            val label = if (url.toString().trimEnd('/') == "https://api.deepseek.com/v1") "DeepSeek" else preset?.label
            return when (label) {
                "DeepSeek" -> AllowanceRoute(AllowanceSource.DeepSeek)
                "Kimi" -> AllowanceRoute(AllowanceSource.Kimi)
                "Silicon-based flow" -> AllowanceRoute(AllowanceSource.SiliconFlow)
                "OpenRouter" -> AllowanceRoute(AllowanceSource.OpenRouter)
                else -> AllowanceRoute()
            }
        }

        private val selfHostedNames = ProviderPresets.all.filter { it.selfHosted }.map { it.label }.toSet()
    }
}
