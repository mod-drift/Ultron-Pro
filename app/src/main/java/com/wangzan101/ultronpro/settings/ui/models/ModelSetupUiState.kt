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

/** Column the progress of the model ("Test and Save" or refresh a service provider). */
sealed interface ListState {
    data object Idle : ListState
    data object Running : ListState
    data class Failed(val message: String) : ListState
}

/** Account logged in with ChatGPT: [email] from a verified ID token (may be empty); After logging out, [signedIn] is false. */
data class ChatGptAccount(val email: String, val signedIn: Boolean)

/**
 * Besides ChatGPT, several companies logged in with accounts: xAI / Grok uses device codes (verify shortness in browsers), OpenRouter uses official PKCE authorization (local key recall).
 * ChatGPT has another login system (see [ModelSetupViewModel.signInWithChatGpt]), which is displayed alongside them in the interface.
 */
enum class AccountProvider(val target: SignInTarget) {
    Xai(SignInTarget.Xai), OpenRouter(SignInTarget.OpenRouter);

    companion object {
        fun of(target: SignInTarget): AccountProvider? = entries.firstOrNull { it.target == target }
    }
}

/** An account logged in from one account. [label] is the account name (email, etc., may be empty); After logging out, [signedIn] is false. Null when this service provider is absent. */
data class SubscriptionAccount(val label: String, val signedIn: Boolean)

/**
 * Account logins in progress or just failed. If not logged in or failed, [provider] is null.
 * When logging in with the device code, [userCode] is the short code shown to the user, [openUrl] is the verification page of the verified host, and [expiresAtMs] is the time the short code expired.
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
 * System capabilities required to log in with an account: open the authorization page in the browser, return to ULTRON-PRO after logging in, and local callback to the webpage displayed in the browser after receiving it.
 * The interface provides (requires Context); If you don't get it during testing, you can't log in.
 */
interface SignInBrowser {
    fun open(url: String)
    fun returnToApp()
    /** After the callback is processed, the webpage returned to the browser: [failure] is null means login was successful; otherwise, it is the reason for failure (same sentence as shown on the interface). */
    fun page(failure: String?): String
}

/** Prompt will be returned when verifying service provider interface address: empty, protocol not http/https, Cloudflare account not entered, or invalid formatting. */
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
 * "Add Service Provider" form. If [noList] is true, the model was not listed in the last test, so you can fill in [model] to continue configuring.
 * If [manual] is true, the hand-filled model name is also displayed. [name] is the name of the custom service provider (only for custom services, optional; see [providerName]).
 */
