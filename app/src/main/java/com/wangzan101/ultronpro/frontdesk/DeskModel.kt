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
 * Front-end (chat and call) thinking model: build the custom/light/main model and its backup chain selected in "Call Mode".
 * If you select a light model but don't have it, return to the main model (and press the switch to attach the main model backup chain). Returns null if neither main model is configured or custom model is not matched.
 * Always wrap one layer [RetryingChatModel]: For temporary failures, retry on the same model, then switch to backup, following the same rules as the main task loop; Only one model was also retried.
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    /** Go through the final thinking level for each use (AI calls use [phoneEffortCap]); Custom models, master models, and light models all apply. */
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort, effortCap)
}

/**
 * AI call thinking mode: The other party waits online, and after a single reply, they think for several seconds and the silence drops. Slower than low (including those without settings or default by service provider)
 * All requests are set to low, so none / minimal / low is immobile; When the model doesn't recognize LOW, it still doesn't have gears.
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
    // Custom models are still built according to the global master model's gear level (without dialogue with the user's chosen gear); Press the upper limit when there is a speed limit
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    return when (selections.think) {
        ThinkModel.Own -> {
            // The main candidate in the old directory may have been deleted and skipped like a dead backup.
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
