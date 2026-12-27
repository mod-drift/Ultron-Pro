package com.wangzan101.ultronpro.settings

import android.content.Context
import com.wangzan101.ultronpro.core.agent.GroupWeights
import com.wangzan101.ultronpro.core.agent.ModelHealthRegistry
import com.wangzan101.ultronpro.core.agent.StickyTable
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptAuth
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptTokens
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.ClientHeaders
import com.wangzan101.ultronpro.core.model.ModelCatalog
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelListResult
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.net.NetProxy
import com.wangzan101.ultronpro.core.model.oauth.AccountTokens
import com.wangzan101.ultronpro.core.model.oauth.OpenRouterAuth
import com.wangzan101.ultronpro.core.model.oauth.XaiAuth
import com.wangzan101.ultronpro.core.model.usage.ProactiveBudget
import com.wangzan101.ultronpro.core.model.usage.UsageSink
import com.wangzan101.ultronpro.core.model.usage.metered
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient

/**
 * Access and usage selection for service providers and model configurations. Configure the save as a JSON file, and after the API Key is encrypted with [KeyCipher], save it as a separate file, one copy per service provider.
 *
 * User management at three layers: which service providers are connected, which models or model groups are used for each purpose ([[RoleChoices]), and which models are within the model groups.
 * Model configuration ([ProviderConfig]) is an internal layer: when selecting a model or using it in a group, it is created on the spot; if it has no purpose or group, it is deleted
 * (See [prune]; Key stored by the service provider, delete configuration without changing Key). When selecting a specific model, mark the corresponding capability as true (see [choose]).
 *
 * Older version files: only model configuration, Key saved by configuration ID, import to service provider by [ProviderConnection.keyOf],
 * Key: Take any item from that group, and clear the keys originally saved by the configuration id (see [migrate]); The purpose is only recorded for explicitly specified purposes,
 * When reading, the actual allocation that is effective at that time is clearly stated at once (see [migrateRoles]). Once migrated, do not move it; repeating it has no side effects.
 *
 * The model called only leaves from [modelFor], and before leaving, all are covered with metrics (see [metered]), and each call records [usage]:
 * No matter who calls or how many times you call it, you don't need to keep your own accounts.
 */
