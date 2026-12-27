package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.OpenAiServiceTier
import kotlinx.serialization.json.add
import java.io.IOException

// Service provider storage: use selection, backup chains, model groups, and model settings
/**
 * Set a purpose: whatever users choose, regardless of ability tags. Select the specific model as the main model, mark the tool call tag as true (and define the tool at runtime);
 * If you don't change the markings in the image, select the current selection in [configFor] to push it out. Once it's replaced, just follow it back. Afterwards, the unused configurations were deleted.
 * Returns false when the configuration does not exist, the model name is empty, or this use does not accept this choice (see [RoleChoices.with]).
 */
fun ProviderStore.choose(role: ModelRole, choice: RoleChoice): Boolean {
    return synchronized(this) {
        if (choice is RoleChoice.Model && configById(choice.configId)?.canUseForChat() != true) return false
        if (choice is RoleChoice.Group && !groupUsable(choice.groupId, role)) return false
        val next = _roles.value.with(role, choice) ?: return false
        if (choice is RoleChoice.Model) {
            _configs.value = _configs.value.map { c ->
                if (c.id != choice.configId) c
                else if (role == ModelRole.Main) c.copy(capabilities = c.capabilities.copy(toolCalls = true))
                else c
            }
        }
        _roles.value = next
        dropMainFromFallbacks()
        prune()
        writeConfig()
        return true
    }
}

/**
 * Prepare the [1]]] under the service provider [providerId] into a single configuration (if none exist, create it as [[[2]]; The tool call tag is set to true, and it must be usable as the main model),
 * Returns the configuration ID; Not assigned for any purpose. The service provider does not have a return null.
 */
fun ProviderStore.ensureConfigId(providerId: String, model: String, caps: Capabilities): String? {
    return synchronized(this) {
        val p = provider(providerId) ?: return null
        val name = model.trim()
        if (name.isEmpty()) return null
        val existing = _configs.value.firstOrNull { it.providerId == p.id && it.model == name }
        if (existing != null) {
            if (!existing.capabilities.toolCalls) {
                _configs.value = _configs.value.map { c ->
                    if (c.id == existing.id) c.copy(capabilities = c.capabilities.copy(toolCalls = true)) else c
                }
                writeConfig()
            }
            return existing.id
        }
        val id = newId()
        save(ProviderConfig(id, p.kind, p.baseUrl, name, caps.copy(toolCalls = true), p.name, p.id), null)
        return id
    }
}

/** Characters who have infiltrated the backup chain have their own configurations cleared. */
internal fun ProviderStore.dropRoleFromFallbacks(role: ModelRole) {
    val roleId = _roles.value.resolve(role) ?: return
    val current = _roles.value.fallbacks(role)
    if (roleId !in current) return
    _roles.value = _roles.value.withFallbacks(role, current.filter { it != roleId })
}

internal fun ProviderStore.dropMainFromFallbacks() {
    dropRoleFromFallbacks(ModelRole.Main)
}

/** [[providerId] is the [model] the current main model (backup hand used to block when filling, MK-1 D1). */
fun ProviderStore.isMainModel(providerId: String, model: String): Boolean =
    configFor(ModelRole.Main)?.let { it.providerId == providerId && it.model == model } == true

/**
 * Change the [slot] bit of the designated role backup chain: [configId] is null, which removes this bit (the following bit is added earlier);
 * The configuration already in the chain moves to the target bit (no repeated slots); New configurations replace when there are empty target bits and continue at the end when the chain is not full
 * (If there is an empty slot in the middle, continue to connect without leaving any empty space.) Chain length [MAX_FALLBACKS].
 */
fun ProviderStore.setFallback(role: ModelRole, slot: Int, configId: String?): Boolean {
    return synchronized(this) {
        if (slot < 0 || slot >= MAX_FALLBACKS) return false
        if (configId != null && configById(configId)?.canUseForChat() != true) return false
        val current = _roles.value.fallbacks(role)
        val next = when {
            configId == null -> if (slot in current.indices) current.toMutableList().apply { removeAt(slot) } else return true
            configId in current -> {
                val rest = current.filter { it != configId }
                rest.toMutableList().apply { add(minOf(slot, rest.size), configId) }
            }
            slot in current.indices -> current.toMutableList().apply { this[slot] = configId }
            current.size < MAX_FALLBACKS -> current + configId
            else -> return false
        }
        if (next == current) return true
        _roles.value = _roles.value.withFallbacks(role, next)
        dropRoleFromFallbacks(role)
        prune()
        writeConfig()
        return true
    }
}

