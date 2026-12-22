package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelError
import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.OpenAiServiceTier
import com.wangzan101.ultronpro.core.net.ProxyFailure
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.settings.ModelContextSettings
import com.wangzan101.ultronpro.settings.ModelOption
import com.wangzan101.ultronpro.settings.ModelOptions
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.RoleChoice
import com.wangzan101.ultronpro.settings.choose
import com.wangzan101.ultronpro.settings.configFor
import com.wangzan101.ultronpro.settings.deleteGroup
import com.wangzan101.ultronpro.settings.ensureConfig
import com.wangzan101.ultronpro.settings.ensureConfigId
import com.wangzan101.ultronpro.settings.isMainModel
import com.wangzan101.ultronpro.settings.markTyped
import com.wangzan101.ultronpro.settings.markVerified
import com.wangzan101.ultronpro.settings.moveFallback
import com.wangzan101.ultronpro.settings.saveGroup
import com.wangzan101.ultronpro.settings.setFallback
import com.wangzan101.ultronpro.settings.setModelContext
import com.wangzan101.ultronpro.settings.setModelServiceTier
import com.wangzan101.ultronpro.settings.setModelVision
import com.wangzan101.ultronpro.settings.setReasoningEffort
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.TranscribeMethod
import com.wangzan101.ultronpro.voice.model.VoiceAccount
import com.wangzan101.ultronpro.voice.model.VoiceCapability
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupViewModel.ProbeOutcome

// Modeling: Selection, Alternatives, Modelling Group, Voice Models and Modeling Settings
/** Set the default model (see [ModelOptions.defaultMain]) as the main model: try calling it first like [pick], and the progress is in [ModelSetupUi.manualPick]. */
fun ModelSetupViewModel.useAsMain(providerId: String) {
    val p = store.provider(providerId) ?: return
    val options = ModelOptions.ofProvider(p, store.list())
    val m = ModelOptions.defaultMain(options) ?: options.firstOrNull()?.id ?: return
    pick(ModelRole.Main, providerId, m)
}

fun ModelSetupViewModel.setReasoningEffort(role: ModelRole, effort: String?) {
    store.setReasoningEffort(role, effort)
    sync()
}

fun ModelSetupViewModel.setModelContext(configId: String, settings: ModelContextSettings): Boolean {
    val saved = store.setModelContext(configId, settings)
    sync()
    return saved
}

fun ModelSetupViewModel.setModelVision(providerId: String, model: String, sees: Boolean) {
    store.setModelVision(providerId, model, sees)
    sync()
}

fun ModelSetupViewModel.setModelServiceTier(providerId: String, model: String, tier: OpenAiServiceTier?): Boolean {
    val saved = store.setModelServiceTier(providerId, model, tier)
    sync()
    return saved
}

/**
 * The service provider details are "used" to explicitly select the use.
 * The main model is tried to be called first like [pick]; when looking at the picture, if the lightweight model is filled in by hand (not in the list), it is also tried to be called first (see [verifyTyped]). No changes will be made if you fail;
 * Progress and reason are in [ModelSetupUi.manualPick]. Call [onDone] after successful saving.
 */
fun ModelSetupViewModel.useFromProvider(role: ModelRole, providerId: String, model: String, onDone: () -> Unit = {}) {
    saveModelSelection(
        providerId, model, clearNote = role == ModelRole.Main,
        // The main model is still tried to be called first; look at the picture, only the light ones filled in by hand (not in the list) are tried, and the ones in the list are not tried.
        verify = when {
            role == ModelRole.Main -> { p, name -> verifyMain(p, name) }
            else -> { p, name -> if (listed(p, name)) null else verifyTyped(p, name, role) }
        },
        onPicked = onDone,
    ) { provider, name ->
        val caps = ModelOptions.ofProvider(provider, store.list()).firstOrNull { it.id == name }?.capabilities
            ?: ModelOptions.baseOf(provider)
        if (store.use(role, provider.id, name, caps)) null else tr(R.string.model_context_save_failed)
    }
}