data class AddForm(
    val preset: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val apiKey: String,
    /**
     * Most recent key change prompt: zero width was removed, or characters that couldn't fit in the request header (including line breaks) remained.
     * [ApiKeyText.Notice.IllegalCharacters] cannot be tested or saved.
     */
    val keyNotice: ApiKeyText.Notice = ApiKeyText.Notice.None,
    val test: ListState = ListState.Idle,
    val model: String = "",
    val noList: Boolean = false,
    val name: String = "",
    val manual: Boolean = false,
    val nickname: String = "",
    /** If you select 'Custom Address': still this is the default setup, and you can fill in the address yourself (relay, proxy). */
    val customUrl: Boolean = false,
    /** At what stage the test is completed (write out step by step on the Key page); Not null during testing. */
    val progress: TestProgress? = null,
) {
    /** Display the "Model Name" column: Model not listed, or the user must fill in manually. */
    val showModel: Boolean get() = noList || manual

    /** Filled model name; If that column is not displayed, it does not count. */
    val typedModel: String get() = if (showModel) model.trim() else ""

    val isCloudflare: Boolean get() = preset == "Cloudflare Workers AI"

    val accountId: String
        get() = if (baseUrl.contains("/accounts/") && !baseUrl.contains("{account_id}")) {
            baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        } else ""

    val isCustom: Boolean get() = preset == ProviderPresets.custom.label

    /** Services running on the user's own machine (see [ProviderPreset.selfHosted]): The address is pre-filled with the default port of the machine, and it must be changed to that machine. */
    val isSelfHosted: Boolean get() = presetFor(preset).selfHosted

    /** Address to be filled in or changed by the user: customized, run the service yourself, or a preset address with parameters. Cloudflare displays the Account ID input separately. */
    val urlEditable: Boolean get() = (customUrl || isCustom || isSelfHosted || presetFor(preset).urlEditable) && !isCloudflare

    val urlProblem: String?
        get() = baseUrlProblem(baseUrl)

    /** Plaintext http is not a local or LAN address: just a reminder, don't block it (see [LocalHosts]). */
    val unencryptedWarning: String?
        get() = if (urlProblem == null && LocalHosts.unencryptedRemote(baseUrl)) tr(R.string.model_url_unencrypted) else null

    /** For services you run yourself and custom OpenAI-compatible interfaces (mostly local services), you can omit a key; everything else is required. */
    val keyRequired: Boolean get() = !isSelfHosted && !(isCustom && kind == ProviderConfig.Kind.OpenAiCompat)

    /** There are also characters in the Key that can't fit into the request header: neither save action can send a request or save the Key. */
    val keyRejected: Boolean get() = keyNotice == ApiKeyText.Notice.IllegalCharacters

    val canTest: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running && (!noList || model.isNotBlank())

    /** You can save without testing: address format matches, keys that should be keys, keys can be placed in the request header. Unlike [canTest], it does not check test progress and does not require filling in the model name. */
    val canSaveUntested: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running

    /** The custom address is the official address of a certain service provider (hostnames match, see [ProviderPresets.forHost]): It is recommended to use that preset instead. */
    val suggestedPreset: ProviderPreset? get() = if (isCustom && urlProblem == null) ProviderPresets.forHost(baseUrl) else null

    /** The address is the one [suggestedPreset], but the interface type chosen is different: if this is done, it definitely won't work. */
    val presetKindMismatch: Boolean
        get() = suggestedPreset?.let { s -> ProviderPresets.forBaseUrl(baseUrl.trim()) == s && kind != s.kind } == true

    /** For example, for model names, use which type of interface: if the address matches a certain preset, use that preset; otherwise, use the selected interface type. */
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
     * Name used when saving as a service provider: preset uses the preset name, custom uses the filled name, or does not use [defaultName].
     * Service providers are grouped by interface type, address, and name; if the same address has different names, it means two companies (for example, two keys at the same relay station).
     */
    val providerName: String
        get() = when {
            isCustom -> name.trim().ifEmpty { defaultName }
            isCloudflare -> name.trim().ifEmpty { defaultName }
            else -> preset
        }

    /** The first request for the session number is used: the selected preset is declared and used accordingly; Custom addresses matching a preset also use that preset. */
    val sessionHeader: String? get() = presetFor(preset).sessionHeader ?: ProviderPresets.forBaseUrl(baseUrl.trim())?.sessionHeader

    /** The word in this company's own model name (see [ProviderPreset.familyTokens]): If you choose a preset, use it; otherwise, use the preset that matches the address. */
    val familyTokens: List<String> get() = presetFor(preset).familyTokens.ifEmpty { ModelOptions.familyOf(baseUrl) }

    companion object {
        fun of(p: ProviderPreset) = AddForm(p.label, p.kind, p.baseUrl, "")
        fun presetFor(label: String): ProviderPreset = ProviderPresets.all.firstOrNull { it.label == label } ?: ProviderPresets.custom
    }
}

/** Test and save where the process goes: [listed] reads several models ([fromCatalog] is a built-in manifest when true), [trying] is testing whether it can serve as the master model. */
data class TestProgress(val listed: Int? = null, val fromCatalog: Boolean = false, val trying: String? = null)

/** Fill in the key page for the company you saved: keep the page for the results (which models were obtained, which main model was set). */
data class SavedProvider(val id: String, val fromCatalog: Boolean)

