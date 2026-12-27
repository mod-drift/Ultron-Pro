package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.KeyLedger
import com.wangzan101.ultronpro.core.model.KeyPoolManager
import kotlinx.coroutines.flow.StateFlow

// Service provider storage: API Key addition, deletion, rotation, and quota connections
/** All configuration keys (KeyPool) of the service provider. */
fun ProviderStore.providerKeys(providerId: String): List<String> {
    val raw = providerKey(providerId) ?: return emptyList()
    return KeyPoolManager.shared.parseKeys(raw)
}

/** Add a new key to the service provider's key pool. */
fun ProviderStore.addProviderKey(providerId: String, newKey: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val added = KeyPoolManager.shared.parseKeys(newKey)
        val combined = (current + added).distinct()
        setKey(providerId, combined.joinToString(", "))
    }
}

/** Remove the specified key from the service provider key pool. */
fun ProviderStore.removeProviderKey(providerId: String, keyToRemove: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val remaining = current.filterNot { it == keyToRemove }
        setKey(providerId, remaining.joinToString(", "))
    }
}

/** Currently active and available keys from the service provider (prioritize automatic polling from KeyPool to avoid throttling keys). */
fun ProviderStore.activeApiKey(providerId: String): String? {
    val raw = providerKey(providerId) ?: return null
    KeyPoolManager.shared.register(providerId, raw)
    return KeyPoolManager.shared.getActiveKey(providerId) ?: providerKeys(providerId).firstOrNull()
}

/**
 * Each request immediately takes one key and hands it to the pool for rotation: if there are available keys in the pool, all will return to the first one when cooled down or depleted, and the error will be realized.
 * If the upstream player rejects this round (see [com.wangzan101.ultronpro.core.model.keyRejectionOf]), it records according to status (429 cooldown, 401/403 exhausted).
 * If successful, it is restored to usable status (dropping back to the previously marked hand also counts). Null when the key is not saved.
 * Dialogue models and the ability to avoid dialogue (images, reading aloud, video, decision-making, search grounding) all obtain keys here, so as not to send out entire strings connected by commas or line breaks as one.
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        keyLedger = KeyPoolManager.shared.ledger(providerId),
    )
}

/** A single request rotates two keys in the key pool: one key is now taken and the other used is recorded (rejected cooldown/exhausted, restored after successful use). */
class ProviderKeyRotation(
    val nextKey: () -> String?,
    val keyLedger: KeyLedger,
)

/** This model configures the key of the service provider. Dynamically prioritize returning healthy active keys from the KeyPool. */
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** Service provider's Key original. If it cannot be unlocked (for example, the keybank is cleared by the system), it is assumed there is no Key. */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/** Only to obtain a key for the service provider configuration that still matches this quota query; When storing multiple skewers, only one skewer from the pool is taken; the entire skewer cannot be sent as one. */
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKeys(provider.id).firstOrNull() else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** This service provider has a key saved but not (local service can be omitted). */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

/**
 * Keys in each provider's pool that have been rejected by upstream (401/403) and no longer participate in rotation in this run (service provider ID → rejected Key);
 * After resaving or re-enabling the key for this house, it will no longer exist. See [KeyPoolManager.rejected].
 */
val ProviderStore.rejectedProviderKeys: StateFlow<Map<String, Set<String>>> get() = KeyPoolManager.shared.rejected

/** Re-enter the rotation of the key that the service provider had previously rejected. */
fun ProviderStore.reactivateProviderKeys(providerId: String) = KeyPoolManager.shared.reactivate(providerId)

internal fun ProviderStore.setKey(providerId: String, apiKey: String) {
    keys = if (apiKey.isEmpty()) keys - providerId else keys + (providerId to encode(cipher.encrypt(apiKey.toByteArray())))
    writeAtomically(keyFile, keysJson())
    val revisions = _providerKeyRevisions.value
    _providerKeyRevisions.value = revisions + (providerId to ((revisions[providerId] ?: 0L) + 1))
    KeyPoolManager.shared.register(providerId, apiKey)
}

/** Replace a service provider's key (all models below it use this one). */
fun ProviderStore.updateProviderKey(providerId: String, apiKey: String) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, apiKey)
    }
}
