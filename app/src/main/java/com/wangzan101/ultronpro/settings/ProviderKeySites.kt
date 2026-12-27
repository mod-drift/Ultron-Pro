package com.wangzan101.ultronpro.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * On each provider's official API Key application page, you can identify the hostname by baseURL: select the preset or manually enter the official address, and you will get a direct link.
 * Only accept addresses listed in official documentation/console, follow the [ProviderPresets] list; If you can't recognize it, it's null, and the interface won't display any links.
 */
object ProviderKeySites {
    private val byHost: Map<String, String> = mapOf(
        "api.deepseek.com" to "https://platform.deepseek.com/api_keys",
        "dashscope.aliyuncs.com" to "https://bailian.console.aliyun.com/#/api-key",
        "token-plan.cn-beijing.maas.aliyuncs.com" to "https://bailian.console.aliyun.com/cn-beijing/subscription/token-plan/personal",
        "api.moonshot.cn" to "https://platform.moonshot.cn/console/api-keys",
        "open.bigmodel.cn" to "https://bigmodel.cn/usercenter/proj-mgmt/apikeys",
        "api.siliconflow.cn" to "https://cloud.siliconflow.cn/account/ak",
        "ark.cn-beijing.volces.com" to "https://ark.volcengine.com/region:cn-beijing/openManagement?advancedActiveKey=model",
        "api.minimax.cn" to "https://platform.minimaxi.com/user-center/basic-information/interface-key",
        "api.stepfun.com" to "https://platform.stepfun.com/interface-key",
        "tokenhub.tencentmaas.com" to "https://console.cloud.tencent.com/hunyuan/api-key",
        "qianfan.baidubce.com" to "https://console.bce.baidu.com/qianfan/ais/console/apiKey",
        "openrouter.ai" to "https://openrouter.ai/settings/keys",
        "api.anthropic.com" to "https://console.anthropic.com/settings/keys",
        "generativelanguage.googleapis.com" to "https://aistudio.google.com/app/apikey",
        "api.openai.com" to "https://platform.openai.com/api-keys",
        "api.x.ai" to "https://console.x.ai/",
        "api.mistral.ai" to "https://console.mistral.ai/api-keys",
        "api.groq.com" to "https://console.groq.com/keys",
        "api.cloudflare.com" to "https://dash.cloudflare.com/profile/api-tokens",
    )

    /**
     * On the same host, there are several types of access with different keys (Volcano Ark pay-as-you-go and its two subscription plans): based on preset addresses, preceding hostnames.
     * Coding Plan with Ark API Key; The exclusive key for the Agent Plan can be obtained from the package page.
     */
    private val byPreset: Map<String, String> = mapOf(
        "https://ark.cn-beijing.volces.com/api/coding/v3" to "https://ark.volcengine.com/region:cn-beijing/apikey",
        "https://ark.cn-beijing.volces.com/api/plan/v3" to "https://ark.volcengine.com/region:cn-beijing/subscription/agent-plan",
    )

    /** [baseUrl] Matching official Key application page: first enter the preset address, then the hostname; Recognition (including invalid address) is null. */
    fun forBaseUrl(baseUrl: String): String? =
        ProviderPresets.forBaseUrl(baseUrl)?.let { byPreset[it.baseUrl] } ?: byHost[baseUrl.trim().toHttpUrlOrNull()?.host]
}
