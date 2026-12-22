package com.wangzan101.ultronpro.settings.ui.models

import com.wangzan101.ultronpro.core.model.ListFailure
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.core.model.ModelListResult
import com.wangzan101.ultronpro.settings.BaseUrlUpdate
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.accountSession
import com.wangzan101.ultronpro.settings.addProviderKey
import com.wangzan101.ultronpro.settings.chatGptSession
import com.wangzan101.ultronpro.settings.configById
import com.wangzan101.ultronpro.settings.hasKey
import com.wangzan101.ultronpro.settings.listModels
import com.wangzan101.ultronpro.settings.rememberModels
import com.wangzan101.ultronpro.settings.reactivateProviderKeys
import com.wangzan101.ultronpro.settings.removeProvider
import com.wangzan101.ultronpro.settings.removeProviderKey
import com.wangzan101.ultronpro.settings.setProviderNickname
import com.wangzan101.ultronpro.settings.signOutAccount
import com.wangzan101.ultronpro.settings.signOutChatGpt
import com.wangzan101.ultronpro.settings.updateProviderBaseUrl
import com.wangzan101.ultronpro.settings.updateProviderKey
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.ultronpro.chat.ui.isActive

// Model Settings: Refresh List, Change Key, Remark and Remove Service
/** Change the remarks of this company (see [com.wangzan101.ultronpro.settings.Provider.nickname]); if it is empty, delete it. */
fun ModelSetupViewModel.renameProvider(providerId: String, nickname: String?) {
    store.setProviderNickname(providerId, nickname)
    sync()
}

/** Modify the interface address of this company on the spot; after the change, cancel the old list request and pull it again according to the new address. */
fun ModelSetupViewModel.updateBaseUrl(providerId: String, baseUrl: String): BaseUrlUpdate {
    val result = store.updateProviderBaseUrl(providerId, baseUrl)
    if (result == BaseUrlUpdate.Updated) {
        refreshJobs.remove(providerId)?.cancel()
        sync()
        refresh(providerId)
    }
    return result
}

/** Re-list and record the service provider ' s model; write down the reasons for failure. */
fun ModelSetupViewModel.refresh(providerId: String) {
    val p = store.provider(providerId) ?: return
    if (refreshJobs[providerId]?.isActive == true) return
    _state.update { it.copy(listing = it.listing + (providerId to ListState.Running)) }
    refreshJobs[providerId] = scope.launch {
        val r = listSafely { store.listModels(p) }
        val models: List<ListedModel>? = when (r) {
            is ModelListResult.Ok -> r.models
            is ModelListResult.Failed -> if (r.reason == ListFailure.NotSupported) emptyList() else null
        }
        if (models != null) withContext(io) { store.rememberModels(p.id, models) }
        val after = if (r is ModelListResult.Failed && models == null) ListState.Failed(listMessage(r)) else ListState.Idle
        _state.update { snapshot(it.copy(listing = it.listing + (providerId to after))) }
    }
}

/** When the selection page and service provider page are opened: the service providers that have not yet been remembered are listed once. */
fun ModelSetupViewModel.ensureListed() {
    _state.value.providers.filter { it.models == null && _state.value.listing[it.id] == null && listable(it) }.forEach { refresh(it.id) }
}

/** If you log out, the model cannot be listed. Please log in again. */
internal fun ModelSetupViewModel.listable(p: Provider) = if (p.signIn != null) store.hasKey(p.id) else when (p.kind) {
    ProviderConfig.Kind.ChatGpt -> store.chatGptSession(p.id)?.signedIn == true
    ProviderConfig.Kind.Xai -> store.accountSession(p.id)?.signedIn == true
    else -> true
}

/**
 * Change the Key, and then re-list the model with the new Key. Zero-width characters are removed first; newlines and other characters that cannot fit into the request header are not saved and the model is not listed.
 */
fun ModelSetupViewModel.changeKey(providerId: String, apiKey: String) {
    val k = headerKey(apiKey) ?: return
    if (k.isEmpty()) return
    scope.launch {
        try {
            withContext(io) { store.updateProviderKey(providerId, k) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

fun ModelSetupViewModel.addProviderKey(providerId: String, apiKey: String) {
    val k = headerKey(apiKey) ?: return
    if (k.isEmpty()) return
    scope.launch {
        try {
            withContext(io) { store.addProviderKey(providerId, k) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

fun ModelSetupViewModel.removeProviderKey(providerId: String, keyToRemove: String) {
    scope.launch {
        try {
            withContext(io) { store.removeProviderKey(providerId, keyToRemove) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(listing = it.listing + (providerId to ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        refreshJobs.remove(providerId)?.cancel()
        refresh(providerId)
        sync()
    }
}

/** Let this Key that has been rejected by the upstream re-participate in the rotation: do not send a request immediately, and try again when it is their turn; the status in the pool changes, and the interface is updated accordingly. */
fun ModelSetupViewModel.reactivateProviderKeys(providerId: String) {
    store.reactivateProviderKeys(providerId)
    sync()
}

/** Preview the speech model capability reference under its name before deleting the service provider; rely on it to clarify the impact of deleting the panel. */
fun ModelSetupViewModel.providerVoiceUsage(providerId: String): List<com.wangzan101.ultronpro.voice.model.VoiceModelRef> =
    voiceAccounts?.providerVoiceUsage(providerId) ?: emptyList()

/** Delete the service provider and its Key; use its purpose to return to the default, and clear the voice model that relies on it. */
fun ModelSetupViewModel.removeProvider(providerId: String) {
    scope.launch {
        withContext(io) {
            // For ChatGPT, log out and log in on the server first, and then delete it.
            when (store.provider(providerId)?.kind) {
                ProviderConfig.Kind.ChatGpt -> store.signOutChatGpt(providerId)
                ProviderConfig.Kind.Xai -> store.signOutAccount(providerId)
                else -> Unit
            }
            // Keys authorized by OpenRouter are deleted together with the service provider; Keys from OpenRouter need to be deleted by the user on the Keys page.
            store.removeProvider(providerId)
            voiceAccounts?.deleteProviderWithVoiceUsage(providerId) { store.configById(it) != null }
        }
        _state.update { snapshot(it.copy(listing = it.listing - providerId)) }
    }
}