/**
 * Save the dialogue model selected from the list. The main model first tries to call this model (see [verifyMain]), and then changes it after passing it.
 * If the original main model is not passed, it will not move; look at the picture and do not try to call it lightly. Manually fill in [pickManual].
 */
fun ModelSetupViewModel.pick(role: ModelRole, providerId: String, model: String, onPicked: () -> Unit = {}) =
    pickRole(role, providerId, model, onPicked, if (role == ModelRole.Main) { p, name -> verifyMain(p, name) } else null)

/**
 * Manually fill in the model name on the selection page: no matter which purpose, try calling it once (see [verifyTyped]; see [verifyMain] for the main model), and then use it after it is verified.
 * Those that are not on the list will be recorded as filled in by hand; if you fail to pass, please tell the reason, and the original choice will not change.
 */
fun ModelSetupViewModel.pickManual(role: ModelRole, providerId: String, model: String, onPicked: () -> Unit = {}) =
    pickRole(role, providerId, model, onPicked) { p, name ->
        if (role == ModelRole.Main) verifyMain(p, name) else verifyTyped(p, name, role)
    }

internal fun ModelSetupViewModel.pickRole(
    role: ModelRole, providerId: String, model: String, onPicked: () -> Unit,
    verify: (suspend (Provider, String) -> String?)?,
) {
    saveModelSelection(providerId, model, clearNote = role == ModelRole.Main, onPicked = onPicked, verify = verify) { provider, name ->
        if (use(role, provider, name, ModelOptions.ofProvider(provider, store.list()))) null
        else tr(R.string.model_context_save_failed)
    }
}

/** Save the backup model selected from the list and generally do not try to call it; see below for the backup exception of the main model. Manually filled go [pickFallbackManual]. */
fun ModelSetupViewModel.pickFallback(role: ModelRole, slot: Int, providerId: String, model: String, onPicked: () -> Unit = {}) =
    saveFallback(role, slot, providerId, model, onPicked, verify = if (role != ModelRole.Main) null else { p, name ->
        // Backup for the main model: Skip the one saved in the test, or the one not in the list (filled in by hand), and try calling it once first
        if (!p.savedUntested && listed(p, name)) null else verifyTyped(p, name, ModelRole.Main)
    })

/**
 * [model] is in the model directory listed here, and ULTRON-PRO can be used ([ListedModel.usable]: the directory indicates that there are only other interfaces, not included).
 * For unused manual processing, try to call it first - models that are in the directory and cannot be mentioned by ULTRON-PRO cannot be silently set to view/lightweight/reserve.
 */
internal fun ModelSetupViewModel.listed(p: Provider, model: String): Boolean = p.models.orEmpty().any { it.id == model && it.usable }

/** The model name manually filled in the backup: try calling it once (see [verifyTyped]), and then set it if it passes; if it fails, this bit will not be moved. */
fun ModelSetupViewModel.pickFallbackManual(role: ModelRole, slot: Int, providerId: String, model: String, onPicked: () -> Unit = {}) =
    saveFallback(role, slot, providerId, model, onPicked) { p, name -> verifyTyped(p, name, role) }

/** Move one position in the backup chain (move up/down), see [com.wangzan101.ultronpro.settings.moveFallback]. */
fun ModelSetupViewModel.moveFallback(role: ModelRole, from: Int, to: Int) {
    if (store.moveFallback(role, from, to)) sync()
}

internal fun ModelSetupViewModel.saveFallback(
    role: ModelRole, slot: Int, providerId: String, model: String, onPicked: () -> Unit,
    verify: (suspend (Provider, String) -> String?)?,
) {
    saveModelSelection(providerId, model, clearNote = true, onPicked = onPicked, verify = verify) { provider, name ->
        if (store.configFor(role)?.let { it.providerId == provider.id && it.model == name } == true) {
            return@saveModelSelection tr(if (role == ModelRole.Main) R.string.main_fallback_is_main else R.string.main_fallback_failed)
        }
        val caps = ModelOptions.ofProvider(provider, store.list()).firstOrNull { it.id == name }?.capabilities
            ?: ModelOptions.baseOf(provider)
        val targetCaps = if (role == ModelRole.Vision) caps.copy(vision = true) else caps.copy(toolCalls = true)
        val configId = store.ensureConfigId(provider.id, name, targetCaps)
        if (configId != null && store.setFallback(role, slot, configId)) null
        else tr(R.string.main_fallback_failed)
    }
}

