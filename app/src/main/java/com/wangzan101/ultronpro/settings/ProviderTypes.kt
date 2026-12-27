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
 * A model access: which service provider it belongs to ([providerId]), model name, capability. Copy the interface type, address, and name from the service provider (used when building the model);
 * The Key exists on the service provider. This is the internal storage layer: users can choose "use the model for which purpose" or add models to groups, and configurations can be freely created; No one uses it, and it deletes it from any group.
 */
data class ProviderConfig(
    val id: String,
    val kind: Kind,
    val baseUrl: String,
    val model: String,
    val capabilities: Capabilities,
    /** The name displayed on the interface. */
    val name: String = "",
    /** ID of the belonging [Provider]; When null, [ProviderStore.save] assigns to the corresponding service provider by interface type, address, and name. */
    val providerId: String = "",
) {
    /**
     * Interface type. [OpenAiResponses] Used when specifying the Responses protocol for a model in the model list, presetting "OpenAI," and selecting it when adding custom service providers;
     * [ChatGpt] is the one that logs in with a ChatGPT account and calls with the package quota: the credential is login (see [ChatGptSession]), not the API key.
     * [Xai] Also uses account login (device code), credentials are login instead of API Key, calling xAI's own Responses interface.
     */
    enum class Kind {
        OpenAiCompat, Anthropic, Gemini, OpenAiResponses, ChatGpt, Xai;

        /**
         * This interface type uses which protocol to send requests. Use it to filter out unsupported models written on the interface, see [com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel]
         * Trial calls. Both accounts logged in (ChatGpt and Xai) use Responses; These two companies do not perform trial calls on that form (already verified at login),
         * So here, the only hope is to write correctly, without affecting who is being filtered.
         */
        val protocol: ModelProtocol
            get() = when (this) {
                OpenAiCompat -> ModelProtocol.ChatCompletions
                Anthropic -> ModelProtocol.Messages
                Gemini -> ModelProtocol.GenerateContent
                OpenAiResponses, ChatGpt, Xai -> ModelProtocol.Responses
            }

        companion object {
            /** The adapter of the interface type used for the protocol specified individually by the model. */
            fun of(protocol: ModelProtocol): Kind = when (protocol) {
                ModelProtocol.ChatCompletions -> OpenAiCompat
                ModelProtocol.Messages -> Anthropic
                ModelProtocol.GenerateContent -> Gemini
                ModelProtocol.Responses -> OpenAiResponses
            }

            /** Optional interface types when adding custom vendors (fill in address and API Key). Responses are listed last, matching the order in the README. */
            val withApiKey: List<Kind> = listOf(OpenAiCompat, Anthropic, Gemini, OpenAiResponses)
        }
    }
}

/**
 * A connected service provider: name, interface type, address; Key is stored separately with encryption.
 * [models] is the most recently listed model (recorded during "Test and Save" or refreshed, stored in the same file as the configuration);
 * Null means no list has been listed; empty list means list has been listed but the service does not provide a list (or none at all).
 * [sessionHeader] is the first name of the request it requests to place the conversation session number (from the default, see [ProviderPreset.sessionHeader]); If you don't want it, it's null.
 * [verifiedModels] was a model name that received a response from a trial call at this company (see [ProviderStore.probe]): service provider that does not provide lists, and the model name is manually filled.
 * If it's not here, I haven't verified it (the old version didn't have it; at that time, providers that didn't provide lists didn't try calling it).
 * [typedModels] is the model name manually filled in by the user or added after trial calls pass (if not in the list or this model cannot be listed): do not lose the refresh list, select the model with the mark "manual fill".
 * [savedUntested] is a company where users skipped testing and saved it directly (see [ProviderStore.connect]): it neither listed the model nor tried calling it,
 * So [models] is an empty list, and [verifiedModels] is empty, but the claim that "this company does not provide lists" does not hold up for it.
 * Afterwards, the model was successfully created once or the model was cleared after passing once (see [ProviderStore.rememberModels], [[ProviderStore.markVerified]).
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
     * How the key is obtained: the identifier obtained by account authorization (currently only [ProviderStore.OPENROUTER_SIGN_IN]) is the identifier of the company, and the user fills in it as null.
     * The service provider details marked show the account login (log out, delete key on the other party's page), not "change key."
     */
    val signIn: String? = null,
    val savedUntested: Boolean = false,
    /** Keep the model name and can be retrieved after switching uses. */
    val contextSettings: Map<String, ModelContextSettings> = emptyMap(),
    /** Can a certain model as mentioned by the user be viewed in the image (by model name): Compare the list and preset initial values to both count, see [ModelOptions.seesImages]. */
    val visionOverrides: Map<String, Boolean> = emptyMap(),
    /** The speed settings for OpenAI direct connection and ChatGPT login are saved by model name. */
    val serviceTiers: Map<String, OpenAiServiceTier> = emptyMap(),
    /** Model names flagged by users as TTS, independent of the conversational purpose and provider model list. */
    val ttsModels: Set<String> = emptySet(),
    /**
     * Notes assigned by users to this account (such as "Work" or "Personal") are only for display, written as "Name (Note)" on the interface (see ModelsCopy.providerName).
     * Don't enter [key], don't enter the ID, and don't participate in finding the same service provider: changing the note won't create a new service provider, and you won't find the Key. Not raising is null; Previous scriptures [cleanNickname].
     */
    val nickname: String? = null,
) {
    val key: String get() = ProviderConnection.keyOf(kind, baseUrl, name)

    companion object {
        /** Remarks can be a maximum of a few characters (counted by code). */
        const val MAX_NICKNAME = 32

        /** Notes are organized uniformly like this: remove control characters and trailing spaces, and truncate to [MAX_NICKNAME] characters; Empty ones are considered null. */
        fun cleanNickname(raw: String?): String? {
            val text = raw?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null } ?: return null
            val n = text.codePointCount(0, text.length)
            return if (n <= MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, MAX_NICKNAME)).trimEnd()
        }

        /** Organize the service provider interface addresses entered by users: remove spaces at the beginning and end and unnecessary slashes at the end, verifying the address as http/https with hostname and excluding query parameters or fragments; Illegally returned null. */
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
     * [model] This company hasn't passed the test yet: this company doesn't have an available list (either not provided, or skipped the test and saved it wasn't listed), the model name was hand-filled and not there
     * [verifiedModels] inside. The names of the models logged into are fixed and do not count. The service provider page "retested" the model in use like this.
     */
    fun untested(model: String): Boolean =
        kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && models?.isEmpty() == true && model !in verifiedModels
}

