package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.core.search.WebSearchProvider
import com.wangzan101.ultronpro.voice.model.VoiceVendor
import com.wangzan101.ultronpro.voice.model.VoiceVendors

/** Something a service provider can use to do it. Reading images is the model's skill (some models from the same company can be viewed, some cannot), not here. */
enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

/**
 * This company uses which interface to use when producing images and which models to provide first (according to official documentation). [presets] When not null, only these preset chat addresses can produce images
 * (For example, the package address can only be chatted).
 */
data class ImageLine(val protocol: ImageProtocol, val models: List<String>, val presets: List<String>? = null)

/**
 * A service provider: name, what they can do, how to handle each item. The "service provider" on the interface only recognizes this table: one per line, clearly stating what this key can be used for;
 * For each use (image production, video, listening, speaking, real-time, search), only the service provider that can do this is listed in the list, no longer guessing by interface type.
 *
 * Data does not migrate: chat service providers still exist [ProviderStore], voice accounts are in voice directories, search keys are in search settings; Here, they are simply identified as the same family.
 * - [presets]: This company's chat preset (ProviderPresets label); Recognized by the added service provider by address and then identified which one it is.
 * - [voice]: The voice account of this company (the ID of [VoiceVendors]). Check whether voice accounts and chat are the same key [VoiceVendor.chatAccounts].
 * - [image], [[video]: interfaces for image and video output; The video is the ID of [VideoBackends].
 * - [search]: Web search service.
 * - [separate]: The items that need to be created separately and filled out separately (for example, the voice of the volcano requires App ID and Token).
 * - [keyUrl]: The page for applying for Keys.
 */
data class Vendor(
    val id: String,
    val name: String,
    val presets: List<String> = emptyList(),
    val voice: String? = null,
    val image: ImageLine? = null,
    val video: List<String> = emptyList(),
    val search: WebSearchProvider? = null,
    val separate: Set<Ability> = emptySet(),
    val keyUrl: String? = null,
) {
    val voiceVendor: VoiceVendor? get() = voice?.let(VoiceVendors::byId)

    /** Can this added service provider follow the image of [image]: package addresses and other items not in [ImageLine.presets]? No. */
    fun imageFor(p: Provider): ImageLine? = image?.takeIf { line ->
        line.presets == null || ProviderPresets.forBaseUrl(p.baseUrl)?.label in line.presets
    }

    /** What this family can do is in the order [Ability]. Voice is calculated based on the model built into the voice account (only those who have heard it count as listening). */
    val abilities: List<Ability> by lazy {
        val v = voiceVendor?.preview.orEmpty()
        buildList {
            if (presets.isNotEmpty()) add(Ability.Chat)
            if (image != null) add(Ability.Image)
            if (video.isNotEmpty()) add(Ability.Video)
            if (v.any { it.stt != null }) add(Ability.Listen)
            if (v.any { it.tts != null }) add(Ability.Speak)
            if (v.any { it.realtime != null }) add(Ability.Realtime)
            if (search != null) add(Ability.Search)
        }
    }

    fun can(a: Ability) = a in abilities

    /** This also uses the same key as the chat (you can use it if you add a chat service provider, no need to fill in more). For families without chatting, each one was considered to be handled individually. */
    fun sharesKey(a: Ability): Boolean = presets.isNotEmpty() && a !in separate && when (a) {
        Ability.Listen, Ability.Speak, Ability.Realtime -> voiceVendor?.chatAccounts?.isNotEmpty() == true
        else -> true
    }
}

object Vendors {
    private const val ARK_SEEDANCE = "ark-seedance"
    private const val OPENAI_VIDEOS = "openai-videos"
    private const val DASHSCOPE_WAN = "dashscope-wan"
    private const val MINIMAX_HAILUO = "minimax-hailuo"
    private const val ZHIPU_COGVIDEO = "zhipu-cogvideo"
    private const val SILICONFLOW_VIDEO = "siliconflow-video"
    private const val KLING = "kling"

