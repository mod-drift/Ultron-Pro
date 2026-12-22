package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.core.agent.RetryingChatModel
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.ModelRole
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.effectiveRoles
import com.wangzan101.ultronpro.settings.lightFallbackChain
import com.wangzan101.ultronpro.settings.mainFallbackChain
import com.wangzan101.ultronpro.settings.mainProviderId
import com.wangzan101.ultronpro.settings.primaryModelFor
import com.wangzan101.ultronpro.settings.untestedMainProvider
import com.wangzan101.ultronpro.settings.usableMainChoice
import com.wangzan101.ultronpro.settings.visionFallbackChain

/** Immutable model routing for a task; any changes in settings or dialog overrides after the task starts will not change this instance. */
data class TaskModelSnapshot(
    val main: ChatModel?,
    val light: ChatModel?,
    val vision: ChatModel?,
    val mainFallbacks: List<ChatModel> = emptyList(),
    val lightFallbacks: List<ChatModel> = emptyList(),
    val visionFallbacks: List<ChatModel> = emptyList(),
    val retestProvider: Provider? = null,
    val routeLightSeparately: Boolean = true,
    val conversationChoice: ModelChoice? = null,
) {
    /**
     * The model used for one-time calls outside the main task loop (title creation, ending explanation, ending determination, memory retrieval...): comes with a backup chain and retry for this purpose,
     * The same set as [com.wangzan101.ultronpro.settings.modelFor]. The main loop manages backup by itself, using [main] / [light] itself.
     */
    val oneShotMain: ChatModel? get() = main?.let { RetryingChatModel(listOf(it) + mainFallbacks) }
    val oneShotLight: ChatModel? get() = light?.let { RetryingChatModel(listOf(it) + lightFallbacks) }

    companion object {
        /** Resolve the complete route once within the same ProviderStore lock to avoid setting the write to create a half-new and half-old snapshot. */
        fun capture(
            store: ProviderStore,
            session: ModelSession,
            mainOverride: ModelChoice? = null,
            mainEffort: String? = null,
        ): TaskModelSnapshot =
            synchronized(store) {
                val choices = store.effectiveRoles(mainOverride, mainEffort)
                val mainFallbacks = store.mainFallbackChain(session, mainOverride, mainEffort)
                TaskModelSnapshot(
                    main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort),
                    light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort),
                    vision = store.primaryModelFor(ModelRole.Vision, session, mainOverride, mainEffort),
                    mainFallbacks = mainFallbacks.toList(),
                    lightFallbacks = store.lightFallbackChain(session, mainOverride, mainEffort).toList(),
                    visionFallbacks = store.visionFallbackChain(session, mainOverride, mainEffort).toList(),
                    retestProvider = store.untestedMainProvider(mainOverride),
                    routeLightSeparately = !choices.sameModel(ModelRole.Main, ModelRole.Light),
                    conversationChoice = store.usableMainChoice(mainOverride),
                )
            }
    }
}
