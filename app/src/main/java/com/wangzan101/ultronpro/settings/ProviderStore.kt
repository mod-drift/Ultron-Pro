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
 * Access and usage selection of service providers and model configurations. The configuration is saved as a JSON file, and the API Key is encrypted by [KeyCipher] and then saved in another file, one copy for each service provider.
 *
 * Three layers of user management: which service providers are connected, which model or model group is used for each purpose ([RoleChoices]), and which models are in the model group.
 * Model configuration ([ProviderConfig]) is an internal layer: it is created on the spot when you select a model or use it in a group. It will be deleted if it has no purpose or group and is used again.
 * (See [prune]; Key is stored according to the service provider, deleting the configuration does not change the Key). When selecting a specific model, mark the corresponding ability flag as true (see [choose]).
 *
 *Old version of the file: only the model configuration and Key are saved according to the configuration id. When reading in, press [ProviderConnection.keyOf] to classify it as a service provider.
 * Key is taken from any item in the group, and the original Key stored according to the configuration id is cleared (see [migrate]); only the explicitly specified uses are recorded.
 * When reading in, write down the assignments that are actually in effect at that time (see [migrateRoles]). The migrated data will not be moved again, and repeated execution will have no side effects.
 *
 * The model to be called only goes out from [modelFor]. It is metered before going out (see [metered]). Every call is recorded in [usage]:
 * No need to keep separate accounts for who calls or how many times it is called.
 */
