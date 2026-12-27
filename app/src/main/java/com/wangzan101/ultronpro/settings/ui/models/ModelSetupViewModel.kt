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
 * Configure the status and actions of the model. When adding a service provider, "Test and Save" lists the model and saves it from this provider; If there is no master model yet, then have the recommended trial call used; only after passing does it become the main model.
 * If the service provider, address, or key is changed, the ongoing test will be voided. Purpose: Select from models remembered by all connected service providers; The main model must first pass the trial call
 * (If you have passed the trial, you will not be retested). Selecting the chart, lightweight, or backup will take effect; You can also use the main model for viewing images, or use the main model for lightweight use.
 * Get Started and Set Up › Model Sharing.
 */
class ModelSetupViewModel(
    internal val store: ProviderStore,
    internal val scope: CoroutineScope,
    internal val io: CoroutineDispatcher = Dispatchers.IO,
    internal val browser: SignInBrowser? = null,
    /** Where to log in: The interface gives you the app (backend and interface rebuild continuously, with frontend services enabled); In testing, [scope] is used. */
    internal val signIns: ChatGptSignIns = ChatGptSignIns(scope),
    /** Choice of speech-to-text options; If the testing and onboarding process is not shared, the card will not appear. */
    internal val speech: SpeechSettings? = null,
    internal val systemSpeech: () -> SystemCapability = { SystemCapability(available = false, onDevice = false) },
    internal val stt: SttSelectionController? = null,
    /** Account management for unified voice directories: when deleting service providers, the voice models that depend on them are also cleared; Testing and onboarding procedures can be passed down without sharing. */
    internal val voiceAccounts: com.wangzan101.ultronpro.voice.model.VoiceAccountManager? = null,
) {
    internal val _state = MutableStateFlow(snapshot(ModelSetupUi(AddForm.of(ProviderPresets.all.first()))))
    val state: StateFlow<ModelSetupUi> = _state.asStateFlow()

    internal val _speechProbe = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Service provider id -> reason why the trial transfer failed when selecting its voice model (using existing terms); Clear when selected or reselected. */
    val speechProbe: StateFlow<Map<String, String>> = _speechProbe.asStateFlow()

    internal var testJob: Job? = null
    internal val refreshJobs = mutableMapOf<String, Job>()

    init {
        // When storage is changed elsewhere (such as developer options), updates follow up
        scope.launch { merge(store.providers, store.configs, store.roles, store.groups, store.rejectedProviderKeys).collect { sync() } }
        speech?.let { s -> scope.launch { s.choice.collect { sync() } } }
        stt?.let { controller -> scope.launch { controller.catalog.state.collect { sync() } } }
        voiceAccounts?.let { accounts -> scope.launch { accounts.catalogState.collect { sync() } } }
        // Login starts before ending elsewhere (canceled in notifications) or before the interface is rebuilt: follow its progress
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
        // Device code shortcodes may only appear after the interface is rebuilt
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
        // The login result is handled by the current interface (login may have started from the pre-rebuild interface).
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

    // ---------- Add Service Provider ----------

    /**
     * Conclusion of trial calls: Passed by, [model] did not call the tool, failed ([message] is the reason for showing people).
     */
    internal sealed interface ProbeOutcome {
        data object Passed : ProbeOutcome
        data class NoToolCall(val model: String) : ProbeOutcome
        data class Failed(val message: String) : ProbeOutcome
    }

    companion object {
        /** The user specifies how long the model trial call waits at most. */
        const val PROBE_TIMEOUT_MS = 20_000L

        /** Customize the provider's name at most a few characters (one line in the provider list fits). */
        const val MAX_NAME = 32
    }
}