/**
 * Configure the model (getting started) and settings › All shared states of the model: connected vendors, add vendor form, three purposes.
 * [providers], [[configs], [roles] are snapshots of [ProviderStore], [keyed] is the service provider ID where the Key is stored;
 * [listing] is the progress of each provider's refresh list (by provider ID).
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
    /** Keys in each provider's pool that have been rejected by upstream (401/403) and no longer participate in rotation in this run are based on the service provider's ID. */
    val rejectedProviderKeys: Map<String, Set<String>> = emptyMap(),
    val listing: Map<String, ListState> = emptyMap(),
    /** ChatGPT service provider accounts; If you don't have this house, it is null. */
    val chatGptAccount: ChatGptAccount? = null,
    /** Progress of logging in with ChatGPT. */
    val chatGptSignIn: ListState = ListState.Idle,
    /** After the first successful login, it will indicate "I am using your ChatGPT package" and click "Got it" to collapse. */
    val chatGptWelcome: Boolean = false,
    /** When logging out, ChatGPT did not confirm logout (the local token was cleared). */
    val chatGptRevokeUnconfirmed: Boolean = false,
    /** Connected Grok subscriptions; If you don't have this house, it is null. */
    val xaiAccount: SubscriptionAccount? = null,
    /** The one you connected with an authorized OpenRouter account; Null when not available. */
    val openRouterAccount: SubscriptionAccount? = null,
    /** login progress for xAI and OpenRouter. */
    val accountSignIn: AccountSignInUi = AccountSignInUi(),
    /** After successfully logging in with your account, open the service provider's ID: interface and its details page (view account and model, set main model). After opening, clear it. */
    val signedInProvider: String? = null,
    /**
     * Notes when saving the service provider: no master model yet, the recommended one failed to pass the trial call (see [ModelSetupViewModel.testAndSave]),
     * Or this one was saved by skipping tests (see [ModelSetupViewModel.saveWithoutTest]). Clear the main model when selected.
     */
    val probeNote: String? = null,
    /** The service provider ID: interface for newly saved or recommended models that failed to pass provides the entry point for "Select Main Model"; Once you've chosen, clear it out. */
    val pickToProbe: String? = null,
    /** Fill in the one that was just saved on the Key page (see [SavedProvider]); Clear when closing the form. */
    val saved: SavedProvider? = null,
    /**
     * Select the page, then the "As" panel saves the progress of the model by provider ID. Let the main model be called first (see [ModelSetupViewModel.pick]),
     * At this time, it is [ListState.Running]; Failure is [ListState.Failed].
     */
    val manualPick: Map<String, ListState> = emptyMap(),
    /** Test progress on the service provider page, organized by service provider ID and model name. */
    val retest: Map<Pair<String, String>, ListState> = emptyMap(),
    /** Voice-to-text now allows you to select and recognize the phone's built-in recognition capabilities (for cards and selection pages). */
    val speech: SpeechChoice = SpeechChoice.Auto,
    val systemSpeech: SystemCapability = SystemCapability(available = false, onDevice = false),
    /** Migration voice directory; null means the old settings are still used. */
    val sttCatalog: VoiceCatalogSnapshot? = null,
    /** Service provider ID currently trying to transfer a short recording segment; Null when not available. */
    val speechTesting: String? = null,
    /** The call "want" is saved separately as primary and backup options, and does not belong to global use. */
    val thinkConfigIds: Set<String> = emptySet(),
) {
    /** When there is no service provider, the form always expands. */
    val showForm: Boolean get() = formOpen || providers.isEmpty()

    /** Once the main model is chosen, you can move on to the next step. */
    val canNext: Boolean get() = roles.hasMain

    /** This is the configuration actually used for this purpose (when "using the main model," it is the main model; The group is the first enabled member). */
    fun configFor(role: ModelRole): ProviderConfig? =
        (roles.resolveConfig(role) ?: groups.firstOrNull { it.id == roles.resolveGroup(role) }?.enabledMembers?.firstOrNull()?.configId)
            ?.let { id -> configs.firstOrNull { it.id == id } }

    /** Configuration ID corresponding to the configuration; Members in the group and the selection page all use it. */
    fun configOf(id: String): ProviderConfig? = configs.firstOrNull { it.id == id }

    /** Can the group be used for this purpose? (The main model requires everyone to support the tool, and at least one person must be able to view the image). */
    fun usable(group: ModelGroup, role: ModelRole): Boolean =
        group.usableFor(role) { id ->
            configOf(id)?.let { cfg -> cfg.withEffectiveVision(providerOf(cfg)).capabilities }
        }

    fun providerOf(cfg: ProviderConfig): Provider? = providers.firstOrNull { it.id == cfg.providerId }

    /** Optional models for conversational use. Service provider details also display the TTS model. */
    fun options(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs)

    /** All models of a service provider are listed before the used ones, while the rest remain in their original order. */
    fun sortedOptions(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs, includeTts = true)
        .sortedBy { if (rolesOf(p.id, it.id).isNotEmpty() || usedForThink(p.id, it.id)) 0 else 1 }

    fun usedForThink(providerId: String, model: String? = null): Boolean =
        configs.any { it.providerId == providerId && (model == null || it.model == model) && it.id in thinkConfigIds }

    /** In actual use, the purpose of this model (including 'using the main model' is followed) is in the order of master model, image viewing, and lightweight. */
    fun rolesOf(providerId: String, model: String): List<ModelRole> =
        ModelRole.entries.filter { role -> configFor(role)?.let { it.providerId == providerId && it.model == model } == true }

    /** This is actually the purpose of this service provider. */
    fun rolesOf(p: Provider): List<ModelRole> = ModelRole.entries.filter { configFor(it)?.providerId == p.id }

    /** Graph viewing is only implicitly possible when the purpose of the analysis is to the specific model, including when "using the main model" to follow a single model. */
    fun usedForVision(providerId: String, model: String): Boolean {
        val id = roles.resolveConfig(ModelRole.Vision) ?: return false
        return configOf(id)?.let { it.providerId == providerId && it.model == model } == true
    }

    /** The conversational model in use by this company includes redundancy for various purposes. */
    fun usedChatModels(p: Provider): List<String> =
        (roles.referenced + thinkConfigIds).mapNotNull { id -> configs.firstOrNull { it.id == id && it.providerId == p.id }?.model }
            .distinct().filter { it.isNotBlank() }

    /** Manually filled models in use, without a model list, and unvalidated. */
    fun unverified(p: Provider): List<String> = usedChatModels(p).filter(p::untested)

    /**
     * This company skipped the tests and saved it directly (see [ModelSetupViewModel.saveWithoutTest]): it has never listed a model, nor has a single model passed through trial.
     * The service provider page says "not tested yet," rather than a general "no model list provided"—the latter is incorrect.
     * If the model is listed once or the model passes once afterward, it does not count (see [ProviderStore.rememberModels], [[ProviderStore.markVerified]).
     */
    fun untested(p: Provider): Boolean = p.savedUntested

    /** The one who logged in with an account has already logged out (ChatGPT and xAI tokens have been cleared, and OpenRouter keys have been deleted). */
    fun signedOut(p: Provider): Boolean = when {
        p.kind == ProviderConfig.Kind.ChatGpt -> chatGptAccount?.signedIn != true
        p.kind == ProviderConfig.Kind.Xai -> xaiAccount?.signedIn != true
        p.signIn != null -> p.id !in keyed
        else -> false
    }

    /** This purpose clearly selects whether this model is the one ('using the main model' does not count). */
    fun picked(role: ModelRole, providerId: String, model: String): Boolean {
        val id = (roles[role] as? RoleChoice.Model)?.configId ?: return false
        return configs.firstOrNull { it.id == id }?.let { it.providerId == providerId && it.model == model } == true
    }
}