/** The result of modifying the service provider's interface address in place. */
enum class BaseUrlUpdate { Updated, Unchanged, Invalid, Unsupported, Duplicate, SaveFailed }

/** OkHttp converts timeouts to Int milliseconds, and the seconds must be saved after conversion. */
internal val MODEL_READ_TIMEOUT_SECONDS = 1..(Int.MAX_VALUE / 1_000)

/** The global default read timeout (seconds) for model requests; Use it when a single model is not matched with read timeouts. */
internal const val DEFAULT_MODEL_READ_TIMEOUT_SECONDS = 120

/** The longest backup chain for each purpose. */
internal const val MAX_FALLBACKS = 8

/**
 * Temporary: Before the real machine verifies that "tasks can still be completed after folding," fold the history of all models every 16 rounds (after exceeding keepRecline);
 * After validation, set the item or adjust it according to the model, then delete this constant.
 */
internal const val TEMP_COMPACTION_EVERY_ROUNDS = 16

/** Blank windows retain the selected model configuration, leave blank trigger points to the kernel to calculate, and leave blank read timeouts using the global default (120 seconds). */
data class ModelContextSettings(val windowTokens: Int? = null, val triggerTokens: Int? = null, val readTimeoutSeconds: Int? = null) {
    fun limits(modelWindow: Int): ContextLimits = ContextLimits.of(windowTokens ?: modelWindow, triggerTokens)

    fun validFor(modelWindow: Int): Boolean = (windowTokens == null || windowTokens > 0) &&
        (triggerTokens == null || (triggerTokens > 0 && triggerTokens == limits(modelWindow).trigger)) &&
        (readTimeoutSeconds == null || readTimeoutSeconds in MODEL_READ_TIMEOUT_SECONDS)
}

/** Overlay of the main model in the dialogue: a specific model or a group of models; null means follow the global. */
sealed interface ModelChoice {
    data class Model(val configId: String) : ModelChoice
    data class Group(val groupId: String) : ModelChoice
}

/** What is chosen for one purpose: a specific model, a group of models, using the main model, or not using it (only the diagram can be omitted). */
sealed interface RoleChoice {
    /** Configure using the [configId] model. */
    data class Model(val configId: String) : RoleChoice
    /** Use the [groupId] model group (route by group members and policies). */
    data class Group(val groupId: String) : RoleChoice
    data object SameAsMain : RoleChoice
    data object Off : RoleChoice
}

/**
 * What each of the three uses is chosen is clearly stated by the user, with no default allocation based on ability.
 * [main] is the configuration ID of the master model, [mainGroup] is the ID of the main model group, with at most one non-null ID; If all are null, it means it hasn't been selected yet.
 * Not used by default for visuals, but for lightweight models, the main model is used by default. All roles (Main, Vision, Light) have independent backup chains (Waterfall Chains).
 */
