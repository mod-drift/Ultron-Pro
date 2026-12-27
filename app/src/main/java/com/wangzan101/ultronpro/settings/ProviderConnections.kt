package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.ListedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Service provider storage: connect, remember the model, verify status, and remove the service provider
/**
 * Add or replace model configurations with the same ID (new ones must be handed over to [choose], otherwise they will be deleted the next time no one uses them).
 * Configure the service provider referred to by [ProviderConfig.providerId] (interface type, address, and name are based on the provider);
 * If there is no specified or the specified one does not exist, search for the corresponding service provider by interface type, address, and name, but if you can't find one, create a new one.
 * [apiKey] is the service provider's Key:null meaning no changes, and an empty string means clearing.
 */
fun ProviderStore.save(cfg: ProviderConfig, apiKey: String?) {
    synchronized(this) {
        val p = provider(cfg.providerId) ?: findOrAddProvider(ProviderConnection.displayName(cfg), cfg.kind, cfg.baseUrl)
        val attached = cfg.copy(providerId = p.id, kind = p.kind, baseUrl = p.baseUrl, name = p.name)
        val list = _configs.value
        val i = list.indexOfFirst { it.id == cfg.id }
        if (attached.id in _roles.value.referenced && !attached.canUseForChat()) {
            require(list.getOrNull(i)?.let { it.providerId == p.id && it.model == attached.model } == true)
        }
        _configs.value = if (i >= 0) list.toMutableList().also { it[i] = attached } else list + attached
        if (apiKey != null) setKey(p.id, apiKey)
        writeConfig()
    }
}

/**
 * "Test and Save" connects to a service provider: save it (name, interface type, address, key) and the listed model.
 * If a service provider already has the same interface type, address, and name, update the one (change Key, change list), and do not add duplicates.
 * [apiKey] does not modify existing keys when set to null. [verified] is the model name that received the response from this trial call, recorded as [Provider.verifiedModels];
 * [typed] is manually filled in by the user, recorded as [Provider.typedModels].
 * [signIn] is the origin of the Key (see [Provider.signIn]): if the user fills in the Key, it is null; if the authorization is provided, it is the company's tag.
 * Both origins are different service providers (addresses and names are the same but not combined): authorization does not override the keys entered by the user, and logging in only deletes the authorized one.
 * [untested] is truly saved by the user skipping tests (see [Provider.savedUntested]): not a single model is listed, nor is it attempted to call it.
 * If this company already exists, and it has listed models or verified outdated data, it won't be re-marked as untested just because of this parameter.
 */
fun ProviderStore.connect(
    name: String, kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, models: List<ListedModel>,
    sessionHeader: String? = ProviderPresets.forBaseUrl(baseUrl)?.sessionHeader,
    verified: Set<String> = emptySet(),
    signIn: String? = null,
    typed: Set<String> = emptySet(),
    untested: Boolean = false,
    nickname: String? = null,
): Provider {
    return synchronized(this) {
        val found = findOrAddProvider(name, kind, baseUrl, signIn)
        // When skipping tests, there are no lists to save: keep the previously listed ones here; do not use empty tables to overwrite existing lists
        val listed = if (untested && models.isEmpty()) found.models ?: models else models
        val p = found.copy(
            models = listed, sessionHeader = sessionHeader,
            verifiedModels = found.verifiedModels + verified, typedModels = found.typedModels + typed,
            // If you didn't test this time, this company hasn't verified the model, or made a list, that's what 'hasn't been tested'; All other cases are considered measured
            savedUntested = untested && verified.isEmpty() && found.verifiedModels.isEmpty() && listed.isEmpty(),
            // This time, I left the original notes without filling in any notes; Note: Do not participate in searching for the same company (see [Provider.nickname])
            nickname = Provider.cleanNickname(nickname) ?: found.nickname,
        )
        _providers.value = _providers.value.map { if (it.id == p.id) p else it }
        repairUnavailableReasoningEfforts()
        if (apiKey != null) setKey(p.id, apiKey)
        writeConfig()
        return p
    }
}

/** Edit the note for this company (see [Provider.nickname]); Empty ones are those with no remarks removed. Just like other changes, modify and write the same configuration file in the lock. */
fun ProviderStore.setProviderNickname(providerId: String, nickname: String?) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        val clean = Provider.cleanNickname(nickname)
        if (p.nickname == clean) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(nickname = clean) else it
        }
        writeConfig()
    }
}

/**
 * Can this company change the interface address locally: The service provider authorized for login (such as ChatGPT, xAI, OAuth login, such as OpenRouter) is hosted by the login process and cannot be changed.
 * [updateProviderBaseUrl] and whether the address line on the detail page is clickable only depends on this point.
 */
val Provider.canEditBaseUrl: Boolean
    get() = kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && signIn == null

/**
 * Modify the interface address of the saved service provider locally; Retain provider IDs, key pools, model selection, backup chains, model groups, and model-level settings,
 * Synchronously clean up bound single model endpoints on old cache model entries and recalculate the preset session header to the new address.
 * For service providers that cannot change addresses, see [canEditBaseUrl].
 */