class ProviderStore(
    dir: File,
    internal val cipher: KeyCipher,
    internal val usage: UsageSink = UsageSink { _, _ -> },
    internal val newId: () -> String = { UUID.randomUUID().toString() },
    /** Sending model services User-Agent;App Here. `UltronPro/<Version>`。 */
    internal val userAgent: String = "ULTRON-PRO",
    /** Column model: interface type, address, Key, header carried by each request. */
    internal val modelLister: suspend (ProviderConfig.Kind, String, String?, Map<String, String>) -> ModelListResult = ::listAvailable,
    /** The authorized service for "entry with ChatGPT" (replaces, refreshs, cancels). */
    val chatGptAuth: ChatGptAuth = defaultChatGptAuth,
    /** xAI subscription login (device code, refresh). */
    val xaiAuth: XaiAuth = defaultXaiAuth,
    /** OpenRouter account authorization (change Key). */
    val openRouterAuth: OpenRouterAuth = defaultOpenRouterAuth,
    /** Tokens reported by active capabilities today (total of all service providers), its daily budget, and the number of requests issued today; read in real time before each request. */
    internal val proactiveUsage: () -> Long = { 0L },
    internal val proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
    internal val proactiveCalls: () -> Long = { 0L },
    /** Still have external references to configuration outside of roles and groups; the composite root only provides the id set, not letting the settings layer depend on chat or interface. */
    internal val externalConfigReferences: () -> Set<String> = { emptySet() },
    /**
     * Create a callable model: configuration, Key, interface specified separately for this model in the service provider list (if not null, according to the configured interface type and address), request header, etc.
     * When null, use the built-in adapter (replace it with false in testing).
     */
    modelFactory: ((ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel)? = null,
) {
    internal val modelFactory: (ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel = modelFactory ?: ::buildModel
    /** One copy for each ChatGPT service provider: only one is exchanging tokens at the same time. */
    internal val chatGptTokens = mutableMapOf<String, ChatGptTokens>()
    /** One copy for each subscription account, just like ChatGPT, only one is changing tokens at the same time. */
    internal val accountTokens = mutableMapOf<String, AccountTokens>()
    internal val configFile = File(dir, CONFIG_FILE)
    internal val keyFile = File(dir, KEY_FILE)
    internal val chatGptHostFile = File(dir, CHATGPT_HOST_FILE)
    internal val json = Json { ignoreUnknownKeys = true }

    internal val _providers = MutableStateFlow<List<Provider>>(emptyList())
    /** Connected service providers, in order of connection. */
    val providers: StateFlow<List<Provider>> = _providers.asStateFlow()

    // The list of service providers may remain unchanged when you switch to Key, with the page with the version number as the end result.
    internal val _providerKeyRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    internal val providerKeyRevisions = _providerKeyRevisions.asStateFlow()

    internal val _configs = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val configs: StateFlow<List<ProviderConfig>> = _configs.asStateFlow()

    internal val _roles = MutableStateFlow(RoleChoices())
    /** What to choose for each of the three purposes; the pointed configurations are all in [configs]. */
    val roles: StateFlow<RoleChoices> = _roles.asStateFlow()

    internal val _groups = MutableStateFlow<List<ModelGroup>>(emptyList())
    /** Model groups, in order of creation/save. */
    val groups: StateFlow<List<ModelGroup>> = _groups.asStateFlow()

    /** Group member health status, shared within the process: cooling the same model of the same service provider once is enough. */
    internal val health = ModelHealthRegistry()
    /** Fixed members of the same conversation, within the process; cleared after restart. */
    internal val sticky = StickyTable()
    /** The cumulative value of weighted polling, shared by group; will be used when each task creates a new pool. */
    internal val weights = GroupWeights()

    /** Service provider id → encrypted Key. */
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
            /** Which service provider does this key come from: The search ground is rotated according to its key pool. */
            val providerId: String,
        ) : GroundingTarget

        class Unsupported(override val providerName: String) : GroundingTarget
    }

    internal fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    internal fun JsonObject.positiveInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    /** Gives the Application in the process. */
    interface Owner {
        val providers: ProviderStore
    }

    /**
     * Save user-selected model usage.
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
        // Configuration deleted without use, group or dialogue reference (same as [prune])
        val used = roles.referenced + _groups.value.flatMap { g -> g.members.map { it.configId } } + externalConfigReferences()
        return saveRoleSelection(_providers.value, configs.filter { it.id in used }, roles)
    }

    companion object {
        internal const val CONFIG_FILE = "providers.json"
        internal const val KEY_FILE = "provider-keys.json"
        internal const val CHATGPT_HOST_FILE = "chatgpt-host.json"

        /** The old context default value used by each default; after the default is changed, the configuration that saves this value will be followed by [repairStaleContextDefaults]. */
        internal const val LEGACY_DEFAULT_CONTEXT_TOKENS = 64_000

        /** `use` for each purpose in `uses`: specific model (also noted as `config`), model group (also noted as `group`), using the main model, and not using. Older versions of the file only have `roles`. */
        internal const val USE_MODEL = "model"
        internal const val USE_GROUP = "group"
        internal const val USE_MAIN = "main"
        internal const val USE_NONE = "none"

        // Even the service provider's client is built through NetProxy: Walking Settings › Network Agent, Direct Company, Local Area Network Address (local model)
        internal val http by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(DEFAULT_MODEL_READ_TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)) }

        /** A connection pool shared with the conversation model; other requests from the same service provider (such as speech transcription) also use it. */
        val modelHttp: OkHttpClient get() = http

        /** Used for column model, account login and token exchange: the read timeout is shorter, and the network proxy is also used. */
        internal val shortHttp by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS)) }

        internal val catalog by lazy { ModelCatalog(shortHttp) }

        internal val defaultChatGptAuth by lazy { ChatGptAuth(shortHttp) }
        internal val defaultOpenRouterAuth by lazy { OpenRouterAuth(shortHttp) }
        internal val defaultXaiAuth by lazy { XaiAuth(shortHttp) }

        /** The name of the ChatGPT service provider (brand name, does not change with the interface language). */
        const val CHATGPT_NAME = "ChatGPT"
        /** The name of the service provider (brand name, not changed by interface language) that logs in with the xAI account. The "xAI" preset for Key is not the same. */
        const val XAI_NAME = "xAI / Grok"
        /** Service provider authorized with OpenRouter account: The name is the same as the default, [Provider.signIn] is marked as this. */
        const val OPENROUTER_NAME = "OpenRouter"
        const val OPENROUTER_SIGN_IN = "openrouter"
        /** What's the name of this house in the error note? */
        internal const val XAI_ACCOUNT = "xAI"

        /**
         * Trial call: temporarily configured id, system prompt, sentence, trial tool, upper limit of reply.
         * The upper limit is left enough for one tool call, together with the thinking of the model that must be thought about first (Messages, generateContent and thinking are also included in the upper limit).
         */
        internal const val PROBE_ID = "probe"
        internal const val PROBE_SYSTEM = "This is a connection test. Call the get_time tool now. Do not answer with text."
        internal const val PROBE_TEXT = "What time is it? Use the get_time tool."
        internal val PROBE_TOOL = ToolSpec("get_time", "Returns the current time.", """{"type":"object","properties":{}}""")
        internal const val PROBE_MAX_TOKENS = 1024

        /**
         * Column model interface: OpenAI compatible, Responses, ChatGPT and xAI are all `GET {base}/models` (Bearer; [apiKey] for subscription login is the access token).
         * [headers] carried with every request (see [ClientHeaders]).
         */
        suspend fun listAvailable(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult =
            when (kind) {
                ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    catalog.openAiCompat(baseUrl, apiKey, headers)
                ProviderConfig.Kind.Anthropic -> catalog.anthropic(baseUrl, apiKey.orEmpty(), headers)
                ProviderConfig.Kind.Gemini -> catalog.gemini(baseUrl, apiKey.orEmpty(), headers)
            }

        /**
         * Which adapter to use to call this model and what Base URL to give it. Click it both to build the model ([buildModel]) and to set the thinking gear ([ReasoningOptions]).
         * Subscription login (xAI) always uses this interface, and does not follow other protocols written in the model list, so as not to transfer the subscription to another interface.
         */
        internal fun adapterFor(cfg: ProviderConfig, endpoint: ModelEndpoint?): Pair<ProviderConfig.Kind, String> =
            if (endpoint == null || cfg.kind == ProviderConfig.Kind.Xai) cfg.kind to cfg.baseUrl
            else ProviderConfig.Kind.of(endpoint.protocol) to endpoint.adapterBaseUrl

        /** The one in the product (App built): configured under files/settings, the Key is encrypted with the Android keystore, and the usage is recorded in [usage]. */
        fun create(
            context: Context, usage: UsageSink, userAgent: String,
            proactiveUsage: () -> Long = { 0L }, proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
            proactiveCalls: () -> Long = { 0L }, externalConfigReferences: () -> Set<String> = { emptySet() },
        ): ProviderStore =
            ProviderStore(File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(), usage,
                userAgent = userAgent, proactiveUsage = proactiveUsage, proactiveLimit = proactiveLimit,
                proactiveCalls = proactiveCalls, externalConfigReferences = externalConfigReferences)

        /** The share shared within the App (given by [Owner]). */
        fun get(context: Context): ProviderStore = (context.applicationContext as? Owner)?.providers
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ProviderStore.Owner to give the model settings")
    }
}