/**
 * Move position [from] in the backup chain to position [to], and the rest follow the original order of succession; If crossing the boundary, it is null, and returns to the original chain without moving.
 * Pure functions, [ProviderStore.moveFallback], voice backup chain (`VoiceFallbacks.moved`), and interface up/down shifts are all calculated accordingly.
 */
internal fun <T> movedFallbacks(chain: List<T>, from: Int, to: Int): List<T>? {
    if (from !in chain.indices || to !in chain.indices) return null
    if (from == to) return chain
    return chain.toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * In the [role] backup chain, move the [[[1]] bit to the [to] bit (up/down are two adjacent bits), and only change the chain for that purpose.
 * Returns false when crossing boundaries, no changes made; Just like [setFallback], modify and write the same configuration file in the lock.
 */
fun ProviderStore.moveFallback(role: ModelRole, from: Int, to: Int): Boolean {
    return synchronized(this) {
        val current = _roles.value.fallbacks(role)
        val next = movedFallbacks(current, from, to) ?: return false
        if (next == current) return true
        _roles.value = _roles.value.withFallbacks(role, next)
        writeConfig()
        return true
    }
}

/** This group; Does not exist as null. */
fun ProviderStore.group(id: String): ModelGroup? = _groups.value.firstOrNull { it.id == id }

/** This is used to bind groups; Null when the group is unbound or no longer exists. */
fun ProviderStore.groupFor(role: ModelRole): ModelGroup? = _roles.value.resolveGroup(role)?.let(::group)

/**
 * Can the group be selected by [role]: The main model requires all members to support the tool; for image viewing, at least one member must be able to view the image; lightweight and not mandatory.
 * Count as unavailable when the group is empty or when the configuration pointed to by the member no longer exists.
 */
fun ProviderStore.groupUsable(groupId: String, role: ModelRole): Boolean =
    group(groupId)?.let { groupUsable(it, role) } == true

/** Can a group be used for a specific purpose? The UI uses it to mark the group list. */
fun ProviderStore.groupUsable(group: ModelGroup, role: ModelRole): Boolean =
    group.usableFor(role) { id ->
        configById(id)?.let { cfg -> cfg.withEffectiveVision(provider(cfg.providerId)).capabilities }
    }

/**
 * Add or replace groups with the same ID. The configuration pointed to by the member must be present; The master model group must have full support for the tool, and at least one member of the group must be able to view the diagram.
 * Returns false if not met, does not modify existing groups.
 */
fun ProviderStore.saveGroup(group: ModelGroup): Boolean {
    return synchronized(this) {
        if (group.members.any { m -> _configs.value.none { it.id == m.configId } }) return false
        // Newly added members must have available model configurations; Items already in the group in the old settings are left to users to resolve in the service provider's details
        val before = group(group.id)?.members?.mapTo(hashSetOf()) { it.configId }.orEmpty()
        if (group.members.any { m -> m.configId !in before && configById(m.configId)?.canUseForChat() != true }) return false
        // Focus only on explicit binding roles; The "use the master model" in Vision/Light does not count as using this group itself, so it cannot be used to block storage
        val usedRoles = ModelRole.entries.filter { role -> (_roles.value[role] as? RoleChoice.Group)?.groupId == group.id }
        if (usedRoles.any { role -> !groupUsable(group, role) }) return false
        val i = _groups.value.indexOfFirst { it.id == group.id }
        _groups.value = if (i >= 0) _groups.value.toMutableList().also { it[i] = group } else _groups.value + group
        repairGroupRoles()
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        writeConfig()
        return true
    }
}

/** Delete a group; Use it as a master model/view image/lightweight to return to default. When no one else uses the member configuration, delete it together. */
fun ProviderStore.deleteGroup(groupId: String) {
    synchronized(this) {
        _groups.value = _groups.value.filterNot { it.id == groupId }
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        writeConfig()
    }
}

/** When creating groups or adding members: if the configuration of this model from this provider exists, it will be reused; if not, use [caps] to create a new one (no choice for use). */
fun ProviderStore.ensureConfig(providerId: String, model: String, caps: Capabilities): String? {
    return synchronized(this) {
        val p = provider(providerId) ?: return null
        if (model.isBlank()) return null
        _configs.value.firstOrNull { it.providerId == p.id && it.model == model }?.let { return it.id }
        val id = newId()
        save(ProviderConfig(id, p.kind, p.baseUrl, model, caps, p.name, p.id), null)
        return id
    }
}

internal fun ProviderStore.usableGroupIds(): Set<String> = _groups.value.filter { g ->
    g.enabledMembers.any { m -> _configs.value.any { it.id == m.configId } }
}.map { it.id }.toSet()

/** When a group loses members or changes abilities, explicitly binding it to it but no longer meeting the role's requirements reverts it to default. */
internal fun ProviderStore.repairGroupRoles() {
    var roles = _roles.value
    for (role in ModelRole.entries) {
        val choice = roles[role]
        if (choice !is RoleChoice.Group || groupUsable(choice.groupId, role)) continue
        roles = when (role) {
            ModelRole.Main -> roles.copy(main = null, mainGroup = null)
            ModelRole.Vision -> roles.copy(vision = RoleChoice.Off)
            ModelRole.Light -> roles.copy(light = RoleChoice.SameAsMain)
        }
    }
    _roles.value = roles
}

/** Only change this purpose; Unsupported protocols, uses following the master model, or lists of clearly unsupported tiers are not accepted. */
fun ProviderStore.setReasoningEffort(role: ModelRole, effort: String?): Boolean {
    return synchronized(this) {
        if (_roles.value[role] !is RoleChoice.Model && _roles.value[role] !is RoleChoice.Group) return false
        val cfgs = groupFor(role)?.enabledMembers?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } }
            ?: listOfNotNull(configFor(role))
        if (cfgs.isEmpty()) return false
        if (effort != null && cfgs.none { cfg ->
                val options = ReasoningOptions.of(cfg, listedOf(cfg))
                options != null && effort in options.levels
            }) return false
        _roles.value = _roles.value.copy(reasoningEfforts =
            if (effort == null) _roles.value.reasoningEfforts - role else _roles.value.reasoningEfforts + (role to effort))
        writeConfig()
        return true
    }
}

