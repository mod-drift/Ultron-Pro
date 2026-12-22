package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.PromptCaching
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Commonly used service provider templates when adding models: only prefill the interface type, Base URL and initial check of capabilities.
 * The model name and Key are filled in by the user, and the capabilities can also be changed.
 * [sessionHeader] is the request header name that the service provider requires to put the conversation session number (see [com.wangzan101.ultronpro.core.model.ModelSession]); if not required, it is null.
 * [selfHosted] is a service for users running their own machines: [baseUrl] is just a default port for the machine, and the form changes the user to the address of the machine, and Key can not fill it out.
 * [familyTokens] is a word (lowercase) that is included in the company’s own model name: When there are other models listed under Key, the own model will be tried first by default (see [ModelOptions.candidates]);
 * Those who host multiple models and run them themselves will not be given.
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
     * The thinking gear specified in this official document: When the list interface does not return to the gear level (this is mostly the case for OpenAI compatible protocols), press it on the interface to select the gear.
     * Only fill in the values confirmed by official documents, do not guess; follow the order specified by the service provider.
     */
    val reasoningLevels: List<String> = emptyList(),
    /** The address contains parameters that need to be replaced by the user (such as {account_id}) or the service provider requires filling in a personalized endpoint: the address is allowed to be edited on the interface. */
    val urlEditable: Boolean = false,
)

object ProviderPresets {
    private fun caps(vision: Boolean = false, context: Int = 64_000, caching: PromptCaching = PromptCaching.Implicit) =
        Capabilities(toolCalls = true, vision = vision, contextTokens = context, reasoning = false, promptCaching = caching)

    /** A template that matches the Base URL (if another template is selected when adding, or when the address is given directly in the test, the initial value of the capability is filled in based on the address); if not, it is null. */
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
     * The host name is the same as the address of the service provider template (the path can be different): When customizing the official address of a certain company, it is recommended to use that template instead.
     * Services run by yourself (local address) are not counted. If the address is not recognized or does not match, it is null.
     */
    fun forHost(url: String): ProviderPreset? {
        val host = url.trim().toHttpUrlOrNull()?.host ?: return null
        // The spectra for the brain spectrum is API and CodingKK2KT; the common path is more specific foresets.
        return all.filter { !it.selfHosted && it.baseUrl.isNotEmpty() && it.baseUrl.toHttpUrlOrNull()?.host == host }
            .maxByOrNull { pathOverlap(it.baseUrl, url) }
    }

