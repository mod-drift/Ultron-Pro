package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.PromptCaching
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Common service provider templates when adding models: only pre-fill the interface type, base URL, and initial checkboxes for capabilities,
 * The model name and key are filled in by the user, and the capability can also be changed.
 * [sessionHeader] is the first name of the request requested by the service provider to place the conversation session number (see [com.wangzan101.ultronpro.core.model.ModelSession]); If you don't want it, it's null.
 * [selfHosted] is a service running on the user's own machine: [baseUrl] is just the default port of the machine. The form asks the user to change the address to that machine, and the key can be omitted.
 * [familyTokens] is a word that appears in the name of this brand's own model (lowercase): if there are other models listed under Key, the default is to try your own model first (see [ModelOptions.candidates]);
 * Hosting multiple models or running them yourself is not provided.
 */
data class ProviderPreset(
    val label: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val capabilities: Capabilities,
    val sessionHeader: String? = null,
    val selfHosted: Boolean = false,
    val familyTokens: List<String> = emptyList(),
    /**
     * This official document specifies the thinking mode: when the list interface does not revert to the file (which is usually the case for OpenAI compatible protocols), the interface will assign an option to the file by pressing it.
     * Only fill in values confirmed by official documents, no guessing; Follow the order specified by the service provider.
     */
    val reasoningLevels: List<String> = emptyList(),
    /** Addresses containing parameters that need to be replaced by the user (such as {account_id}) or requested by the service provider to enter personalized endpoints: Address editing is allowed on the interface. */
    val urlEditable: Boolean = false,
)

object ProviderPresets {
    private fun caps(vision: Boolean = false, context: Int = 64_000, caching: PromptCaching = PromptCaching.Implicit) =
        Capabilities(toolCalls = true, vision = vision, contextTokens = context, reasoning = false, promptCaching = caching)

    /** Template matching the base URL (if another template was selected when adding or when directly assigned to an address during testing, the initial capability value is filled in according to the address); Not null. */
    fun forBaseUrl(url: String): ProviderPreset? {
        val raw = url.trim().trimEnd('/')
        val normalized = Provider.cleanBaseUrl(url) ?: raw
        return all.firstOrNull { preset ->
            preset.baseUrl.isNotEmpty() && (
                raw == preset.baseUrl.trimEnd('/') ||
                normalized == preset.baseUrl.trimEnd('/') ||
                (preset.baseUrl.contains('{') && (matchesTemplate(preset.baseUrl, raw) || matchesTemplate(preset.baseUrl, normalized)))
            )
        }
    }

    private fun matchesTemplate(template: String, url: String): Boolean {
        val parts = template.split("{account_id}")
        if (parts.size != 2) return false
        val prefix = parts[0]
        val suffix = parts[1].trimEnd('/')
        val trimmed = url.trim().trimEnd('/')
        if (!trimmed.startsWith(prefix) || !trimmed.endsWith(suffix)) return false
        val middle = trimmed.substring(prefix.length, trimmed.length - suffix.length)
        return middle.isNotEmpty() && !middle.contains('/')
    }

    /**
     * The hostname matches the address of the service provider's template (paths can vary): If you have entered the official address of a certain provider, it is recommended to use that template instead.
     * Services run by yourself (local address) are not counted. Address not recognized or no matching is null.
     */
    fun forHost(url: String): ProviderPreset? {
        val host = url.trim().toHttpUrlOrNull()?.host ?: return null
        // Zhipu's standard API and Coding Plan use different paths for the same host; Common paths are more specific presets.
        return all.filter { !it.selfHosted && it.baseUrl.isNotEmpty() && it.baseUrl.toHttpUrlOrNull()?.host == host }
            .maxByOrNull { pathOverlap(it.baseUrl, url) }
    }