fun ProviderStore.setModelContext(configId: String, settings: ModelContextSettings): Boolean {
    return synchronized(this) {
        val cfg = _configs.value.firstOrNull { it.id == configId } ?: return false
        val p = provider(cfg.providerId) ?: return false
        if (!settings.validFor(cfg.capabilities.contextTokens)) return false
        val saved = if (settings == ModelContextSettings()) p.contextSettings - cfg.model
            else p.contextSettings + (cfg.model to settings)
        return saveProviderSettings(p.copy(contextSettings = saved))
    }
}

fun ProviderStore.setModelServiceTier(providerId: String, model: String, tier: OpenAiServiceTier?): Boolean {
    return synchronized(this) {
        val p = provider(providerId) ?: return false
        if (model.isBlank() || !p.supportsServiceTier(model)) return false
        val tiers = if (tier == null) p.serviceTiers - model else p.serviceTiers + (model to tier)
        return saveProviderSettings(p.copy(serviceTiers = tiers))
    }
}

internal fun ProviderStore.saveProviderSettings(p: Provider): Boolean {
    val updated = _providers.value.map { if (it.id == p.id) p else it }
    try {
        writeAtomically(configFile, configJson(updated))
    } catch (_: Exception) {
        return false
    }
    _providers.value = updated
    return true
}

/** Note the user's request for [model] to see the image (see [Provider.visionOverrides]); Returns false when the service provider does not exist. */
fun ProviderStore.setModelVision(providerId: String, model: String, sees: Boolean): Boolean {
    return synchronized(this) {
        val p = provider(providerId) ?: return false
        _providers.value = _providers.value.map { if (it.id == p.id) p.copy(visionOverrides = p.visionOverrides + (model to sees)) else it }
        repairGroupRoles()
        writeConfig()
        return true
    }
}

internal fun ProviderStore.saveRoleSelection(
    providers: List<Provider>, configs: List<ProviderConfig>, roles: RoleChoices, groups: List<ModelGroup> = _groups.value,
): Boolean {
    try {
        writeAtomically(configFile, configJson(providers, configs, roles, groups))
    } catch (_: IOException) {
        return false
    }
    _providers.value = providers
    _configs.value = configs
    _groups.value = groups
    _roles.value = roles
    return true
}

/** "Map-based positioning verified" for the model-viewing model (change in developer options); When using the main model to view the diagram, the configuration of the main model is changed. Do not move when the model is not viewed in the drawings. */
fun ProviderStore.setVisionGroundingVerified(verified: Boolean) {
    synchronized(this) {
        // When looking at the diagram, which item should be changed when the specific model is needed? This group (including "following the main model" to the main group) reorganizes all enabled members in the group
        val ids = _roles.value.resolveConfig(ModelRole.Vision)?.let { setOf(it) }
            ?: groupFor(ModelRole.Vision)?.enabledMembers?.map { it.configId }?.toSet()
            ?: return
        _configs.value = _configs.value.map { c ->
            if (c.id in ids) c.copy(capabilities = c.capabilities.copy(groundingVerified = verified)) else c
        }
        writeConfig()
    }
}
