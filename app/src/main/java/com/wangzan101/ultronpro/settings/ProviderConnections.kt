package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.ListedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Service provider storage: connection, memory model, authentication status and removal service provider
/**
 * Add or replace the model configuration with the same ID (the new one must be handed over to [choose], otherwise it will be deleted if no one uses it the next time it is read).
 * The configuration is linked to the service provider pointed by [ProviderConfig.providerId] (the interface type, address, and name are subject to the service provider);
 * If it is not pointed out or does not exist, just look for the corresponding service provider according to the interface type, address and name. If you cannot find it, create a new one.
 * [apiKey] is the Key of that service provider: null means no change, empty string means clear.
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
 * "Type and Save" is linked to a service provider: it is stored (name, type of interface, address, Key) and listed models.
 * If there is already a service provider with the same interface type, address and name, just update that one (change Key, change list) without adding it repeatedly.
 * When [apiKey] is null, the existing Key will not be changed. [verified] is the name of the model that was replied to during this trial call, recorded in [Provider.verifiedModels];
 * [typed] is manually filled in by the user and recorded in [Provider.typedModels].
 * [signIn] is the origin of the Key (see [Provider.signIn]): the Key filled in by the user is null, and the authorized key is the mark of that company.
 * The two sources are from different service providers (addresses and names are not merged): authorization will not delete the Key filled in by the user, and only the authorized one will be deleted when logging out.
 * [untested] means the user skipped the test and saved it directly (see [Provider.savedUntested]): not a single model was listed, and no attempt was made to call it.
 * There is already this one, and it has been listed as a model or verified as outdated, it will not be re-marked as untested because of this parameter.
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
        // No list exists when skipping the test: this house has previously set a list, do not use an empty table to cover the list that already exists
        val listed = if (untested && models.isEmpty()) found.models ?: models else models
        val p = found.copy(
            models = listed, sessionHeader = sessionHeader,
            verifiedModels = found.verifiedModels + verified, typedModels = found.typedModels + typed,
            // No tests, no verified models, no listings, no "no" tests; all other cases are measured
            savedUntested = untested && verified.isEmpty() && found.verifiedModels.isEmpty() && listed.isEmpty(),
            // This time, the note is not filled in; the note is not involved in the search for the same family (see [Provider.nickname])
            nickname = Provider.cleanNickname(nickname) ?: found.nickname,
        )
        _providers.value = _providers.value.map { if (it.id == p.id) p else it }
        repairUnavailableReasoningEfforts()
        if (apiKey != null) setKey(p.id, apiKey)
        writeConfig()
        return p
    }
}

/** Change the remark of this company (see [Provider.nickname]); if it is empty, the remark will be removed. Just like other changes, modify and write the same configuration file in the lock. */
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
 * Is it possible to change the interface address on the spot: The service provider (ChatGPT, xAI, OAuth login such as OpenRouter) whose account is authorized to log in is managed by the login process and cannot be changed.
 * Whether [updateProviderBaseUrl] and the address line of the details page can be clicked only depends on this point.
 */
val Provider.canEditBaseUrl: Boolean
    get() = kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && signIn == null

/**
 * Modify the interface address of the saved service provider in place; retain the service provider id, key pool, model selection, backup chain, model group and model-level settings,
 * Synchronously clear the single-model endpoint bound to the old cache model entry, and recalculate the default session header according to the new address.
 *For service providers whose address cannot be changed, see [canEditBaseUrl].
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

/** The last model listed by the service provider is written down. The list shows that "no tests" are no longer valid (the one that skips the test to remove the tags). */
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
 * Note that [model] was responded to on this test call (see [Provider.verifiedModels]).
 * The test means that "no tests" are off the hook, skipping the test and the family that's in the store, and clearing the markers here -- the model is already there
 * [Provider.verifiedModels] must also be cleared and cannot be returned directly.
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

/** Note down the [model] manually filled in by the user (see [Provider.typedModels]). */
fun ProviderStore.markTyped(providerId: String, model: String) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        if (model in p.typedModels) return
        _providers.value = _providers.value.map { if (it.id == providerId) it.copy(typedModels = it.typedModels + model) else it }
        writeConfig()
    }
}

/**
 * Delete a service provider: the model configuration and Key under it are deleted together. Use its purpose to return to the default (the main model becomes unselected, not used for viewing pictures, and the main model is used lightly);
 * The interface has explained which uses need to be re-selected before deleting. What was deleted was ChatGPT, and the registered client_id was also forgotten (the local identity remained):
 * You can change your account by logging in and re-registering next time.
 */
fun ProviderStore.removeProvider(providerId: String) {
    synchronized(this) {
        if (provider(providerId)?.kind == ProviderConfig.Kind.ChatGpt) {
            writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", chatGptRegistration().first) }.toString())
        }
        _providers.value = _providers.value.filterNot { it.id == providerId }
        val gone = _configs.value.filter { it.providerId == providerId }.map { it.id }.toSet()
        _configs.value = _configs.value.filterNot { it.providerId == providerId }
        // The group lost the members; the missing group was deleted and its use returned to default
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
