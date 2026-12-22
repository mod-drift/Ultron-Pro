package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.agent.ContextLimits
import com.wangzan101.ultronpro.core.model.chatgpt.ChatGptSession
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ClientHeaders
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelEndpoint
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelProtocol
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.OpenAiServiceTier
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A model access: which service provider it belongs to ([providerId]), model name, and capabilities. The interface type, address and name are copied from the service provider (used when building the model);
 * Key exists on the server. This is a layer of storage: the user selects which model to use, or adds the model to the group, and configurations are built on the option; nobody uses it, nor deletes it in any group.
 */
data class ProviderConfig(
    val id: String,
    val kind: Kind,
    val baseUrl: String,
    val model: String,
    val capabilities: Capabilities,
    /** The name displayed on the interface. */
    val name: String = "",
    /** The id of the [Provider] it belongs to; if it is empty, [ProviderStore.save] will assign it to the corresponding service provider according to the interface type, address and name. */
    val providerId: String = "",
) {
    /**
     * Type of interface. [OpenAiResponses] selects it when it writes to a model protocol for a model list, presets "OpenAI", and adds a custom service provider;
     * [ChatGpt] is the one that uses the ChatGPT account to log in and calls with the package quota: the credential is login (see [ChatGptSession]), not the API Key.
     * [Xai] is also account login (equipment code) based on the fact that the login is not API Key, calling xAI's own Responses interface.
     */
    enum class Kind {
        OpenAiCompat, Anthropic, Gemini, OpenAiResponses, ChatGpt, Xai;

        /**
         * Which protocol does this interface type use to send requests? Use it to filter out interfaces that indicate unsupported models, see [com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel]
         * Trial call. Both accounts (ChatGpt,
         * So here I just want to write it correctly, it will not affect who is screened.
         */
        val protocol: ModelProtocol
            get() = when (this) {
                OpenAiCompat -> ModelProtocol.ChatCompletions
                Anthropic -> ModelProtocol.Messages
                Gemini -> ModelProtocol.GenerateContent
                OpenAiResponses, ChatGpt, Xai -> ModelProtocol.Responses
            }

        companion object {
            /** Which interface type adapter is used for the protocol specified individually by the model. */
            fun of(protocol: ModelProtocol): Kind = when (protocol) {
                ModelProtocol.ChatCompletions -> OpenAiCompat
                ModelProtocol.Messages -> Anthropic
                ModelProtocol.GenerateContent -> Gemini
                ModelProtocol.Responses -> OpenAiResponses
            }

            /** Optional interface type when adding a custom service provider (fill in the address and API Key). Responses are listed last, consistent with the order in the README. */
            val withApiKey: List<Kind> = listOf(OpenAiCompat, Anthropic, Gemini, OpenAiResponses)
        }
    }
}

/**
 * A connected service provider: name, interface type, address; Key is separately encrypted and saved.
 * [models] is the last model listed ("test and save" or refresh when recorded and configured in the same file);
 * is null to indicate that it has not been listed, and an empty list indicates that it has been listed but the service does not provide a list (or none).
 * [sessionHeader] is the request header name that requires the conversation session number (from the default, see [ProviderPreset.sessionHeader]); if not, it is null.
 * [verifiedModels] is the model name that has been responded to during this trial call (see [ProviderStore.probe]): the service provider does not provide a list, and the model name is filled in manually.
 * Those that are not here have not been verified (nothing is saved in the old version, and service providers that did not provide a list at that time did not try to call).
 * [typedModels] is the model name (not in the list, or not in the list): refresh the list and select the model time mark "hand-filled" .
 * [savedUntested] is a store where users skip testing and save directly (see [ProviderStore.connect]): the model is neither listed nor called.
 * So [models] is empty, [verifiedModels] is empty, but the "no list provided by this family" claims it is not valid.
 * After successfully listing the model once or passing it once, it will be cleared (see [ProviderStore.rememberModels], [ProviderStore.markVerified]).
 */