data class RoleChoices(
    val main: String? = null,
    val mainGroup: String? = null,
    val vision: RoleChoice = RoleChoice.Off,
    val light: RoleChoice = RoleChoice.SameAsMain,
    /** The redundancy configuration ID of the main model (Project 3), in the order of succession; Whether to replace the main model when it fails is determined by the Failover's decision table. */
    val mainFallbacks: List<String> = emptyList(),
    /** The redundancy configuration ID of the visual model, in the order of succession. */
    val visionFallbacks: List<String> = emptyList(),
    /** Redundant configuration IDs for lightweight models, in the order of succession. */
    val lightFallbacks: List<String> = emptyList(),
    /** Save by purpose; the same model can be selected in different modes for different uses; "Use the main model" along with its gear. */
    val reasoningEfforts: Map<ModelRole, String> = emptyMap(),
) {
    /** Retrieve the list of redundant configurations for the specified role */
    fun fallbacks(role: ModelRole): List<String> = when (role) {
        ModelRole.Main -> mainFallbacks
        ModelRole.Vision -> visionFallbacks
        ModelRole.Light -> lightFallbacks
    }

    /** Update the redundancy configuration list for the specified role */
    fun withFallbacks(role: ModelRole, list: List<String>): RoleChoices = when (role) {
        ModelRole.Main -> copy(mainFallbacks = list)
        ModelRole.Vision -> copy(visionFallbacks = list)
        ModelRole.Light -> copy(lightFallbacks = list)
    }

    /** Whether the main model is selected or not: either the specific model or the model group counts. */
    val hasMain: Boolean get() = main != null || mainGroup != null

    /** Choice of use; The main model is null when not selected. */
    operator fun get(role: ModelRole): RoleChoice? = when (role) {
        ModelRole.Main -> mainGroup?.let(RoleChoice::Group) ?: main?.let(RoleChoice::Model)
        ModelRole.Vision -> vision
        ModelRole.Light -> light
    }

    /** The configuration ID actually used for this purpose: "Use the main model" to get the main model; Group, Not Used, or the main model is not yet selected, and is null. */
    fun resolveConfig(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Model -> c.configId
        RoleChoice.SameAsMain -> resolveConfig(ModelRole.Main)
        is RoleChoice.Group, RoleChoice.Off, null -> null
    }

    /** Whether the two uses are resolved to the same configuration or the same model group; Neither purpose is the same when not equipped. */
    fun sameModel(first: ModelRole, second: ModelRole): Boolean {
        resolveConfig(first)?.let { return it == resolveConfig(second) }
        val g = resolveGroup(first) ?: return false
        return g == resolveGroup(second)
    }

    /** The group ID actually used for this purpose: "Use the main model" to get the main model; Specific model, not used, or before the main model is selected, it is null. */
    fun resolveGroup(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Group -> c.groupId
        RoleChoice.SameAsMain -> resolveGroup(ModelRole.Main)
        is RoleChoice.Model, RoleChoice.Off, null -> null
    }

    /** Configuration ID with a useful use; The rest of the configuration is unused and will be removed. */
    val referenced: Set<String> get() = ModelRole.entries.mapNotNull(::resolve).toSet() + mainFallbacks + visionFallbacks + lightFallbacks

    /** Compatible with old callers: the configuration ID actually used for this purpose. */
    fun resolve(role: ModelRole): String? = resolveConfig(role)

    /** Change your purpose; This choice is not accepted (the main model can only be a specific model or group; lightweight cannot be omitted) returns null. */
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
     * Selections other than pointing to [validConfigs] / [validGroups] are returned to default: the main model becomes unselected, not used for diagram viewing, lightweight use of the main model.
     * If the group is empty or has no available members, the caller removes it from [validGroups].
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
 * When creating a model client, the additional provided include: [headers] Each request includes (client ID, session ID, see [ClientHeaders]);
 * [maxOutputTokens] Limit reply length (for connection testing and short replies for active capabilities), null is the adapter's default (the upper limit or default value specified in model data, see [com.wangzan101.ultronpro.core.model.OutputLimit]); [reasoningEffort] is the thinking intensity chosen for this purpose;
 * [thinkingTypes] is a model list specifying the way of thinking that the model accepts (see [ListedModel.thinkingTypes]), without saying it is null;
 * [readTimeoutSeconds] is a separate read timeout for this configuration, adjustable for slow local inference (#295), and null to global default (120 seconds).
 * [promptCacheKey] is the session number ([com.wangzan101.ultronpro.core.model.ModelSession.id]]), Chat Completions, and Responses of the conversation to which the request belongs
 * Trigger `prompt_cache_key`, causing requests in the same conversation to fall to the same location and hit the prompt cache; null does not issue.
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

/** "Test and Save" trial call (see [ProviderStore.probe]) result. */
sealed interface ProbeResult {
    /** The model calls the trial tool: Jiaojiantong, and it also calls the tool. */
    data object ToolCalled : ProbeResult
    /** Interface is clear, but the model only responds and doesn't call tools: ULTRON-PRO relies on tools to do the work, so this model can't be the main model. */
    data object NoToolCall : ProbeResult
    /** Request failed; [error] Comes with server-side errors. */
    data class Failed(val error: ModelError) : ProbeResult
}
