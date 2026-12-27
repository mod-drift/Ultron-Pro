package com.wangzan101.ultronpro.chat

import com.wangzan101.ultronpro.core.model.ModelGroup
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.RoleChoices
import com.wangzan101.ultronpro.settings.effectiveRoles

/**
 * The content to be displayed in the "Current Model" area of the usage panel: the display name of the main model and its related service provider (the balance is checked according to the service provider).
 */
data class CurrentModelAllowance(
    val modelLabel: String,
    val providers: List<Provider>,
)

/**
 * When the main model is a specific model, its model identifier is displayed (the same as the caliber of the model row in the settings, see [com.wangzan101.ultronpro.settings.ui.models.ModelsCopy.modelLine];
 * `ProviderConfig.name` In the configuration created by `use()`, it is the service provider name and cannot be used as a model name). The balance can only be checked by one service provider;
 * When it is a model group, the group name is displayed, and the balance is displayed according to the service provider that enables members to deduplicate. No main model, referenced configuration or service provider selected
 * When it is no longer there (the Key has been deleted, the configuration has been prune), null is returned, and the panel does not display this area.
 */
fun currentModelAllowance(
    roles: RoleChoices, configs: List<ProviderConfig>, groups: List<ModelGroup>, providers: List<Provider>,
): CurrentModelAllowance? {
    val configId = roles.resolveConfig(ModelRole.Main)
    if (configId != null) {
        val config = configs.firstOrNull { it.id == configId } ?: return null
        val provider = providers.firstOrNull { it.id == config.providerId } ?: return null
        return CurrentModelAllowance(config.model, listOf(provider))
    }
    val groupId = roles.resolveGroup(ModelRole.Main) ?: return null
    val group = groups.firstOrNull { it.id == groupId } ?: return null
    val used = group.enabledMembers
        .mapNotNull { member -> configs.firstOrNull { it.id == member.configId } }
        .mapNotNull { config -> providers.firstOrNull { it.id == config.providerId } }
        .distinctBy { it.id }
    if (group.name.isBlank() && used.isEmpty()) return null
    return CurrentModelAllowance(group.name, used)
}

/**
 * The main model of this dialogue at this moment: [mainOverride] is the choice saved by the dialogue itself (the main model entrance above the input box), which is the same as when the task is started.
 * Take the same analysis entrance (`ProviderStore.effectiveRoles`) - the model displayed in the panel must talk to this for the next task
 * The real usage is the same; when the selection is invalid (the configuration is deleted, the group is unavailable), it returns to the global main model.
 */
fun currentModelAllowance(store: ProviderStore, mainOverride: ModelChoice? = null): CurrentModelAllowance? =
    currentModelAllowance(store.effectiveRoles(mainOverride), store.configs.value, store.groups.value, store.providers.value)
