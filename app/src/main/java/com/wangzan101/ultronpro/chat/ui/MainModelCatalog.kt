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

/** An item in the model panel of the dialog page; [choice] only allows specific configurations or model groups. */
data class MainModelOption(
    val choice: ModelChoice,
    val title: String,
    val subtitle: String? = null,
    val group: Boolean = false,
    val memberCount: Int = 0,
)

/** The display status of the chip; the expired [override] is reserved for recovery/auditing, and the [label] shows the actual fallback. */
data class MainModelUi(
    val available: Boolean = false,
    val override: ModelChoice? = null,
    val label: String? = null,
    val group: Boolean = false,
    val fallback: Boolean = false,
    val globalLabel: String? = null,
    val options: List<MainModelOption> = emptyList(),
    /** The thinking gear selected by yourself for this conversation; null follows the global [globalEffort] (also not specified when null). */
    val effort: String? = null,
    val globalEffort: String? = null,
    /** The current main model can select the slot; empty means that the model does not think about the slot, and the "+" panel does not exist in this line. */
    val efforts: List<String> = emptyList(),
)

interface MainModelCatalog {
    val changes: Flow<Unit>
    fun options(): List<MainModelOption>
    fun usable(choice: ModelChoice?): ModelChoice?
    fun label(choice: ModelChoice): String?
    fun globalLabel(): String?
    fun isGroup(choice: ModelChoice): Boolean
    /** The thinking gear that can be selected when using [choice] in the dialogue (null is the global main model) is the same as the one given when setting the page main model. */
    fun reasoningLevels(choice: ModelChoice?): List<String> = emptyList()
    /** The thinking gear of the main model in global settings; null if not specified. */
    fun globalReasoningEffort(): String? = null
}

/** Read-only directory of the global ProviderStore; any configuration, group or role changes notify the current conversation to be recalculated. */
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