fun ProviderStore.updateProviderBaseUrl(providerId: String, rawBaseUrl: String): BaseUrlUpdate {
    val clean = Provider.cleanBaseUrl(rawBaseUrl) ?: return BaseUrlUpdate.Invalid
    return synchronized(this) {
        val current = provider(providerId) ?: return BaseUrlUpdate.Unsupported
        if (!current.canEditBaseUrl) return BaseUrlUpdate.Unsupported
        if (ProviderConnection.normalizeUrl(current.baseUrl) == clean) {
            return BaseUrlUpdate.Unchanged
        }
        val oldHost = current.baseUrl.trim().toHttpUrlOrNull()?.host
        val newHost = clean.toHttpUrlOrNull()?.host
        val updatedName = if (oldHost != null && newHost != null && current.name == oldHost) newHost else current.name
        val nextKey = ProviderConnection.keyOf(current.kind, clean, updatedName)
        if (_providers.value.any { it.id != providerId && it.key == nextKey && it.signIn == current.signIn }) {
            return BaseUrlUpdate.Duplicate
        }
        val updatedModels = current.models?.map { if (it.endpoint != null) it.copy(endpoint = null) else it }
        val updatedSessionHeader = ProviderPresets.forBaseUrl(clean)?.sessionHeader
        val updatedProvider = current.copy(
            baseUrl = clean,
            name = updatedName,
            models = updatedModels,
            sessionHeader = updatedSessionHeader,
        )
        val updatedProviders = _providers.value.map { if (it.id == providerId) updatedProvider else it }
        val updatedConfigs = _configs.value.map { c ->
            if (c.providerId == providerId) c.copy(baseUrl = clean, name = updatedName) else c
        }
        try {
            writeAtomically(configFile, configJson(providers = updatedProviders, configs = updatedConfigs))
        } catch (_: Exception) {
            return BaseUrlUpdate.SaveFailed
        }
        _providers.value = updatedProviders
        _configs.value = updatedConfigs
        health.clearProvider(providerId)
        BaseUrlUpdate.Updated
    }
}

/** Note the most recent model listed by the service provider. If it is listed, it means "not tested" no longer holds (skip the test and save the store here, clear the mark). */
fun ProviderStore.rememberModels(providerId: String, models: List<ListedModel>) {
    synchronized(this) {
        if (provider(providerId) == null) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(models = models, savedUntested = false) else it
        }
        repairUnavailableReasoningEfforts()
        writeConfig()
    }
}

/**
 * Record [model] getting a response during a trial call at this site (see [Provider.verifiedModels]).
 * If the test passes, it means "not tested" no longer holds. Skip the test and save the test and clear the marker here—this model was already there
 * [Provider.verifiedModels] must also be cleared; direct return is not allowed.
 */
fun ProviderStore.markVerified(providerId: String, model: String) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        if (model in p.verifiedModels && !p.savedUntested) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(verifiedModels = it.verifiedModels + model, savedUntested = false) else it
        }
        writeConfig()
    }
}

/** Note the [model] hand-filled by the user at this company (see [Provider.typedModels]). */
fun ProviderStore.markTyped(providerId: String, model: String) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        if (model in p.typedModels) return
        _providers.value = _providers.value.map { if (it.id == providerId) it.copy(typedModels = it.typedModels + model) else it }
        writeConfig()
    }
}

/**
 * Delete a service provider: delete the model configuration and Key together with it. Using it reverts to default (the main model is unselected, not used for diagrams, lightweight use of the main model);
 * Before deletion, the interface already indicates which uses should be reselected. The deleted ones are from ChatGPT, and the registered client_id are forgotten together (keep the local identifier):
 * Next time you log in and register again, you can switch to a new account.
 */
fun ProviderStore.removeProvider(providerId: String) {
    synchronized(this) {
        if (provider(providerId)?.kind == ProviderConfig.Kind.ChatGpt) {
            writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", chatGptRegistration().first) }.toString())
        }
        _providers.value = _providers.value.filterNot { it.id == providerId }
        val gone = _configs.value.filter { it.providerId == providerId }.map { it.id }.toSet()
        _configs.value = _configs.value.filterNot { it.providerId == providerId }
        // The group loses these members; Delete groups with no members and revert to default using their purpose
        _groups.value = _groups.value
            .map { g -> g.copy(members = g.members.filterNot { it.configId in gone }) }
            .filter { it.members.isNotEmpty() }
        repairGroupRoles()
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        if (providerId in keys) setKey(providerId, "")
        _providerKeyRevisions.value -= providerId
        writeConfig()
    }
}

internal fun ProviderStore.findOrAddProvider(name: String, kind: ProviderConfig.Kind, baseUrl: String, signIn: String? = null): Provider {
    val key = ProviderConnection.keyOf(kind, baseUrl, name)
    _providers.value.firstOrNull { it.key == key && it.signIn == signIn }?.let { return it }
    val p = Provider(newId(), name.trim(), kind, baseUrl.trim(), signIn = signIn)
    _providers.value = _providers.value + p
    return p
}
