package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.core.search.WebSearchProvider
import com.wangzan101.ultronpro.voice.model.VoiceVendor
import com.wangzan101.ultronpro.voice.model.VoiceVendors

/** What a service provider can do. Reading pictures is the skill of the model (some models from the same company can, and some cannot), not here. */
enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

/**
 * Which interface should this company use to produce pictures and which models should be given first (written according to official documents). When [presets] is not null, only these chat preset addresses can produce pictures.
 * (For example, the package address can only chat).
 */
data class ImageLine(val protocol: ImageProtocol, val models: List<String>, val presets: List<String>? = null)

/**
 * One service provider: name, what to do, how to connect to each. The interface 's service provider' only recognizes this form: a line, write what this Key can do
 * For each purpose (picture, video, listening, speaking, real-time, search), only the service providers that can do this are listed in the list, no more guessing based on interface type.
 *
 * Data is not moved: the chat service provider still exists in [ProviderStore], the voice account is in the voice directory, and the search key is in the search settings; they are only recognized as the same company here.
 * - [presets]: This family's chat preset (label for ProviderPresets); the added server recognizes the preset by address and then which one.
 * - [voice]: This company’s voice account (the id of [VoiceVendors]). Check [VoiceVendor.chatAccounts] to see if the voice account and chat have the same key.
 * - [image], [video]: interface for exporting pictures and videos; video is the id of [VideoBackends].
 * - [search]: Web search service.
 * - [separate]: Those items that need to be opened separately and filled in separately (for example, the voice of the volcano requires App ID and Token).
 * - [keyUrl]: Page to apply for Key.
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

    /** Can this added service provider produce pictures according to [image]? If the package address, etc. are not in [ImageLine.presets], it will not work. */
    fun imageFor(p: Provider): ImageLine? = image?.takeIf { line ->
        line.presets == null || ProviderPresets.forBaseUrl(p.baseUrl)?.label in line.presets
    }

    /** What this company can do is in order of [Ability]. The voice is calculated according to the model built into the voice account (only those who have heard it can be heard). */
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

    /** This is the same Key used for chat (you can use it after adding a chat service provider, no need to fill it in again). If there is no chat with a family, everything will be treated separately. */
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
        Vendor("bailian", "Ari Yen Yen Yen", presets = listOf("General Yi Chi", "Ariyun Plumbing Token Plan"), voice = "bailian",
            image = ImageLine(ImageProtocol.DashScope, listOf("wan2.7-image", "wan2.7-image-pro", "qwen-image-2.0", "qwen-image-2.0-pro"), listOf("General Yi Chi")),
            video = listOf(DASHSCOPE_WAN),
            keyUrl = "https://bailian.console.aliyun.com/?tab=model#/api-key"),
        Vendor("ark", "The volcano ark", presets = listOf("The volcano ark", "Volcanic Ark Coding Plan", "Volcanic Ark Agent Plan"), voice = "volc",
            image = ImageLine(ImageProtocol.Seedream, listOf("doubao-seedream-5-5-261028"), listOf("The volcano ark")),
            video = listOf(ARK_SEEDANCE), separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime),
            keyUrl = "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"),
        Vendor("zhipu", "Thinking", presets = listOf("Thinking", "Thinkbook Coding Plan"), voice = "zhipu",
            image = ImageLine(ImageProtocol.Zhipu, listOf("glm-image", "cogview-4-250304", "cogview-3-flash"), listOf("Thinking")),
            video = listOf(ZHIPU_COGVIDEO),
            keyUrl = "https://open.bigmodel.cn/usercenter/proj-mgmt/apikeys"),
        Vendor("kimi", "Kimi", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.cn/console/api-keys"),
        Vendor("siliconflow", "Silicon flow", presets = listOf("Silicon flow"), voice = "siliconflow",
            image = ImageLine(ImageProtocol.SiliconFlow, listOf("Qwen/Qwen-Image", "Kwai-Kolors/Kolors", "Qwen/Qwen-Image-Edit-2509")),
            video = listOf(SILICONFLOW_VIDEO),
            keyUrl = "https://cloud.siliconflow.cn/account/ak"),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax"), voice = "minimax",
            image = ImageLine(ImageProtocol.MiniMax, listOf("image-01")), video = listOf(MINIMAX_HAILUO),
            keyUrl = "https://platform.minimaxi.com/user-center/basic-information/interface-key"),
        Vendor("stepfun", "The stars of the steps", presets = listOf("The stars of the steps"), keyUrl = "https://platform.stepfun.com/interface-key"),
        Vendor("hunyuan", "♪ To the twilight ♪", presets = listOf("I'm a twirling bastard"), voice = "tencent",
            separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)),
        Vendor("qianfan", "- I'm a hundred thousand sails", presets = listOf("- I'm a hundred thousand sails"), keyUrl = "https://console.bce.baidu.com/iam/#/iam/apikey/list"),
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
        Vendor("kling", "Clint", video = listOf(KLING), keyUrl = "https://app.klingai.com/global/dev/api-key"),
        Vendor("you", "You.com", search = WebSearchProvider.You, keyUrl = "https://you.com/platform"),
        Vendor("exa", "Exa", search = WebSearchProvider.Exa, keyUrl = "https://dashboard.exa.ai/api-keys"),
        Vendor("jina", "Jina", search = WebSearchProvider.Jina, keyUrl = "https://jina.ai/api-dashboard"),
        Vendor("ollama-cloud", "Ollama Web Search", search = WebSearchProvider.Ollama, keyUrl = "https://ollama.com/settings/keys"),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    fun byVoice(voiceVendorId: String?): Vendor? = all.firstOrNull { it.voice != null && it.voice == voiceVendorId }

    fun bySearch(p: WebSearchProvider?): Vendor? = all.firstOrNull { it.search != null && it.search == p }

    /** Which chat service provider has been added: Recognize the default by address. The custom address (transit, self-built) is not recognized and is null. */
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    /** A service provider that can do [a]. */
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