    val all: List<ProviderPreset> = listOf(
        // The context of the two models starting from V4 (deepseek-flash / deepseek-v4-pro) is 1M: when the window is still at the old default of 64k,
        // Compression changes the request prefix frequently, the prefix cache of the service provider is not working, and the cost of the same task is several times lower
        // Thinking slot by official document (create-chat-completion): reasoning_effort is probably none/low/high/max, but it's not a good idea to be a good person
        // none turns off thinking, and the others are on; when omitted, the server defaults to thinking on. Leave minimal/medium/xhigh blank: Officially, they are just aliases
        ProviderPreset("DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com", caps(context = 1_000_000),
            familyTokens = listOf("deepseek"), reasoningLevels = listOf("none", "low", "high", "max")),
        // This is a very small number of models (e. g. qwen3.5 series) that are visible caches on a OpenAI compatible interface: without a mark, they are never used again
        ProviderPreset("General Yi Chi", ProviderConfig.Kind.OpenAiCompat, "https://dashscope.aliyuncs.com/compatible-mode/v1", caps(caching = PromptCaching.Explicit), familyTokens = listOf("qwen")),
        // (a) Refinement of Token Plan (subscribe to the package): Key is the beginning of sk-sp- and the address of Key, which is charged in volume, is not common to each other and must be used in pairs;
        // For the OpenAI compatible address, see Bailian Token Plan Quick Start. A Key can use Qianwen, DeepSeek, Kimi, GLM, etc. If the model cannot be listed, fill it in manually (such as qwen3.7-plus)
        ProviderPreset("Ariyun Plumbing Token Plan", ProviderConfig.Kind.OpenAiCompat, "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", caps(), familyTokens = listOf("qwen")),
        ProviderPreset("Kimi", ProviderConfig.Kind.OpenAiCompat, "https://api.moonshot.cn/v1", caps(), familyTokens = listOf("kimi", "moonshot")),
        ProviderPreset("Thinking", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4", caps(), familyTokens = listOf("glm")),
        // The Key of Coding Plan is separate from the standard API; for the dedicated address of OpenAI Chat Completion, see the Coding Plan Access Guide of Zhipu.
        ProviderPreset("Thinkbook Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/coding/paas/v4", caps(), familyTokens = listOf("glm")),
        // Host multiple open source models. Can you see the pattern?
        ProviderPreset("Silicon flow", ProviderConfig.Kind.OpenAiCompat, "https://api.siliconflow.cn/v1", caps()),
        // Bean bags: Model name filling model ID or reasoned access point ID(ep-...); this does not necessarily provide column model interfaces, and cannot list hand-fill them from time to time
        ProviderPreset("The volcano ark", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/v3", caps(vision = true, context = 128_000), familyTokens = listOf("doubao")),
        // Two subscription packages for the volcano ark, with a separate address from the charge-in-volume above (filled in /api/v3, without charge-in-aid).
        // Coding Plan uses Ark API Key; Agent Plan is its upgraded version (with more pictures, videos, and voices), and uses the exclusive Key in the package page. The two Keys are not common.
        // OpenAI "Accompatible address to the volcano ark file."Coding Plan / Agent Plan Access other tools." The official does not write a model interface.,Fill in when you cannot enter(Like ark-code-latest)
        ProviderPreset("Volcanic Ark Coding Plan", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/coding/v3", caps(context = 128_000), familyTokens = listOf("doubao")),
        ProviderPreset("Volcanic Ark Agent Plan", ProviderConfig.Kind.OpenAiCompat, "https://ark.cn-beijing.volces.com/api/plan/v3", caps(context = 128_000), familyTokens = listOf("doubao")),
        // Domestic stations; think about the default written in <think>, which is the answer to the body, and remains in history
        ProviderPreset("MiniMax", ProviderConfig.Kind.OpenAiCompat, "https://api.minimax.cn/v1", caps(vision = true, context = 200_000), familyTokens = listOf("minimax")),
        ProviderPreset("The stars of the steps", ProviderConfig.Kind.OpenAiCompat, "https://api.stepfun.com/v1", caps(), familyTokens = listOf("step")),
        // New model for hybrids on TokenHub (old api.hunyuan.cloud.tencent.com no longer uses new model)
        ProviderPreset("I'm a twirling bastard", ProviderConfig.Kind.OpenAiCompat, "https://tokenhub.tencentmaas.com/v1", caps(context = 256_000), familyTokens = listOf("hunyuan")),
        // Key is the bce-v3/... string generated by the console, as issued by Bearer
        ProviderPreset("- I'm a hundred thousand sails", ProviderConfig.Kind.OpenAiCompat, "https://qianfan.baidubce.com/v2", caps(), familyTokens = listOf("ernie")),
        ProviderPreset("OpenRouter", ProviderConfig.Kind.OpenAiCompat, "https://openrouter.ai/api/v1", caps()),
        // Subscribe, a Key model with multiple models; which protocols are followed by each model, which addresses are specified individually in the model list, and the type of interface here is only a retreat without a description.
        // Each request is accompanied by a session number, which is denied without a dialogue
        ProviderPreset("OpenCode Go", ProviderConfig.Kind.OpenAiCompat, "https://opencode.ai/zen/go/v1", caps(), sessionHeader = "x-opencode-session"),
        ProviderPreset("Anthropic", ProviderConfig.Kind.Anthropic, "https://api.anthropic.com", caps(vision = true, context = 200_000), familyTokens = listOf("claude")),
        ProviderPreset("Gemini", ProviderConfig.Kind.Gemini, "https://generativelanguage.googleapis.com", caps(vision = true, context = 128_000), familyTokens = listOf("gemini")),
        // Official API Go Responses: new main power model call tool must be used with Responses, Chat Completions device rejected. Column model is also GET6KTmodels
        ProviderPreset("OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1", caps(vision = true, context = 400_000), familyTokens = listOf("gpt")),
        ProviderPreset("xAI", ProviderConfig.Kind.OpenAiCompat, "https://api.x.ai/v1", caps(vision = true, context = 256_000), familyTokens = listOf("grok"), sessionHeader = "x-grok-conv-id"),
        // Column model interfaces indicate whether each model can access tools, visuals and context length
        ProviderPreset("Mistral", ProviderConfig.Kind.OpenAiCompat, "https://api.mistral.ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("mistral")),
        ProviderPreset("Groq", ProviderConfig.Kind.OpenAiCompat, "https://api.groq.com/openai/v1", caps(context = 128_000)),
        // Cloudflare Workers AI: OpenAI Compatible Endpoints,address {account_id} To replace with Cloudflare Account ID
        ProviderPreset("Cloudflare Workers AI", ProviderConfig.Kind.OpenAiCompat, "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1", caps(vision = true, context = 128_000), familyTokens = listOf("llama-3.3", "gpt-oss", "llama-4", "llama", "gemma", "mistral"), urlEditable = true),
        // Run on your own machine: address is the default port of your own machine, changed to the local area network address of your computer while running on the computer; no Key
        ProviderPreset("Ollama", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:11434/v1", caps(), selfHosted = true),
        ProviderPreset("LM Studio", ProviderConfig.Kind.OpenAiCompat, "http://127.0.0.1:1234/v1", caps(), selfHosted = true),
        ProviderPreset("Custom", ProviderConfig.Kind.OpenAiCompat, "", caps()),
    )

    val custom: ProviderPreset get() = all.last()

    /** When there are multiple presets on the same host, choose the closer one based on the same length of the segment-by-segment path; maintain the preset order when the root addresses are parallel. */
    private fun pathOverlap(presetUrl: String, inputUrl: String): Int {
        val preset = presetUrl.trimEnd('/').toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        val input = inputUrl.trim().toHttpUrlOrNull()?.pathSegments?.filter { it.isNotBlank() } ?: return 0
        return preset.indices.count { preset[it] == input.getOrNull(it) }
    }
}