data class Provider(
    val id: String,
    val name: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val models: List<ListedModel>? = null,
    val sessionHeader: String? = null,
    val verifiedModels: Set<String> = emptySet(),
    val typedModels: Set<String> = emptySet(),
    /**
     * How the Key comes from: It is obtained through account authorization (currently only [ProviderStore.OPENROUTER_SIGN_IN]) is the mark of that company, and the user fills in null.
     * The specified details of the service provider are the type of account login (exit login, delete Key from the other side page) and not "replace Key".
     */
    val signIn: String? = null,
    val savedUntested: Boolean = false,
    /** Retained by model name and can be retrieved after switching purposes. */
    val contextSettings: Map<String, ModelContextSettings> = emptyMap(),
    /** Whether the user can see pictures of a certain model (by model name): both the ratio list and the preset initial value count, see [ModelOptions.seesImages]. */
    val visionOverrides: Map<String, Boolean> = emptyMap(),
    /** The speed level of OpenAI direct connection and ChatGPT login, saved by model name. */
    val serviceTiers: Map<String, OpenAiServiceTier> = emptyMap(),
    /** The name of the model marked by the user as TTS, independent of the conversation purpose and the provider model list. */
    val ttsModels: Set<String> = emptySet(),
    /**
     * The user's notes to this account (e.g. " Job " " Personal" ) are only used to display them and are written in the interface as "name (Remark) " (see ModelsCopy.providerName).
     * Do not enter [key], do not enter id, and do not participate in finding the same service provider: changing the remark will not create a new service provider, and you will not be able to access the Key. Returns to null; stored with [cleanNickname].
     */
    val nickname: String? = null,
) {
    val key: String get() = ProviderConnection.keyOf(kind, baseUrl, name)

    companion object {
        /** The maximum number of words for remarks (calculated by code). */
        const val MAX_NICKNAME = 32

        /** Remarks are organized as follows: remove control characters and leading and trailing blanks, and cut off to [MAX_NICKNAME] characters; empty characters are not counted (null). */
        fun cleanNickname(raw: String?): String? {
            val text = raw?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null } ?: return null
            val n = text.codePointCount(0, text.length)
            return if (n <= MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, MAX_NICKNAME)).trimEnd()
        }

        /** Organize the service provider interface address filled in by the user: remove leading and trailing blanks and trailing extra slashes, and verify that it is an http/https address with a host name and no query parameters or fragments; if it is illegal, null is returned. */
        fun cleanBaseUrl(raw: String): String? {
            val trimmed = raw.trim().ifEmpty { return null }
            if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
            if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) return null
            val afterScheme = trimmed.substringAfter("://")
            if (afterScheme.isEmpty() || afterScheme.startsWith("/") || afterScheme.startsWith("\\")) return null
            if (trimmed.contains("{account_id}")) return null
            val url = trimmed.toHttpUrlOrNull() ?: return null
            if (url.host.isBlank()) return null
            if (url.query != null || url.fragment != null) return null
            return url.toString().trimEnd('/')
        }
    }

    fun supportsServiceTier(model: String, endpoint: ModelEndpoint? = models?.firstOrNull { it.id == model }?.endpoint): Boolean {
        if (kind != ProviderConfig.Kind.OpenAiResponses && kind != ProviderConfig.Kind.ChatGpt) return false
        if (endpoint != null && endpoint.protocol != ModelProtocol.Responses) return false
        val url = (endpoint?.adapterBaseUrl ?: baseUrl).toHttpUrlOrNull()
        return url?.isHttps == true && url.host == "api.openai.com"
    }

    internal fun requestedServiceTier(model: String, endpoint: ModelEndpoint?): OpenAiServiceTier? =
        serviceTiers[model]?.takeIf { supportsServiceTier(model, endpoint) }

    /**
     * [model] has not passed the test here: There is no available list in this company (it is not provided, or it is not listed when the test is saved), the model name is filled in by hand, and it is not in the list.
     * The models that account numbered are fixed, not counted. The service provider page gives a "retest" to the models that are being used.
     */
    fun untested(model: String): Boolean =
        kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && models?.isEmpty() == true && model !in verifiedModels
}

/** The result of modifying the service provider interface address in place. */
enum class BaseUrlUpdate { Updated, Unchanged, Invalid, Unsupported, Duplicate, SaveFailed }

/** OkHttp converts timeout to Int milliseconds, seconds must still be saved after conversion. */
internal val MODEL_READ_TIMEOUT_SECONDS = 1..(Int.MAX_VALUE / 1_000)

/** The global default read timeout for model requests (seconds); used when a single model does not have a read timeout. */
internal const val DEFAULT_MODEL_READ_TIMEOUT_SECONDS = 120

/** The longest number of backup chains for each purpose. */
internal const val MAX_FALLBACKS = 8

/**
 * Temporary: all models are given a history of every 16 (over and above keepRecent) before the real machine validates "the job can be done after folding";
 * After passing the verification, change it to a setting item or adjust it according to the model, and then delete this constant.
 */
internal const val TEMP_COMPACTION_EVERY_ROUNDS = 16

/** The window left blank will inherit the selected model configuration, the trigger point left blank will be automatically calculated by the core, and the read timeout left blank will use the global default (120 seconds). */
data class ModelContextSettings(val windowTokens: Int? = null, val triggerTokens: Int? = null, val readTimeoutSeconds: Int? = null) {
    fun limits(modelWindow: Int): ContextLimits = ContextLimits.of(windowTokens ?: modelWindow, triggerTokens)

