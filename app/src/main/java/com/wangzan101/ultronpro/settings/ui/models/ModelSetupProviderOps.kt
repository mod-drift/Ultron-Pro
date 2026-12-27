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

// Model settings: refresh the list, change keys, change notes, and remove service providers
/** Edit the note for this company (see [com.wangzan101.ultronpro.settings.Provider.nickname]); Empty ones are removed. */
fun ModelSetupViewModel.renameProvider(providerId: String, nickname: String?) {
    store.setProviderNickname(providerId, nickname)
    sync()
}

/** Modify the interface address of this company on the spot; After modification, cancel the old list request and re-pull it to the new address. */
fun ModelSetupViewModel.updateBaseUrl(providerId: String, baseUrl: String): BaseUrlUpdate {
    val result = store.updateProviderBaseUrl(providerId, baseUrl)
    if (result == BaseUrlUpdate.Updated) {
        refreshJobs.remove(providerId)?.cancel()
        sync()
        refresh(providerId)
    }
    return result
}

/** Relist and record the model of this service provider; Record the reason when it fails. */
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

/** When opening the selection page or provider page: I haven't remembered the list of service providers once. */
fun ModelSetupViewModel.ensureListed() {
    _state.value.providers.filter { it.models == null && _state.value.listing[it.id] == null && listable(it) }.forEach { refresh(it.id) }
}

/** After logging out, the model cannot be listed; wait until logging in again. */
internal fun ModelSetupViewModel.listable(p: Provider) = if (p.signIn != null) store.hasKey(p.id) else when (p.kind) {
    ProviderConfig.Kind.ChatGpt -> store.chatGptSession(p.id)?.signedIn == true
    ProviderConfig.Kind.Xai -> store.accountSession(p.id)?.signedIn == true
    else -> true
}

/**
 * Change the Key, then relist the model with the new Key. Remove the zero width first; Line breaks and other characters that cannot fit into the request header are not saved or the model is not listed.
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

/** Bring back the key that was rejected by upstream to rotate: don't request immediately, try again when it's their turn; The status in the pool changed, and the interface updated accordingly. */
fun ModelSetupViewModel.reactivateProviderKeys(providerId: String) {
    store.reactivateProviderKeys(providerId)
    sync()
}

/** Preview the voice model capability references under the service provider's name before deletion; Delete the panel to clarify the impact. */
fun ModelSetupViewModel.providerVoiceUsage(providerId: String): List<com.wangzan101.ultronpro.voice.model.VoiceModelRef> =
    voiceAccounts?.providerVoiceUsage(providerId) ?: emptyList()

/** Delete the service provider and its Key; Revert to default using its purpose, and eliminate all voice models that depend on it. */
fun ModelSetupViewModel.removeProvider(providerId: String) {
    scope.launch {
        withContext(io) {
            // For ChatGPT, first log out of the server and then delete it
            when (store.provider(providerId)?.kind) {
                ProviderConfig.Kind.ChatGpt -> store.signOutChatGpt(providerId)
                ProviderConfig.Kind.Xai -> store.signOutAccount(providerId)
                else -> Unit
            }
            // Keys authorized by OpenRouter are deleted along with the service provider; The key on the OpenRouter side must be deleted by the user themselves on the Keys page
            store.removeProvider(providerId)
            voiceAccounts?.deleteProviderWithVoiceUsage(providerId) { store.configById(it) != null }
        }
        _state.update { snapshot(it.copy(listing = it.listing - providerId)) }
    }
}
