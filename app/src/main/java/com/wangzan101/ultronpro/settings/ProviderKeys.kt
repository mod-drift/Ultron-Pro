package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.KeyLedger
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import kotlinx.coroutines.flow.StateFlow

// Service provider storage: API Key additions, deletions, rotations and lines of connection
/** All configuration keys (KeyPool) of the service provider. */
fun ProviderStore.providerKeys(providerId: String): List<String> {
    val raw = providerKey(providerId) ?: return emptyList()
    return KeyPoolManager.shared.parseKeys(raw)
}

/** Adds a new key to the service provider's key pool. */
fun ProviderStore.addProviderKey(providerId: String, newKey: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val added = KeyPoolManager.shared.parseKeys(newKey)
        val combined = (current + added).distinct()
        setKey(providerId, combined.joinToString(", "))
    }
}

/** Removes the specified key from the service provider key pool. */
fun ProviderStore.removeProviderKey(providerId: String, keyToRemove: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val remaining = current.filterNot { it == keyToRemove }
        setKey(providerId, remaining.joinToString(", "))
    }
}

/** The currently active and available keys of the service provider (automatic polling from the KeyPool is given priority to avoid current-limiting keys). */
fun ProviderStore.activeApiKey(providerId: String): String? {
    val raw = providerKey(providerId) ?: return null
    KeyPoolManager.shared.register(providerId, raw)
    return KeyPoolManager.shared.getActiveKey(providerId) ?: providerKeys(providerId).firstOrNull()
}

/**
 * Each time a request is made, a key is taken and handed over to the pool for rotation: if there are available keys in the pool, give them to the one in the pool, and all keys will be returned to the first key when cooled down/exhausted and an error will be reported truthfully.
 * When the upstream rejects this key (see [com.wangzan101.ultronpro.core.model.keyRejectionOf]), it will be recorded according to the status (429 cooling, 401/403 exhaustion),
 * Restore it to usable if used successfully (falling it back to the marked one counts). It is null when the Key is not saved.
 * The dialogue model and non-dialogue capabilities (pictures, reading aloud, video, decision-making, search grounding) all get the key here, so as not to send out the entire string connected by commas/line breaks as one.
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        keyLedger = KeyPoolManager.shared.ledger(providerId),
    )
}

/** There are two ways to use a key pool rotation in one request: a key is now taken, and accounting for each used key (rejected to cool down/exhausted, and restored to use after successful use). */
class ProviderKeyRotation(
    val nextKey: () -> String?,
    val keyLedger: KeyLedger,
)

/** This model configures the Key of the service provider it belongs to. Dynamically prioritize returning healthy active keys from the KeyPool. */
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** The original text of the service provider’s Key. If it cannot be unlocked (for example, the keystore is cleared by the system), it is treated as if there is no Key. */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/** Only configure the key for the service provider that still matches the quota query; when there are multiple keys, only one key from the pool will be taken, and the entire string cannot be sent out as one key. */
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKeys(provider.id).firstOrNull() else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** This service provider has saved Key or not (you can leave it blank for local services). */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

/**
 * Keys in each service provider pool that have been rejected by upstream (401/403) and will no longer participate in rotation in this run (service provider id → rejected Key);
 * Re-save this Key or re-enable it and it will no longer exist. See [KeyPoolManager.rejected].
 */
val ProviderStore.rejectedProviderKeys: StateFlow<Map<String, Set<String>>> get() = KeyPoolManager.shared.rejected

/** Let the rejected Key of this service provider participate in the rotation again. */
fun ProviderStore.reactivateProviderKeys(providerId: String) = KeyPoolManager.shared.reactivate(providerId)

internal fun ProviderStore.setKey(providerId: String, apiKey: String) {
    keys = if (apiKey.isEmpty()) keys - providerId else keys + (providerId to encode(cipher.encrypt(apiKey.toByteArray())))
    writeAtomically(keyFile, keysJson())
    val revisions = _providerKeyRevisions.value
    _providerKeyRevisions.value = revisions + (providerId to ((revisions[providerId] ?: 0L) + 1))
    KeyPoolManager.shared.register(providerId, apiKey)
}

/** Replace the Key of a service provider (all models below it use this one). */
fun ProviderStore.updateProviderKey(providerId: String, apiKey: String) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, apiKey)
    }
}