    fun validFor(modelWindow: Int): Boolean = (windowTokens == null || windowTokens > 0) &&
        (triggerTokens == null || (triggerTokens > 0 && triggerTokens == limits(modelWindow).trigger)) &&
        (readTimeoutSeconds == null || readTimeoutSeconds in MODEL_READ_TIMEOUT_SECONDS)
}

/** Override of the main model in the dialog: a specific model or a model group; null means follow the global. */
sealed interface ModelChoice {
    data class Model(val configId: String) : ModelChoice
    data class Group(val groupId: String) : ModelChoice
}

/** What to choose for a purpose: a specific model, a model group, use the main model, or not (you can only use it if you look at the picture). */
sealed interface RoleChoice {
    /** Use [configId] to configure this model. */
    data class Model(val configId: String) : RoleChoice
    /** Use [groupId] for this model group (by group members and policy routing). */
    data class Group(val groupId: String) : RoleChoice
    data object SameAsMain : RoleChoice
    data object Off : RoleChoice
}

/**
 * What to choose for each of the three purposes is clearly stated by the user, and there is no default allocation based on capabilities.
 * [main] is the configuration id of the main model, [mainGroup] is the id of the main model group, at most one is non-empty; both are null, indicating that it has not been selected.
 * It is not used by default for viewing pictures, and the main model is used by default for lightweight. All characters (Main, Vision, Light) have independent backup chains (Waterfall Chain).
 */
data class RoleChoices(
    val main: String? = null,
    val mainGroup: String? = null,
    val vision: RoleChoice = RoleChoice.Off,
    val light: RoleChoice = RoleChoice.SameAsMain,
    /** The backup configuration id of the main model (item 3), in order of takeover; whether to replace the main model when it fails is determined by the Failover decision-making table. */
    val mainFallbacks: List<String> = emptyList(),
    /** The backup configuration id of the visual model, in order of takeover. */
    val visionFallbacks: List<String> = emptyList(),
    /** The backup configuration id of the lightweight model, in order of takeover. */
    val lightFallbacks: List<String> = emptyList(),
    /** The same model is saved by use, with different slots selected for different uses; the " master model " follows with its slot. */
    val reasoningEfforts: Map<ModelRole, String> = emptyMap(),
) {
    /** Get the backup configuration list of the specified role */
    fun fallbacks(role: ModelRole): List<String> = when (role) {
        ModelRole.Main -> mainFallbacks
        ModelRole.Vision -> visionFallbacks
        ModelRole.Light -> lightFallbacks
    }

    /** Update the backup configuration list of the specified role */
    fun withFallbacks(role: ModelRole, list: List<String>): RoleChoices = when (role) {
        ModelRole.Main -> copy(mainFallbacks = list)
        ModelRole.Vision -> copy(visionFallbacks = list)
        ModelRole.Light -> copy(lightFallbacks = list)
    }

    /** Whether the main model is selected: specific models or model groups are counted. */
    val hasMain: Boolean get() = main != null || mainGroup != null

    /** The selection for this purpose; null when the main model is not selected. */
    operator fun get(role: ModelRole): RoleChoice? = when (role) {
        ModelRole.Main -> mainGroup?.let(RoleChoice::Group) ?: main?.let(RoleChoice::Model)
        ModelRole.Vision -> vision
        ModelRole.Light -> light
    }

    /** The configuration used for this use is that of id:, which takes the main model; group, non-use, or main model is null when it is not selected. */
    fun resolveConfig(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Model -> c.configId
        RoleChoice.SameAsMain -> resolveConfig(ModelRole.Main)
        is RoleChoice.Group, RoleChoice.Off, null -> null
    }

    /** Whether the two purposes resolve to the same configuration or the same model group; if either purpose is not configured, they are not considered the same. */
    fun sameModel(first: ModelRole, second: ModelRole): Boolean {
        resolveConfig(first)?.let { return it == resolveConfig(second) }
        val g = resolveGroup(first) ?: return false
        return g == resolveGroup(second)
    }

    /** The group id: "Main Model" for this use takes the dominant model; the specific model, not used, or the master model is null if it is not selected. */
    fun resolveGroup(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Group -> c.groupId
        RoleChoice.SameAsMain -> resolveGroup(ModelRole.Main)
        is RoleChoice.Model, RoleChoice.Off, null -> null
    }

    /** Configuration IDs that are in use for a purpose; other configurations are not used and will be deleted. */
    val referenced: Set<String> get() = ModelRole.entries.mapNotNull(::resolve).toSet() + mainFallbacks + visionFallbacks + lightFallbacks

    /** Compatible with old callers: the actual configuration id used for this purpose. */
    fun resolve(role: ModelRole): String? = resolveConfig(role)

    /** Change a purpose; this purpose does not accept selections (the main model can only be a specific model or group, lightweight cannot be used) and returns null. */
    fun with(role: ModelRole, choice: RoleChoice): RoleChoices? = (when (role) {
        ModelRole.Main -> when (choice) {
            is RoleChoice.Model -> copy(main = choice.configId, mainGroup = null)
            is RoleChoice.Group -> copy(main = null, mainGroup = choice.groupId)
            RoleChoice.SameAsMain, RoleChoice.Off -> null
        }
        ModelRole.Vision -> copy(vision = choice)
        ModelRole.Light -> if (choice == RoleChoice.Off) null else copy(light = choice)
    })?.let { next ->
        if (get(role) == choice) next else next.copy(reasoningEfforts = reasoningEfforts - role)
    }

    fun reasoningEffort(role: ModelRole): String? = when (get(role)) {
        is RoleChoice.Model, is RoleChoice.Group -> reasoningEfforts[role]
        RoleChoice.SameAsMain -> reasoningEfforts[ModelRole.Main]
        else -> null
    }

    /**
     * Selections other than [validConfigs] / [validGroups] return to the default: the main model becomes unselected, and is not used for viewing pictures. Use the main model lightly.
     * When the group is empty or there are no available members in the group, the caller removes it from [validGroups].
     */
    fun keepOnly(validConfigs: Set<String>, validGroups: Set<String> = emptySet()): RoleChoices {
        fun RoleChoice.gone() = when (this) {
            is RoleChoice.Model -> configId !in validConfigs
            is RoleChoice.Group -> groupId !in validGroups
            else -> false
        }
        val mainModel = main?.takeIf { it in validConfigs }
        val mainGroupId = mainGroup?.takeIf { it in validGroups }
        return RoleChoices(
            main = mainModel,
            mainGroup = if (mainModel == null) mainGroupId else null,
            vision = if (vision.gone()) RoleChoice.Off else vision,
            light = if (light.gone()) RoleChoice.SameAsMain else light,
            mainFallbacks = mainFallbacks.filter { it in validConfigs },
            visionFallbacks = visionFallbacks.filter { it in validConfigs },
            lightFallbacks = lightFallbacks.filter { it in validConfigs },
            reasoningEfforts = reasoningEfforts.filterKeys { role ->
                when (val c = get(role)) {
                    is RoleChoice.Model -> c.configId in validConfigs
                    is RoleChoice.Group -> c.groupId in validGroups
                    else -> false
                }
            },
        )
    }
}

