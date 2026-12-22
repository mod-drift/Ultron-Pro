package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.chatgpt.signInWithChatGpt
import com.wangzan101.ultronpro.core.model.ApiKeyText
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.net.LocalHosts
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ModelOption
import com.wangzan101.ultronpro.settings.ModelOptions
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderConnection
import com.wangzan101.ultronpro.settings.ProviderPreset
import com.wangzan101.ultronpro.settings.ProviderPresets
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.RoleChoice
import com.wangzan101.ultronpro.settings.RoleChoices
import com.wangzan101.ultronpro.settings.SignInTarget
import com.wangzan101.ultronpro.settings.configFor
import com.wangzan101.ultronpro.settings.markVerified
import com.wangzan101.ultronpro.settings.openRouterAccount
import com.wangzan101.ultronpro.settings.rememberModels
import com.wangzan101.ultronpro.settings.withEffectiveVision
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.SystemCapability
import com.wangzan101.ultronpro.voice.model.VoiceCatalogSnapshot

/** The progress of the column model ( "test and save" or refresh a service provider). */
sealed interface ListState {
    data object Idle : ListState
    data object Running : ListState
    data class Failed(val message: String) : ListState
}

/** Account logged in with ChatGPT: [email] comes from the verified ID token (may be empty); [signedIn] is false after logging out. */
data class ChatGptAccount(val email: String, val signedIn: Boolean)

/**
 * In addition to ChatGPT, there are several companies that use accounts to log in: xAI / Grok uses device code (check the short code in the browser), and OpenRouter uses official PKCE authorization (local callback to change the key).
 * There is another set of logins for ChatGPT (see [ModelSetupViewModel.signInWithChatGpt]), which is side by side with them on the interface.
 */
enum class AccountProvider(val target: SignInTarget) {
    Xai(SignInTarget.Xai), OpenRouter(SignInTarget.OpenRouter);

    companion object {
        fun of(target: SignInTarget): AccountProvider? = entries.firstOrNull { it.target == target }
    }
}

/** The account used to log in to an account. [label] is the account name that people can see (email, etc., it may be empty); after logging out, [signedIn] is false. This is null if there is no such provider. */
data class SubscriptionAccount(val label: String, val signedIn: Boolean)

/**
 * Account login in progress or just failed. [provider] is null when not logged in or failed.
 * When logging in with device code, [userCode] is the short code shown to the user, [openUrl] is the verification page that has been checked against the host, and [expiresAtMs] is the time when the short code expires.
 */
data class AccountSignInUi(
    val provider: AccountProvider? = null,
    val running: Boolean = false,
    val userCode: String = "",
    val openUrl: String = "",
    val expiresAtMs: Long = 0,
    val failure: String? = null,
)

/**
 * System capabilities required to log in with an account: open the authorization page in the browser, return to ULTRON-PRO after logging in, and the web page displayed in the browser after the local callback is received.
 * The interface is given (Context is required); if it is not given in the test, you will not be able to log in.
 */
interface SignInBrowser {
    fun open(url: String)
    fun returnToApp()
    /** The web page returned to the browser after the callback is processed: [failure] is null if the login is successful, otherwise it is the reason for failure (the same sentence as on the interface). */
    fun page(failure: String?): String
}

/** Verify the service provider interface address: a prompt will be returned when it is empty, the protocol is not http/https, the Cloudflare account is not filled in, or the format is illegal. */
internal fun baseUrlProblem(raw: String): String? {
    val trimmed = raw.trim()
    return when {
        trimmed.isEmpty() -> tr(R.string.model_need_url)
        !trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true) ->
            tr(R.string.model_url_scheme)
        trimmed.contains("{account_id}") -> tr(R.string.model_url_account_id)
        Provider.cleanBaseUrl(trimmed) == null -> tr(R.string.provider_url_invalid)
        else -> null
    }
}

/**
 * Add a service provider form. [noList] does not include a model for the last test at the time of the test. It can be filled in to continue configuration of [model].
 * When [manual] is true, manual model names are also displayed. [name] is the name of the customized service provider (only required for customization, optional, see [providerName]).
 */
