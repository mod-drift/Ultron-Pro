package com.wangzan101.ultronpro.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The official pages of API Key are recognized by the host name of baseUrl: a preset or custom hand-written address is selected and a direct link is given.
 * Only the addresses specified in official documents/consoles will be accepted, and follow the list of [ProviderPresets]; if they are not recognized, they will be null, and the link will not be displayed on the interface.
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
     * Several accesses with different Keys on the same host (Volcano Ark pay-as-you-go and its two subscription packages): identify by the default address, preceded by the host name.
     * Coding Plan uses Ark API Key; Agent Plan’s exclusive Key can be obtained from the package page.
     */
    private val byPreset: Map<String, String> = mapOf(
        "https://ark.cn-beijing.volces.com/api/coding/v3" to "https://ark.volcengine.com/region:cn-beijing/apikey",
        "https://ark.cn-beijing.volces.com/api/plan/v3" to "https://ark.volcengine.com/region:cn-beijing/subscription/agent-plan",
    )

    /** [baseUrl] A suitable official Key application page: first press the default address, then the host name; if not recognized (including illegal address), it is null. */
    fun forBaseUrl(baseUrl: String): String? =
        ProviderPresets.forBaseUrl(baseUrl)?.let { byPreset[it.baseUrl] } ?: byHost[baseUrl.trim().toHttpUrlOrNull()?.host]
}
