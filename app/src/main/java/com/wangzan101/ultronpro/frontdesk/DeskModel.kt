package com.wangzan101.ultronpro.frontdesk

import android.content.Context
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.agent.RetryingChatModel
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.effectiveRoles
import com.wangzan101.ultronpro.settings.fallbackChain
import com.wangzan101.ultronpro.settings.primaryModelFor
import com.wangzan101.ultronpro.settings.modelForRoleConfig
import com.wangzan101.ultronpro.voice.model.ThinkModel
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import com.wangzan101.ultronpro.voice.model.VoiceSelections

/**
 * The headline (chats and calls) is a reflection model: the self-determined / light / master model and its support chain, selected in the "Cell-Cell" mode.
 * When the light model is selected but not matched, return to the main model (and press the switch to bring up the main model backup chain). If the main model is not configured or the custom model is not configured, null is returned.
 * Always include one layer [RetryingChatModel]: If a temporary failure occurs, retry on the same model first, then switch to backup, and use the same set of rules as the main task cycle; retry only on one model.
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    /** Go through the last consideration level for each use (AI phone use [phoneEffortCap]); custom models, main models, and light models all take effect. */
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort, effortCap)
}

/**
 * AI: each other waits online, and a few seconds to respond. Slower slots than low (including no slots, defaults for walkers)
 * All requests are based on low, and none/minimal/low are already set; when the model does not recognize low, it still has no gear.
 */
val phoneEffortCap: (String?) -> String? = { effort -> if (effort in FAST_EFFORTS) effort else "low" }

private val FAST_EFFORTS = setOf("none", "minimal", "low")

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride, mainEffort, effortCap)
    return if (models.isEmpty()) null else RetryingChatModel(models)
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val useChain = selections.thinkUseFallbackChain
    // Custom model is built at the level of the master global model (no dialogue with the slot of its choice); upper limit when the upper slot is available
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    return when (selections.think) {
        ThinkModel.Own -> {
            // The main selection of the old directory may have been deleted and jumped as if it had been disabled.
            val backups = if (useChain) selections.thinkOwnFallbacks else emptyList()
            val ids = listOfNotNull(selections.thinkOwnConfigId) + backups
            ids.distinct().mapNotNull { store.modelForRoleConfig(ModelRole.Main, it, session, ownEffort) }
        }
        ThinkModel.Main -> {
            val primary = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
            if (!useChain) return listOf(primary)
            listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
        }
        ThinkModel.Light -> {
            val light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            if (light != null) {
                if (!useChain) return listOf(light)
                listOf(light) + store.fallbackChain(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            } else {
                val main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
                if (!useChain) return listOf(main)
                listOf(main) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
            }
        }
    }
}