/**
 * Additional information provided when building a model client: [headers] Each request carries (client ID, session number, see [ClientHeaders]);
 * [maxOutputTokens] limits the reply length (for connection testing, short replies of active capabilities), null is the adapter default (the upper limit or default value specified in the model data, see [com.wangzan101.ultronpro.core.model.OutputLimit]); [reasoningEffort] is the thinking intensity selected for this purpose;
 * [thinkingTypes] is a model list indicating the thinking methods accepted by this model (see [ListedModel.thinkingTypes]), if not null;
 * [readTimeoutSeconds] is a separate read timeout for this configuration. Slow local inference (#295) can be adjusted to a larger value. If null, use the global default (120 seconds).
 * [promptCacheKey] is the session number of the conversation to which this request belongs ([com.wangzan101.ultronpro.core.model.ModelSession.id]), Chat Completions and Responses
 * When `prompt_cache_key` occurs, requests for the same conversation will fall into the same place and hit the prompt word cache; null will not be sent.
 */
data class ClientSetup(
    val headers: Map<String, String> = emptyMap(),
    val maxOutputTokens: Int? = null,
    val reasoningEffort: String? = null,
    val thinkingTypes: List<String>? = null,
    val readTimeoutSeconds: Int? = null,
    val serviceTier: OpenAiServiceTier? = null,
    val promptCacheKey: String? = null,
)

/** Test and Save the results of the test call (see [ProviderStore.probe]). */
sealed interface ProbeResult {
    /** The model calls the trial tool: if the interface is passed, the tool will also be called. */
    data object ToolCalled : ProbeResult
    /** The interface is working, but the model only responded and did not call the tool: ULTRON-PRO relies on tools to work, and this model cannot be used as the main model. */
    data object NoToolCall : ProbeResult
    /** The request failed; [error] carries the error report from the server. */
    data class Failed(val error: ModelError) : ProbeResult
}