class ProviderStore(
    dir: File,
    internal val cipher: KeyCipher,
    internal val usage: UsageSink = UsageSink { _, _ -> },
    internal val newId: () -> String = { UUID.randomUUID().toString() },
    /** User-Agent sent to the model service; App gives 'ULTRON-PRO/<Version>'. */
    internal val userAgent: String = "ULTRON-PRO",
    /** Column model: interface type, address, key, and the header each request has. */
    internal val modelLister: suspend (ProviderConfig.Kind, String, String?, Map<String, String>) -> ModelListResult = ::listAvailable,
    /** Authorization services for "logging in with ChatGPT" (token replacement, refresh, logout). */
    val chatGptAuth: ChatGptAuth = defaultChatGptAuth,
    /** xAI subscription login (device code, refresh). */
    val xaiAuth: XaiAuth = defaultXaiAuth,
    /** OpenRouter account authorization (change key). */
    val openRouterAuth: OpenRouterAuth = defaultOpenRouterAuth,
    /** Proactive capability: Tokens reported today (total across service providers), its daily budget, and the number of requests sent today; Read in real time before each request. */
    internal val proactiveUsage: () -> Long = { 0L },
    internal val proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
    internal val proactiveCalls: () -> Long = { 0L },
    /** External references to configurations that still exist outside roles and groups; The combination root only provides an ID set, preventing the setup layer from relying on chat or interface. */
    internal val externalConfigReferences: () -> Set<String> = { emptySet() },
    /**
     * Build callable models: configuration, Key, interfaces specifically specified for this model in the service provider list (if not null, based on the configured interface type and address), request headers, etc.
     * When null, use the built-in adapter (replace it with a fake one in testing).
     */
    modelFactory: ((ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel)? = null,
) {
    internal val modelFactory: (ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel = modelFactory ?: ::buildModel
    /** Each ChatGPT service provider has one copy: at the same time, only one is exchanging tokens. */
    internal val chatGptTokens = mutableMapOf<String, ChatGptTokens>()
    /** Each subscription account has one token, and just like ChatGPT, there is only one token being exchanged at a given time. */
    internal val accountTokens = mutableMapOf<String, AccountTokens>()
    internal val configFile = File(dir, CONFIG_FILE)
    internal val keyFile = File(dir, KEY_FILE)
    internal val chatGptHostFile = File(dir, CHATGPT_HOST_FILE)
    internal val json = Json { ignoreUnknownKeys = true }

    internal val _providers = MutableStateFlow<List<Provider>>(emptyList())
    /** Connected service providers, in order of connection. */
    val providers: StateFlow<List<Provider>> = _providers.asStateFlow()

    // When changing Keys, the service provider list may not change, and the credit page uses version numbers as the old result.
    internal val _providerKeyRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    internal val providerKeyRevisions = _providerKeyRevisions.asStateFlow()

    internal val _configs = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val configs: StateFlow<List<ProviderConfig>> = _configs.asStateFlow()

    internal val _roles = MutableStateFlow(RoleChoices())
    /** What are the three uses selected? The pointed configurations are all in [configs]. */
    val roles: StateFlow<RoleChoices> = _roles.asStateFlow()

    internal val _groups = MutableStateFlow<List<ModelGroup>>(emptyList())
    /** Model groups, in the order created/saved. */
    val groups: StateFlow<List<ModelGroup>> = _groups.asStateFlow()

    /** Group members' health status, shared within the process: the same model from the same provider only needs to be cooled once. */
    internal val health = ModelHealthRegistry()
    /** Fixed members within the same conversation; Restart and clear the sky. */
    internal val sticky = StickyTable()
    /** The cumulative value of weighted polling is shared by group; Carried over when each task creates a new pool. */
    internal val weights = GroupWeights()

    /** Service provider ID → encrypted Key. */
    internal var keys: Map<String, String> = emptyMap()

    init {
        dir.mkdirs()
        load()
    }

    fun list(): List<ProviderConfig> = _configs.value

    fun provider(id: String): Provider? = _providers.value.firstOrNull { it.id == id }

    internal fun ProviderConfig.canUseForChat(): Boolean = model.isNotBlank()

    internal sealed interface GroundingTarget {
        val providerName: String

        class Gemini(
            override val providerName: String,
            val baseUrl: String,
            val apiKey: String,
            val model: String,
            val sessionHeader: String?,
            /** Which service provider does this key come from? Search and ground rotate according to its key pool. */
            val providerId: String,
        ) : GroundingTarget

        class Unsupported(override val providerName: String) : GroundingTarget
    }

    internal fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    internal fun JsonObject.positiveInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    /** Give the application in the process. */
    interface Owner {
        val providers: ProviderStore
    }

    /**
     * Save the model usage selected by the user.
     */
    @Synchronized
    fun use(role: ModelRole, providerId: String, model: String, caps: Capabilities): Boolean {
        val p = provider(providerId) ?: return false
        val name = model.trim()
        if (name.isEmpty()) return false
        val existing = _configs.value.firstOrNull { it.providerId == p.id && it.model == name }
        val config = existing ?: ProviderConfig(newId(), p.kind, p.baseUrl, name, caps, p.name, p.id)
        val selected = if (role == ModelRole.Main) config.copy(capabilities = config.capabilities.copy(toolCalls = true)) else config
        var roles = _roles.value.with(role, RoleChoice.Model(config.id)) ?: return false
        roles.main?.let { roles = roles.copy(mainFallbacks = roles.mainFallbacks - it) }
        val configs = if (existing == null) _configs.value + selected else _configs.value.map {
            if (it.id == existing.id) selected else it
        }
        // Delete configurations without purpose, group, or dialog references (same as [prune])
        val used = roles.referenced + _groups.value.flatMap { g -> g.members.map { it.configId } } + externalConfigReferences()
        return saveRoleSelection(_providers.value, configs.filter { it.id in used }, roles)
    }

    companion object {
        internal const val CONFIG_FILE = "providers.json"
        internal const val KEY_FILE = "provider-keys.json"
        internal const val CHATGPT_HOST_FILE = "chatgpt-host.json"

        /** The old context default values used by various presets; After changing the default preset, the configuration storing this value is followed by [repairStaleContextDefaults]. */
        internal const val LEGACY_DEFAULT_CONTEXT_TOKENS = 64_000

        /** `uses` for each purpose `use`]: specific model (also marked [`config`), model group (also marked [`group`), use the main model, and do not use it. The old version of the file only contains `roles`. */
        internal const val USE_MODEL = "model"
        internal const val USE_GROUP = "group"
        internal const val USE_MAIN = "main"
        internal const val USE_NONE = "none"

        // Even the service provider's clients are built via NetProxy: Go to Settings › Network Proxy, and connect directly to local and LAN addresses (local model).
        internal val http by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(DEFAULT_MODEL_READ_TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)) }

        /** Connection pool shared with the dialogue model; Other requests from the same provider (such as voice transcription) also use it. */
        val modelHttp: OkHttpClient get() = http

        /** For model and account login token exchange: read timeout is shorter, also using a network proxy. */
        internal val shortHttp by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS)) }

        internal val catalog by lazy { ModelCatalog(shortHttp) }

        internal val defaultChatGptAuth by lazy { ChatGptAuth(shortHttp) }
        internal val defaultOpenRouterAuth by lazy { OpenRouterAuth(shortHttp) }
        internal val defaultXaiAuth by lazy { XaiAuth(shortHttp) }

        /** The name of the ChatGPT service provider (brand name, not changing with interface language). */
        const val CHATGPT_NAME = "ChatGPT"
        /** The name of the service provider logging in with the xAI account (brand name, not changing with interface language). The "xAI" preset for filling in the key is not the same company. */
        const val XAI_NAME = "xAI / Grok"
        /** Service providers authorized with OpenRouter accounts: the name matches the default, [Provider.signIn] is marked as this. */
        const val OPENROUTER_NAME = "OpenRouter"
        const val OPENROUTER_SIGN_IN = "openrouter"
        /** How is this login referred to in the error description? */
        internal const val XAI_ACCOUNT = "xAI"

        /**
         * Trial calls: temporarily configured IDs, system prompts, that sentence, trial tools, and reply limits.
         * The upper limit is reserved for one tool call, along with the model's thinking that must be considered first (Messages and generateContent also count the thinking as part of the upper limit).
         */
        internal const val PROBE_ID = "probe"
        internal const val PROBE_SYSTEM = "This is a connection test. Call the get_time tool now. Do not answer with text."
        internal const val PROBE_TEXT = "What time is it? Use the get_time tool."
        internal val PROBE_TOOL = ToolSpec("get_time", "Returns the current time.", """{"type":"object","properties":{}}""")
        internal const val PROBE_MAX_TOKENS = 1024

        /**
         * Lists the model's interfaces: OpenAI compatible, Responses, ChatGPT, and xAI are all `GET {base}/models`(Bearer; The subscription login [apiKey] is the access token).
         * [headers] Each request is accompanied by [[ClientHeaders]).
         */
        suspend fun listAvailable(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult =
            when (kind) {
                ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    catalog.openAiCompat(baseUrl, apiKey, headers)
                ProviderConfig.Kind.Anthropic -> catalog.anthropic(baseUrl, apiKey.orEmpty(), headers)
                ProviderConfig.Kind.Gemini -> catalog.gemini(baseUrl, apiKey.orEmpty(), headers)
            }

        /**
         * Which adapter is used to call this model and which Base URL is assigned to it. Use it to build models ([buildModel]) and assign thinking levels ([[ReasoningOptions]).
         * Subscription login (xAI) always uses this provider's interface, not using other protocols listed in the model list, so as not to transfer the subscription to another interface.
         */
        internal fun adapterFor(cfg: ProviderConfig, endpoint: ModelEndpoint?): Pair<ProviderConfig.Kind, String> =
            if (endpoint == null || cfg.kind == ProviderConfig.Kind.Xai) cfg.kind to cfg.baseUrl
            else ProviderConfig.Kind.of(endpoint.protocol) to endpoint.adapterBaseUrl

        /** The product version (app creation): configured under files/settings, Key encrypted with the Android keystore, and the usage is recorded as [usage]. */
        fun create(
            context: Context, usage: UsageSink, userAgent: String,
            proactiveUsage: () -> Long = { 0L }, proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
            proactiveCalls: () -> Long = { 0L }, externalConfigReferences: () -> Set<String> = { emptySet() },
        ): ProviderStore =
            ProviderStore(File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(), usage,
                userAgent = userAgent, proactiveUsage = proactiveUsage, proactiveLimit = proactiveLimit,
                proactiveCalls = proactiveCalls, externalConfigReferences = externalConfigReferences)

        /** The shared copy within the app (provided by [[[0]]). */
        fun get(context: Context): ProviderStore = (context.applicationContext as? Owner)?.providers
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ProviderStore.Owner to give the model settings")
    }
}