data class AddForm(
    val preset: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val apiKey: String,
    /**
     * Tips for the latest Key change: the zero width has been removed, or there are still characters that cannot fit into the request header (including newlines).
     * [ApiKeyText.Notice.IllegalCharacters] cannot be tested or saved.
     */
    val keyNotice: ApiKeyText.Notice = ApiKeyText.Notice.None,
    val test: ListState = ListState.Idle,
    val model: String = "",
    val noList: Boolean = false,
    val name: String = "",
    val manual: Boolean = false,
    val nickname: String = "",
    /** The name of the person is "Customs": or the preset, which is filled out by itself (transit, agent). */
    val customUrl: Boolean = false,
    /** Which step of the test is going on (fill in the Key page and write it out step by step); it is null when not testing. */
    val progress: TestProgress? = null,
) {
    /** Show the "model name" column: no model is listed or the user has to fill it in. */
    val showModel: Boolean get() = noList || manual

    /** The filled in model name; it does not count when that column is not displayed. */
    val typedModel: String get() = if (showModel) model.trim() else ""

    val isCloudflare: Boolean get() = preset == "Cloudflare Workers AI"

    val accountId: String
        get() = if (baseUrl.contains("/accounts/") && !baseUrl.contains("{account_id}")) {
            baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        } else ""

    val isCustom: Boolean get() = preset == ProviderPresets.custom.label

    /** Service running on the user ' s own machine (see [ProviderPreset.selfHosted]): The address prefills the default port of the machine and it is possible to change it to that machine. */
    val isSelfHosted: Boolean get() = presetFor(preset).selfHosted

    /** The address needs to be filled in or changed by the user: customized, a service run by oneself, or a preset address containing parameters. Cloudflare displays the Account ID input separately. */
    val urlEditable: Boolean get() = (customUrl || isCustom || isSelfHosted || presetFor(preset).urlEditable) && !isCloudflare

    val urlProblem: String?
        get() = baseUrlProblem(baseUrl)

    /** Plain text http is not an address of this machine or LAN: a reminder, don’t block it (see [LocalHosts]). */
    val unencryptedWarning: String?
        get() = if (urlProblem == null && LocalHosts.unencryptedRemote(baseUrl)) tr(R.string.model_url_unencrypted) else null

    /** You don’t need to fill in the Key for services you run and custom OpenAI compatible interfaces (mostly local services), but the rest are required. */
    val keyRequired: Boolean get() = !isSelfHosted && !(isCustom && kind == ProviderConfig.Kind.OpenAiCompat)

    /** There are characters in the Key that cannot be placed in the request header: neither the two save actions can send a request, nor can the Key be saved. */
    val keyRejected: Boolean get() = keyNotice == ApiKeyText.Notice.IllegalCharacters

    val canTest: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running && (!noList || model.isNotBlank())

    /** It can be saved without testing: the address format is correct, the Key should be included, and the Key can be put into the request header. Different from [canTest], it does not check the test progress and does not require filling in the model name. */
    val canSaveUntested: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running

    /** The custom address is the official address of a certain service provider (the host name matches, see [ProviderPresets.forHost]): it is recommended to use that default instead. */
    val suggestedPreset: ProviderPreset? get() = if (isCustom && urlProblem == null) ProviderPresets.forHost(baseUrl) else null

    /** The address is the address of [suggestedPreset], but the selected interface type is different from it: it will definitely not work in this way. */
    val presetKindMismatch: Boolean
        get() = suggestedPreset?.let { s -> ProviderPresets.forBaseUrl(baseUrl.trim()) == s && kind != s.kind } == true

    /** Take the example of model name, which type of interface to press: if the address matches a certain preset, press that preset, otherwise press the selected interface type. */
    val exampleKind: ProviderConfig.Kind get() = suggestedPreset?.kind ?: kind

    val defaultName: String
        get() = when {
            isCloudflare && accountId.isNotBlank() -> {
                val shortId = if (accountId.length >= 8) "${accountId.take(4)}…${accountId.takeLast(4)}" else accountId
                "$preset ($shortId)"
            }
            else -> ProviderConnection.nameForUrl(baseUrl)
        }

    /**
     * The name used when saving as a service provider: Use the default name for default, use the filled-in name for customization, and use [defaultName] if not filled in.
     * Service providers are grouped according to interface type, address and name. The same address with different names means two providers (for example, two keys of the same transfer station).
     */
    val providerName: String
        get() = when {
            isCustom -> name.trim().ifEmpty { defaultName }
            isCloudflare -> name.trim().ifEmpty { defaultName }
            else -> preset
        }

    /** This company needs to put the request header name of the session number: use it if the selected default is declared; if the customized address matches a certain default, use that default. */
    val sessionHeader: String? get() = presetFor(preset).sessionHeader ?: ProviderPresets.forBaseUrl(baseUrl.trim())?.sessionHeader

    /** The word in the model name of the model (see [ProviderPreset.familyTokens]): the preset is given to it, or the preset is given by the address. */
    val familyTokens: List<String> get() = presetFor(preset).familyTokens.ifEmpty { ModelOptions.familyOf(baseUrl) }

    companion object {
        fun of(p: ProviderPreset) = AddForm(p.label, p.kind, p.baseUrl, "")
        fun presetFor(label: String): ProviderPreset = ProviderPresets.all.firstOrNull { it.label == label } ?: ProviderPresets.custom
    }
}