    val all: List<ProviderPreset> = listOf(
        // From V4 onwards, both models (deepseek-flash / deepseek-v4-pro) have 1M contexts: when the window still defaults to 64k,
        // Compression frequently rewrites the request prefix, causing the provider's prefix cache to fail entirely, resulting in several times the cost difference for the same task
        // Think about the level according to the official documentation (create-chat-completion): reasoning_effort Possible values are none/low/high/max,
        // None Turn off Think, turn on others; If omitted, the server defaults to 'thinking' on. Do not fill in minimal/medium/xhigh: the official label says they are just aliases
        ProviderPreset("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", caps(context = 1_000_000),
            familyTokens = listOf("deepseek"), reasoningLevels = listOf("none", "low", "high", "max")),
        // On OpenAI's compatible interfaces, many models (such as the QWEN 3.5 series) only have explicit cache: if not marked, they are never reused
        ProviderPreset("Qwen", ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1", caps(caching = PromptCaching.Explicit), familyTokens = listOf("qwen")),
        // Bailian Token Plan (subscription package): The key starts with sk-sp- and is not compatible with the pay-as-you-go key or address, so they must be paired;
        // For OpenAI-compatible addresses, see Bailian's Token Plan Quick Start. A key can be Qianwen, DeepSeek, Kimi, GLM, etc.; if the model cannot be listed, manually fill in (e.g., qwen3.7-plus).
        ProviderPreset("Alibaba Cloud Bailian Token Plan", ProviderConfig.Kind.OpenAiCompat, "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", caps(), familyTokens = listOf("qwen")),
        ProviderPreset("Kimi", ProviderConfig.Kind.OpenAiCompat, "https://api.moonshot.cn/v1", caps(), familyTokens = listOf("kimi", "moonshot")),
        ProviderPreset("Zhipu", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4", caps(), familyTokens = listOf("glm")),
        // The Coding Plan Key and the standard API are separate; OpenAI Chat Completion dedicated address is a guide for Coding Plan access on Zhipu.
        ProviderPreset("Zhipu Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/coding/paas/v4", caps(), familyTokens = listOf("glm")),
        // Hosting multiple open-source models, whether you can view the images depends on the model
        ProviderPreset("SiliconFlow", ProviderConfig.Kind.OpenAiCompat, "https://api.siliconflow.cn/v1", caps()),
        // Doubao: Enter the model ID or inference access point ID (ep-...) for the model name; This company may not provide a column model interface; if you can't produce a column, you can fill in manually
        ProviderPreset("Volcengine Ark", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/v3", caps(vision = true, context = 128_000), familyTokens = listOf("doubao")),
        // Volcano Ark's two subscription packages are separate from the pay-as-you-go option (fill in /api/v3 without deducting the package limit, charged separately).
        // Coding Plan with Ark API Key; Agent Plan is an upgraded version (adding raw images, videos, and voice), using the exclusive key on the package page; the two keys are not interchangeable.
        // For OpenAI compatible addresses, see the Volcano Ark documentation "Coding Plan / Agent Plan Connecting to Other Tools." The official team does not specify the model interface; if the column cannot be generated, it is manually filled in (e.g., ark-code-latest).
        ProviderPreset("Volcengine Ark Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/coding/v3", caps(context = 128_000), familyTokens = listOf("doubao")),
        ProviderPreset("Volcengine Ark Agent Plan", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/plan/v3", caps(context = 128_000), familyTokens = listOf("doubao")),
        // Domestic Station; The thoughts are written by default in the reply body <think> , remaining in history as is
        ProviderPreset("MiniMax", ProviderConfig.Kind.OpenAiCompat, "https://api.minimax.cn/v1", caps(vision = true, context = 200_000), familyTokens = listOf("minimax")),
        ProviderPreset("StepFun", ProviderConfig.Kind.OpenAiCompat, "https://api.stepfun.com/v1", caps(), familyTokens = listOf("step")),
        // Hun Yuan's new model is on TokenHub (old api.hunyuan.cloud.tencent.com no longer supports new models)
        ProviderPreset("Tencent Hunyuan", ProviderConfig.Kind.OpenAiCompat, "https://tokenhub.tencentmaas.com/v1", caps(context = 256_000), familyTokens = listOf("hunyuan")),
        // The key is the console-generated bce-v3/... That string, as Bearer posted
        ProviderPreset("Baidu Qianfan", ProviderConfig.Kind.OpenAiCompat, "https://qianfan.baidubce.com/v2", caps(), familyTokens = listOf("ernie")),
        ProviderPreset("OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", caps()),
        // Subscription-based, one Key uses multiple models; Each model specifies which protocol and address each model uses; the interface types here are just a fallback when they are not specified.
        // Each request must include the conversation's session number; if not, reject (HTTP 400)
        ProviderPreset("OpenCode Go", ProviderConfig.Kind.OpenAiCompat, "https://opencode.ai/zen/go/v1", caps(), sessionHeader = "x-opencode-session"),
        ProviderPreset("Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com", caps(vision = true, context = 200_000), familyTokens = listOf("claude")),
        ProviderPreset("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", caps(vision = true, context = 128_000), familyTokens = listOf("gemini")),
        // Official API Responses: The new main model call tool must use Responses; Chat Completions with the tool will be rejected. Column models are also GET /models
        ProviderPreset("OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1", caps(vision = true, context = 400_000), familyTokens = listOf("gpt")),
        ProviderPreset("xAI", ProviderConfig.Kind.OpenAiCompat, "https://api.x.ai/v1", caps(vision = true, context = 256_000), familyTokens = listOf("grok"), sessionHeader = "x-grok-conv-id"),
        // The column model interface specifies whether each model can invoke tools, view diagrams, and specify context length
        ProviderPreset("Mistral", ProviderConfig.Kind.OpenAiCompat, "https://api.mistral.ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("mistral")),
        ProviderPreset("Groq", ProviderConfig.Kind.OpenAiCompat, "https://api.groq.com/openai/v1", caps(context = 128_000)),
        // Cloudflare Workers AI: OpenAI-compatible endpoint; {account_id} in the address must be replaced with the user's Cloudflare account ID
        ProviderPreset("Cloudflare Workers AI", ProviderConfig.Kind.OpenAiCompat, "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("llama-3.3", "gpt-oss", "llama-4", "llama", "gemma", "mistral"), urlEditable = true),
        // On your own machine: the address is the default port of your machine; when running on the computer, change it to the computer's LAN address; No Key
        ProviderPreset("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:11434/v1", caps(), selfHosted = true),
        ProviderPreset("LM Studio", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:1234/v1", caps(), selfHosted = true),
        ProviderPreset("Custom", ProviderConfig.Kind.OpenAiCompat, "", caps()),
    )

    val custom: ProviderPreset get() = all.last()

    /** If the same host has multiple presets, choose the closest one of the same length along each segment path; Maintain the preset order when root addresses are parallel. */
    private fun pathOverlap(presetUrl: String, inputUrl: String): Int {
        val preset = presetUrl.trimEnd('/').toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        val input = inputUrl.trim().toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        return preset.indices.count { preset[it] == input.getOrNull(it) }
    }
}