    val all: List<Vendor> = listOf(
        Vendor("deepseek", "DeepSeek", presets = listOf("DeepSeek"), search = WebSearchProvider.DeepSeek,
            keyUrl = "https://platform.deepseek.com/api_keys"),
        Vendor("bailian", "Qwen · Alibaba Cloud Bailian", presets = listOf("Qwen", "Alibaba Cloud Bailian Token Plan"), voice = "bailian",
            image = ImageLine(ImageProtocol.DashScope, listOf("wan2.7-image", "wan2.7-image-pro", "qwen-image-2.0", "qwen-image-2.0-pro"), listOf("Qwen")),
            video = listOf(DASHSCOPE_WAN),
            keyUrl = "https://bailian.console.aliyun.com/?tab=model#/api-key"),
        Vendor("ark", "Volcengine Ark", presets = listOf("Volcengine Ark", "Volcengine Ark Coding Plan", "Volcengine Ark Agent Plan"), voice = "volc",
            image = ImageLine(ImageProtocol.Seedream, listOf("doubao-seedream-5-5-261028"), listOf("Volcengine Ark")),
            video = listOf(ARK_SEEDANCE), separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime),
            keyUrl = "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"),
        Vendor("zhipu", "Zhipu", presets = listOf("Zhipu", "Zhipu Coding Plan"), voice = "zhipu",
            image = ImageLine(ImageProtocol.Zhipu, listOf("glm-image", "cogview-4-250304", "cogview-3-flash"), listOf("Zhipu")),
            video = listOf(ZHIPU_COGVIDEO),
            keyUrl = "https://open.bigmodel.cn/usercenter/proj-mgmt/apikeys"),
        Vendor("kimi", "Kimi", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.cn/console/api-keys"),
        Vendor("siliconflow", "SiliconFlow", presets = listOf("SiliconFlow"), voice = "siliconflow",
            image = ImageLine(ImageProtocol.SiliconFlow, listOf("Qwen/Qwen-Image", "Kwai-Kolors/Kolors", "Qwen/Qwen-Image-Edit-2509")),
            video = listOf(SILICONFLOW_VIDEO),
            keyUrl = "https://cloud.siliconflow.cn/account/ak"),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax"), voice = "minimax",
            image = ImageLine(ImageProtocol.MiniMax, listOf("image-01")), video = listOf(MINIMAX_HAILUO),
            keyUrl = "https://platform.minimaxi.com/user-center/basic-information/interface-key"),
        Vendor("stepfun", "StepFun", presets = listOf("StepFun"), keyUrl = "https://platform.stepfun.com/interface-key"),
        Vendor("hunyuan", "Tencent Hunyuan · Tencent Cloud", presets = listOf("Tencent Hunyuan"), voice = "tencent",
            separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)),
        Vendor("qianfan", "Baidu Qianfan", presets = listOf("Baidu Qianfan"), keyUrl = "https://console.bce.baidu.com/iam/#/iam/apikey/list"),
        Vendor("openai", "OpenAI", presets = listOf("OpenAI"), voice = "openai",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("gpt-image-1", "gpt-image-1-mini")),
            video = listOf(OPENAI_VIDEOS), keyUrl = "https://platform.openai.com/api-keys"),
        Vendor("gemini", "Google Gemini", presets = listOf("Gemini"), voice = "gemini",
            image = ImageLine(ImageProtocol.GeminiImage, listOf("gemini-2.5-flash-image")),
            search = WebSearchProvider.Google, keyUrl = "https://aistudio.google.com/apikey"),
        Vendor("anthropic", "Anthropic", presets = listOf("Anthropic"), keyUrl = "https://console.anthropic.com/settings/keys"),
        Vendor("xai", "xAI", presets = listOf("xAI"), image = ImageLine(ImageProtocol.Xai, listOf("grok-imagine-image-2.0")), keyUrl = "https://console.x.ai"),
        Vendor("mistral", "Mistral", presets = listOf("Mistral"), keyUrl = "https://console.mistral.ai/api-keys"),
        Vendor("groq", "Groq", presets = listOf("Groq"), voice = "groq", keyUrl = "https://console.groq.com/keys"),
        Vendor("openrouter", "OpenRouter", presets = listOf("OpenRouter"), keyUrl = "https://openrouter.ai/settings/keys"),
        Vendor("opencode", "OpenCode Go", presets = listOf("OpenCode Go")),
        Vendor("cloudflare", "Cloudflare Workers AI", presets = listOf("Cloudflare Workers AI")),
        Vendor("mimo", VoiceVendors.byId("mimo")?.name ?: "MiMo", voice = "mimo"),
        Vendor("xfyun", VoiceVendors.byId("xfyun")?.name ?: "xfyun", voice = "xfyun"),
        Vendor("azure", VoiceVendors.byId("azure")?.name ?: "Azure", voice = "azure"),
        Vendor("elevenlabs", "ElevenLabs", voice = "elevenlabs"),
        Vendor("deepgram", "Deepgram", voice = "deepgram"),
        Vendor("kling", "Kling", video = listOf(KLING), keyUrl = "https://app.klingai.com/global/dev/api-key"),
        Vendor("you", "You.com", search = WebSearchProvider.You, keyUrl = "https://you.com/platform"),
        Vendor("exa", "Exa", search = WebSearchProvider.Exa, keyUrl = "https://dashboard.exa.ai/api-keys"),
        Vendor("jina", "Jina", search = WebSearchProvider.Jina, keyUrl = "https://jina.ai/api-dashboard"),
        Vendor("ollama-cloud", "Ollama web search", search = WebSearchProvider.Ollama, keyUrl = "https://ollama.com/settings/keys"),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    fun byVoice(voiceVendorId: String?): Vendor? = all.firstOrNull { it.voice != null && it.voice == voiceVendorId }

    fun bySearch(p: WebSearchProvider?): Vendor? = all.firstOrNull { it.search != null && it.search == p }

    /** Which chat service provider has been added: recognize the preset by address. Custom addresses (relay, self-built) are not recognized, null. */
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    /** Service providers capable of [a]. */
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