/** Where to go when testing and saving: [listed] Read several models (when [fromCatalog] is true, it is a built-in list), [trying] is testing the one that can be the main model. */
data class TestProgress(val listed: Int? = null, val fromCatalog: Boolean = false, val trying: String? = null)

/** Fill in the Key page and save it: The page is reserved for viewing the results (which models are obtained and who is set as the main model). */
data class SavedProvider(val id: String, val fromCatalog: Boolean)

/**
 * Configure the model (when getting started) and settings › All states shared by the model: connected service provider, add service provider form, three purposes.
 * [providers], [configs], [roles] are snapshots of [ProviderStore], [keyed] is the service provider id where the Key is stored;
 * [listing] is the progress of each service provider refreshing the list (by service provider id).
 */
data class ModelSetupUi(
    val form: AddForm,
    val formOpen: Boolean = false,
    val providers: List<Provider> = emptyList(),
    val configs: List<ProviderConfig> = emptyList(),
    val roles: RoleChoices = RoleChoices(),
    val groups: List<ModelGroup> = emptyList(),
    val keyed: Set<String> = emptySet(),
    val providerKeyMap: Map<String, List<String>> = emptyMap(),
    /** Keys in each service provider pool that have been rejected by the upstream (401/403) and will no longer participate in rotation in this run are based on service provider ID. */
    val rejectedProviderKeys: Map<String, Set<String>> = emptyMap(),
    val listing: Map<String, ListState> = emptyMap(),
    /** The account number of the ChatGPT service provider; if there is no such service provider, it will be null. */
    val chatGptAccount: ChatGptAccount? = null,
    /** Progress of logging in with ChatGPT. */
    val chatGptSignIn: ListState = ListState.Idle,
    /** The first login was successful, and it was "your ChatGPT package" once, and the point "know" was closed. */
    val chatGptWelcome: Boolean = false,
    /** When logging out, ChatGPT did not confirm the logout (the local token has been cleared). */
    val chatGptRevokeUnconfirmed: Boolean = false,
    /** The connected Grok subscription; null if there is no such home. */
    val xaiAccount: SubscriptionAccount? = null,
    /** The company to which the OpenRouter account is authorized to connect; if not, it is null. */
    val openRouterAccount: SubscriptionAccount? = null,
    /** xAI, OpenRouter login progress. */
    val accountSignIn: AccountSignInUi = AccountSignInUi(),
    /** Open the details page of the service provider ID: interface that you just successfully logged in with your account (look at the account and model, set the main model), and clear it after opening. */
    val signedInProvider: String? = null,
    /**
     * Instructions when saving the service provider: There is no main model yet, and the recommended one has not been passed (see [ModelSetupViewModel.testAndSave]),
     * Or this is saved without testing (see [ModelSetupViewModel.saveWithoutTest]). Cleared when the main model is selected.
     */
    val probeNote: String? = null,
    /** The service provider who has just saved the recommended model and failed to pass the id: interface to the "select the master model" portal; it was cleared. */
    val pickToProbe: String? = null,
    /** Fill in the Key page that was just saved (see [SavedProvider]); clear it when closing the form. */
    val saved: SavedProvider? = null,
    /**
     * Select the page, use it as a panel to save the model, by the service provider id. The main model is to be tested for call (see [ModelSetupViewModel.pick])
     * At this time it is [ListState.Running]; if it fails, it is [ListState.Failed].
     */
    val manualPick: Map<String, ListState> = emptyMap(),
    /** The test progress of the service provider page, according to the service provider id and model name. */
    val retest: Map<Pair<String, String>, ListState> = emptyMap(),
    /** The current option for speech-to-text, and the phone’s built-in recognition capability (for usage cards and selection pages). */
    val speech: SpeechChoice = SpeechChoice.Auto,
    val systemSpeech: SystemCapability = SystemCapability(available = false, onDevice = false),
    /** The voice directory after migration; null means the old settings are still used. */
    val sttCatalog: VoiceCatalogSnapshot? = null,
    /** The ID of the service provider that is trying to transfer a short piece of recording; if not available, it is null. */
    val speechTesting: String? = null,
    /** The main selection and backup that the call "want" to be kept alone is not intended for global use. */
    val thinkConfigIds: Set<String> = emptySet(),
) {
    /** The form is always expanded when there is no service provider yet. */
    val showForm: Boolean get() = formOpen || providers.isEmpty()

    /** The main model is chosen to "take the next step." */
    val canNext: Boolean get() = roles.hasMain

    /** The configuration actually used for this use (the main model is used; the group is the first member to enable). */
    fun configFor(role: ModelRole): ProviderConfig? =
        (roles.resolveConfig(role) ?: groups.firstOrNull { it.id == roles.resolveGroup(role) }?.enabledMembers?.firstOrNull()?.configId)
            ?.let { id -> configs.firstOrNull { it.id == id } }

    /** Configure the configuration corresponding to the id; it is used by members in the group and the selection page. */
    fun configOf(id: String): ProviderConfig? = configs.firstOrNull { it.id == id }

    /** Whether the group can be used for this purpose (the main model requires all members to support the tool, and to view pictures requires at least one person to be able to view pictures). */
    fun usable(group: ModelGroup, role: ModelRole): Boolean =
        group.usableFor(role) { id ->
            configOf(id)?.let { cfg -> cfg.withEffectiveVision(providerOf(cfg)).capabilities }
        }

    fun providerOf(cfg: ProviderConfig): Provider? = providers.firstOrNull { it.id == cfg.providerId }

    /** Optional model for conversation purposes. The service provider details also display the TTS model. */
    fun options(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs)

    /** All models of a service provider are listed first, and the rest remain in their original order. */
    fun sortedOptions(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs, includeTts = true)
        .sortedBy { if (rolesOf(p.id, it.id).isNotEmpty() || usedForThink(p.id, it.id)) 0 else 1 }

    fun usedForThink(providerId: String, model: String? = null): Boolean =
        configs.any { it.providerId == providerId && (model == null || it.model == model) && it.id in thinkConfigIds }

    /** The actual use of this model (which includes the "main model" following) is in the order of the main model, the view, the light. */
    fun rolesOf(providerId: String, model: String): List<ModelRole> =
        ModelRole.entries.filter { role -> configFor(role)?.let { it.providerId == providerId && it.model == model } == true }

    /** The actual purpose of using this service provider. */
    fun rolesOf(p: Provider): List<ModelRole> = ModelRole.entries.filter { configFor(it)?.providerId == p.id }

    /** The image is only implicit when the viewing uses the specific model, including when following the master model. */
    fun usedForVision(providerId: String, model: String): Boolean {
        val id = roles.resolveConfig(ModelRole.Vision) ?: return false
        return configOf(id)?.let { it.providerId == providerId && it.model == model } == true
    }

    /** The conversation model being used by this company, including fallbacks for various purposes. */
    fun usedChatModels(p: Provider): List<String> =
        (roles.referenced + thinkConfigIds).mapNotNull { id -> configs.firstOrNull { it.id == id && it.providerId == p.id }?.model }
            .distinct().filter { it.isNotBlank() }

    /** A hand-filled model that is in use, has no model list, and is not verified. */
    fun unverified(p: Provider): List<String> = usedChatModels(p).filter(p::untested)

    /**
     * This company skips the test and saves it directly (see [ModelSetupViewModel.saveWithoutTest]): no model is listed, and no model has passed the test.
     * The service provider page says, "Not measured," rather than "not provided with a list of models" in general — the latter is wrong about it.
     * If the model is listed once or passed once, it will not count (see [ProviderStore.rememberModels], [ProviderStore.markVerified]).
     */
    fun untested(p: Provider): Boolean = p.savedUntested

    /** The company that logged in with the account has logged out (the tokens of ChatGPT and xAI have been cleared, and the Key of OpenRouter has been deleted). */
    fun signedOut(p: Provider): Boolean = when {
        p.kind == ProviderConfig.Kind.ChatGpt -> chatGptAccount?.signedIn != true
        p.kind == ProviderConfig.Kind.Xai -> xaiAccount?.signedIn != true
        p.signIn != null -> p.id !in keyed
        else -> false
    }

    /** This is a model that is clearly chosen for this purpose (not counting the "main model"). */
    fun picked(role: ModelRole, providerId: String, model: String): Boolean {
        val id = (roles[role] as? RoleChoice.Model)?.configId ?: return false
        return configs.firstOrNull { it.id == id }?.let { it.providerId == providerId && it.model == model } == true
    }
}
