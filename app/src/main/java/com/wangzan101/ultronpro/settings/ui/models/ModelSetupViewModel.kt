package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.settings.ChatGptSignIns
import com.wangzan101.ultronpro.settings.ProviderPresets
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.SignInTarget
import com.wangzan101.ultronpro.settings.accountSession
import com.wangzan101.ultronpro.settings.chatGptProvider
import com.wangzan101.ultronpro.settings.chatGptSession
import com.wangzan101.ultronpro.settings.hasKey
import com.wangzan101.ultronpro.settings.openRouterAccount
import com.wangzan101.ultronpro.settings.providerKeys
import com.wangzan101.ultronpro.settings.rejectedProviderKeys
import com.wangzan101.ultronpro.settings.xaiProvider
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.SpeechSettings
import com.wangzan101.ultronpro.voice.SystemCapability
import com.wangzan101.ultronpro.voice.model.SttSelectionController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Configure the status and actions of the model. This is the case when the server is added to the list of models "test and save " ; a recommended test call is used when the master model is not available.
 * If the service provider, address or Key is changed, the ongoing test will be invalidated. Purpose: Select from the models remembered by all connected service providers; the main model must be tried and passed first
 * (Try not to try) The visual, light, and standby selection is effective; the visual can also be "no" and light can be "no" to use.
 * First time getting started and setting up › Model sharing.
 */
class ModelSetupViewModel(
    internal val store: ProviderStore,
    internal val scope: CoroutineScope,
    internal val io: CoroutineDispatcher = Dispatchers.IO,
    internal val browser: SignInBrowser? = null,
    /** Where to log in: The interface is for the App (it goes back to the background, the interface is rebuilt continuously, and the front-end service is turned on during this period); use [scope] in the test. */
    internal val signIns: ChatGptSignIns = ChatGptSignIns(scope),
    /** Speech-to-text selection; if the test and start-up process is not transmitted, the card will not appear. */
    internal val speech: SpeechSettings? = null,
    internal val systemSpeech: () -> SystemCapability = { SystemCapability(available = false, onDevice = false) },
    internal val stt: SttSelectionController? = null,
    /** Unified voice directory account management: When deleting a service provider, clear the voice models that rely on it as well; the testing and start-up process does not need to be uploaded. */
    internal val voiceAccounts: com.wangzan101.ultronpro.voice.model.VoiceAccountManager? = null,
) {
    internal val _state = MutableStateFlow(snapshot(ModelSetupUi(AddForm.of(ProviderPresets.all.first()))))
    val state: StateFlow<ModelSetupUi> = _state.asStateFlow()

    internal val _speechProbe = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Service provider id -> The reason why the trial transfer failed when selecting its voice model (using the current term); cleared when it is selected or re-selected. */
    val speechProbe: StateFlow<Map<String, String>> = _speechProbe.asStateFlow()

    internal var testJob: Job? = null
    internal val refreshJobs = mutableMapOf<String, Job>()

    init {
        // Update when you change storage elsewhere (developer options, etc.)
        scope.launch { merge(store.providers, store.configs, store.roles, store.groups, store.rejectedProviderKeys).collect { sync() } }
        speech?.let { s -> scope.launch { s.choice.collect { sync() } } }
        stt?.let { controller -> scope.launch { controller.catalog.state.collect { sync() } } }
        voiceAccounts?.let { accounts -> scope.launch { accounts.catalogState.collect { sync() } } }
        // Login started before it was terminated elsewhere (notification cancelled) or the interface was rebuilt: following its pace
        scope.launch {
            signIns.running.collect { running ->
                val prompt = signIns.devicePrompt
                val target = signIns.target
                _state.update {
                    when {
                        running && target == SignInTarget.ChatGpt && it.chatGptSignIn == ListState.Idle ->
                            it.copy(chatGptSignIn = ListState.Running)
                        !running && it.chatGptSignIn == ListState.Running -> snapshot(it.copy(chatGptSignIn = ListState.Idle))
                        running && AccountProvider.of(target) != null -> it.copy(
                            accountSignIn = it.accountSignIn.copy(
                                provider = AccountProvider.of(target),
                                running = true,
                                userCode = prompt?.userCode ?: it.accountSignIn.userCode,
                                openUrl = prompt?.openUrl ?: it.accountSignIn.openUrl,
                                expiresAtMs = prompt?.expiresAtMs ?: it.accountSignIn.expiresAtMs,
                            ),
                        )
                        !running && it.accountSignIn.running -> snapshot(it.copy(accountSignIn = AccountSignInUi()))
                        else -> it
                    }
                }
            }
        }
        // The short code of the device code may not be here until the interface is rebuilt
        scope.launch {
            signIns.device.collect { prompt ->
                if (prompt == null) return@collect
                val provider = AccountProvider.of(signIns.target) ?: return@collect
                _state.update {
                    it.copy(accountSignIn = it.accountSignIn.copy(
                        provider = provider, running = true,
                        userCode = prompt.userCode, openUrl = prompt.openUrl, expiresAtMs = prompt.expiresAtMs,
                    ))
                }
            }
        }
        // The account login results are now available to this interface
        scope.launch {
            signIns.outcome.collect { o ->
                if (o == null) return@collect
                val provider = AccountProvider.of(o.target) ?: return@collect
                _state.update {
                    if (o.providerId != null) snapshot(it.copy(accountSignIn = AccountSignInUi(), formOpen = false, signedInProvider = o.providerId))
                    else it.copy(accountSignIn = AccountSignInUi(provider = provider, failure = o.failure))
                }
                signIns.consumeOutcome(o)
            }
        }
    }

    internal fun snapshot(ui: ModelSetupUi): ModelSetupUi {
        val providers = store.providers.value
        return ui.copy(
            providers = providers, configs = store.configs.value, roles = store.roles.value, groups = store.groups.value,
            thinkConfigIds = voiceAccounts?.catalogState?.value?.selections?.referencedProviderConfigIds().orEmpty(),
            keyed = providers.filter { store.hasKey(it.id) }.map { it.id }.toSet(),
            providerKeyMap = providers.associate { it.id to store.providerKeys(it.id) },
            rejectedProviderKeys = store.rejectedProviderKeys.value,
            chatGptAccount = store.chatGptProvider()?.let { p ->
                store.chatGptSession(p.id).let { ChatGptAccount(it?.email.orEmpty(), it?.signedIn == true) }
            },
            xaiAccount = store.xaiProvider()?.let { p ->
                store.accountSession(p.id).let { SubscriptionAccount(it?.label.orEmpty(), it?.signedIn == true) }
            },
            openRouterAccount = store.openRouterAccount()?.let { p -> SubscriptionAccount("", store.hasKey(p.id)) },
            speech = speech?.choice?.value ?: SpeechChoice.Auto,
            systemSpeech = systemSpeech(),
            sttCatalog = stt?.takeIf { it.migrated }?.catalog?.state?.value,
        )
    }

    internal fun sync() = _state.update(::snapshot)

    // ---------- Add service provider ----------

    /**
     * Conclusion of the trial call: passed, [model] did not call the tool, failed ([message] is the reason for people to see).
     */
    internal sealed interface ProbeOutcome {
        data object Passed : ProbeOutcome
        data class NoToolCall(val model: String) : ProbeOutcome
        data class Failed(val message: String) : ProbeOutcome
    }

    companion object {
        /** The user specifies the maximum waiting time for trial calls of the model. */
        const val PROBE_TIMEOUT_MS = 20_000L

        /** The name of the customized service provider can be up to a few words (the service provider list can fit in one line). */
        const val MAX_NAME = 32
    }
}