/**
 * Select page, "used" panel to save a model: it has a [verify] before it (a test call for the main model)
 * Again [save]. The progress and reasons are recorded in [ModelSetupUi.manualPick].
 */
internal fun ModelSetupViewModel.saveModelSelection(
    providerId: String, model: String, clearNote: Boolean, onPicked: () -> Unit,
    verify: (suspend (Provider, String) -> String?)? = null,
    save: (Provider, String) -> String?,
) {
    val name = model.trim()
    if (name.isEmpty() || _state.value.manualPick[providerId] == ListState.Running) return
    _state.update { it.copy(manualPick = it.manualPick + (providerId to ListState.Running)) }
    scope.launch {
        val problem = try {
            val checked = store.provider(providerId)
            when {
                checked == null -> tr(R.string.model_context_save_failed)
                else -> verify?.invoke(checked, name)
            } ?: withContext(io) {
                val provider = store.provider(providerId) ?: return@withContext tr(R.string.model_context_save_failed)
                val failure = save(provider, name)
                if (failure == null && provider.models.orEmpty().none { it.id == name }) {
                    store.markTyped(providerId, name)
                }
                failure
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            tr(R.string.model_context_save_failed)
        }
        _state.update {
            snapshot(it.copy(
                manualPick = if (problem == null) it.manualPick - providerId
                    else it.manualPick + (providerId to ListState.Failed(problem)),
                probeNote = if (problem == null && clearNote) null else it.probeNote,
                pickToProbe = if (problem == null && clearNote) null else it.pickToProbe,
            ))
        }
        if (problem == null) onPicked()
    }
}

/** Remove the [slot]th backup of the specified character. */
fun ModelSetupViewModel.clearFallback(role: ModelRole, slot: Int) {
    scope.launch {
        withContext(io) { store.setFallback(role, slot, null) }
        sync()
    }
}

/** Remove the [slot] main model backup (item 3). */
fun ModelSetupViewModel.clearFallback(slot: Int) = clearFallback(ModelRole.Main, slot)

/** The main option is to use the main model or (only the graphic) the "no" option. */
fun ModelSetupViewModel.choose(role: ModelRole, choice: RoleChoice) {
    scope.launch {
        withContext(io) { store.choose(role, choice) }
        sync()
    }
}

/** Switch a certain purpose to a model group; do not do it when the group is unavailable. */
fun ModelSetupViewModel.chooseGroup(role: ModelRole, groupId: String) {
    scope.launch {
        withContext(io) { store.choose(role, RoleChoice.Group(groupId)) }
        sync()
    }
}

/** Save the group (create or replace with the same id); return false when the member configuration does not exist or the main model group does not meet the full support tool. */
suspend fun ModelSetupViewModel.saveGroup(group: ModelGroup): Boolean = withContext(io) { store.saveGroup(group) }

suspend fun ModelSetupViewModel.deleteGroup(groupId: String) = withContext(io) { store.deleteGroup(groupId) }

/** Group edits by adding a "server+model" to the membership: reuses already configured, without building a single article according to current capacity. */
suspend fun ModelSetupViewModel.ensureConfig(providerId: String, model: String): String? = withContext(io) {
    val p = store.provider(providerId) ?: return@withContext null
    val caps = ModelOptions.ofProvider(p, store.list()).firstOrNull { it.id == model }?.capabilities
        ?: ModelOptions.baseOf(p)
    store.ensureConfig(providerId, model, caps)
}

/** The choice is "move your cell phone" or "no" and it will be effective on the spot. */
fun ModelSetupViewModel.pickSpeech(choice: SpeechChoice) {
    if (choice is SpeechChoice.Provider) return
    if (stt?.migrated == true) {
        when (choice) {
            SpeechChoice.Auto, SpeechChoice.System, SpeechChoice.Off -> {
                if (choice != SpeechChoice.Off) speech?.retrySystem()
                stt.select(choice)
            }
            else -> return
        }
    } else {
        speech?.set(choice)
    }
    _speechProbe.value = emptyMap()
    sync()
}

/** The migrated directory selection only writes model references, without trial transfer or protocol detection. */
fun ModelSetupViewModel.pickSttModel(ref: VoiceModelRef, onPicked: () -> Unit = {}) {
    val controller = stt?.takeIf { it.migrated } ?: return
    controller.select(ref)
    _speechProbe.value = emptyMap()
    sync()
    onPicked()
}

/**
 * After migration, select directly according to the directory reference; before migration, you no longer need to use the silent test transfer detection interface, and directly select explicitly according to the service provider type (default interface).
 * Then adjust [onPicked]. Old selections are migrated with an explicit [TranscribeMethod] and are not re-probed at runtime.
 */
fun ModelSetupViewModel.pickSpeechModel(providerId: String, model: String, onPicked: () -> Unit = {}) {
    val m = model.trim()
    if (m.isEmpty() || _state.value.speechTesting != null) return
    val migrated = stt?.takeIf { it.migrated }
    if (migrated != null) {
        val snapshot = migrated.catalog.state.value
        val matches = snapshot.models.filter { candidate ->
            candidate.id == m && candidate.stt != null && snapshot.services.any { service ->
                service.id == candidate.serviceId && (
                    service.id == "provider:$providerId" ||
                        (service.account as? VoiceAccount.ExistingProvider)?.providerId == providerId
                    )
            }
        }.map { VoiceModelRef(it.serviceId, it.id, VoiceCapability.STT) }
        if (matches.size == 1) pickSttModel(matches.single(), onPicked)
        return
    }
    val settings = speech ?: return
    val p = store.provider(providerId) ?: return
    // No directory prior to migration, with a visible selection by type of service provider; default interface, no retracing
    val method = if (p.kind == ProviderConfig.Kind.Gemini) TranscribeMethod.GeminiInline else TranscribeMethod.AudioTranscriptions
    settings.set(SpeechChoice.Provider(p.id, m, method))
    sync()
    onPicked()
}

internal fun ModelSetupViewModel.proxyReason(e: ModelError.Proxy): String = tr(
    if (e.failure == ProxyFailure.AuthFailed) R.string.net_proxy_auth_failed else R.string.net_proxy_unreachable,
)

/** When the selection page is opened, the results of the last trial transfer are invalid. */
fun ModelSetupViewModel.clearSpeechProbe() { _speechProbe.value = emptyMap() }

/** Select the page, remove the last saved result when the "used" panel is open; it is still being used on a trial basis (at the end of the period, update yourself). */
fun ModelSetupViewModel.clearManualPick() = _state.update { it.copy(manualPick = it.manualPick.filterValues { v -> v == ListState.Running }) }

/** Only test the model confirmed by the user on the service provider page. */
fun ModelSetupViewModel.retestModel(providerId: String, model: String) {
    val provider = store.provider(providerId) ?: return
    val key = providerId to model
    if (model !in _state.value.usedChatModels(provider) || _state.value.retest[key] == ListState.Running) return
    _state.update { it.copy(retest = it.retest + (key to ListState.Running)) }
    scope.launch {
        val outcome = probeSaved(provider, model)
        val problem = when {
            outcome is ProbeOutcome.Failed -> outcome.message
            outcome is ProbeOutcome.NoToolCall && store.isMainModel(providerId, model) ->
                tr(R.string.model_probe_no_tools_pick, model)
            else -> null
        }
        if (problem == null) withContext(io) { store.markVerified(providerId, model) }
        _state.update {
            snapshot(it.copy(retest = if (problem == null) it.retest - key else it.retest + (key to ListState.Failed(problem))))
        }
    }
}

internal fun ModelSetupViewModel.use(role: ModelRole, p: Provider, model: String, options: List<ModelOption>): Boolean {
    val caps = options.firstOrNull { it.id == model }?.capabilities ?: ModelOptions.baseOf(p)
    return store.use(role, p.id, model, caps)
}
