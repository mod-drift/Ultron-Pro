package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.ReasoningOptions
import com.wangzan101.ultronpro.settings.configFor
import com.wangzan101.ultronpro.settings.effectiveRoles
import com.wangzan101.ultronpro.settings.listedOf
import com.wangzan101.ultronpro.settings.groupUsable
import com.wangzan101.ultronpro.settings.usableMainChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** An item in the Dialog Page's Model panel; [choice] Only specific configurations or model groups are allowed. */
data class MainModelOption(
    val choice: ModelChoice,
    val title: String,
    val subtitle: String? = null,
    val group: Boolean = false,
    val memberCount: Int = 0,
)

/** Display status of chips; Expired [override] is reserved for recovery/auditing, and [label] shows actual rollbacks. */
data class MainModelUi(
    val available: Boolean = false,
    val override: ModelChoice? = null,
    val label: String? = null,
    val group: Boolean = false,
    val fallback: Boolean = false,
    val globalLabel: String? = null,
    val options: List<MainModelOption> = emptyList(),
    /** This conversation is a reflection mode chosen by oneself; null follows the global [globalEffort] (also not specified when null). */
    val effort: String? = null,
    val globalEffort: String? = null,
    /** The current selectable main model level; Empty means the model does not consider the gear level; the "+" panel does not show this line. */
    val efforts: List<String> = emptyList(),
)

interface MainModelCatalog {
    val changes: Flow<Unit>
    fun options(): List<MainModelOption>
    fun usable(choice: ModelChoice?): ModelChoice?
    fun label(choice: ModelChoice): String?
    fun globalLabel(): String?
    fun isGroup(choice: ModelChoice): Boolean
    /** The thinking level you can choose when using [choice] (null for the global master model) in a dialogue is the same as the one set for the page master model. */
    fun reasoningLevels(choice: ModelChoice?): List<String> = emptyList()
    /** The main model's thinking level in the global settings; Not specified as null. */
    fun globalReasoningEffort(): String? = null
}

/** Read-only directory of the global ProviderStore; Any changes in configuration, group, or role notify the current conversation to recalculate. */
class ProviderMainModelCatalog(private val store: ProviderStore) : MainModelCatalog {
    override val changes: Flow<Unit> =
        combine(store.providers, store.configs, store.groups, store.roles) { _, _, _, _ -> }

    override fun options(): List<MainModelOption> {
        val providerOrder = store.providers.value.withIndex().associate { (i, p) -> p.id to i }
        val groups = store.groups.value
            .filter { store.groupUsable(it, ModelRole.Main) }
            .sortedBy { it.name }
            .map { MainModelOption(ModelChoice.Group(it.id), it.name, group = true, memberCount = it.enabledMembers.size) }
        val models = store.configs.value
            .filter { cfg -> store.usableMainChoice(ModelChoice.Model(cfg.id)) != null }
            .sortedWith(compareBy(
                { providerOrder[it.providerId] ?: Int.MAX_VALUE },
                { if (it.capabilities.toolCalls) 0 else 1 },
                { it.model },
            ))
            .map { cfg -> MainModelOption(ModelChoice.Model(cfg.id), cfg.model, store.provider(cfg.providerId)?.name) }
        return groups + models
    }

    override fun usable(choice: ModelChoice?): ModelChoice? = store.usableMainChoice(choice)

    override fun label(choice: ModelChoice): String? = when (choice) {
        is ModelChoice.Model -> store.configs.value.firstOrNull { it.id == choice.configId }?.model
        is ModelChoice.Group -> store.groups.value.firstOrNull { it.id == choice.groupId }?.name
    }

    override fun globalLabel(): String? {
        val roles = store.roles.value
        roles.resolveGroup(ModelRole.Main)?.let { id ->
            store.groups.value.firstOrNull { it.id == id }?.name?.let { return it }
        }
        return roles.resolveConfig(ModelRole.Main)?.let { id -> store.configs.value.firstOrNull { it.id == id }?.model }
    }

    override fun isGroup(choice: ModelChoice): Boolean = choice is ModelChoice.Group

    override fun reasoningLevels(choice: ModelChoice?): List<String> {
        val cfg = store.configFor(ModelRole.Main, store.effectiveRoles(choice)) ?: return emptyList()
        return ReasoningOptions.of(cfg, store.listedOf(cfg))?.levels.orEmpty()
    }

    override fun globalReasoningEffort(): String? = store.roles.value.reasoningEffort(ModelRole.Main)
}
