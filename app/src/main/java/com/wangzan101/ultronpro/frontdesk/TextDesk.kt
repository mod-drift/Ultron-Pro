package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.chat.ConversationTitler
import com.wangzan101.ultronpro.core.assembly.DeskToolIndex
import com.wangzan101.ultronpro.core.frontdesk.DeskBrain
import com.wangzan101.ultronpro.core.frontdesk.DeskPrompt
import com.wangzan101.ultronpro.core.frontdesk.DeskToolSet
import com.wangzan101.ultronpro.core.frontdesk.DeskTools
import com.wangzan101.ultronpro.core.frontdesk.LlmBrain
import com.wangzan101.ultronpro.core.model.ModelSession
import com.wangzan101.ultronpro.diag.UltronProLog
import com.wangzan101.ultronpro.i18n.AppLanguage
import com.wangzan101.ultronpro.settings.ModelChoice
import kotlinx.coroutines.withContext

/**
 * Create a new text forefront for the conversation [conversationId] in the current settings (use the same chat page and external entrance); Null when no model is assigned.
 * Each round (reply, report) is created anew, so the model is changed in the settings, and the next sentence uses the new one.
 * [via] is which other AI the user is speaking through at this moment (external entrance); In ULTRON-PRO, it is null.
 */
fun textDeskBrain(app: UltronProApp, conversationId: String, mainOverride: ModelChoice?, via: String? = null): DeskBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, app.conversations.runReasoningEffort(conversationId)) ?: return null
    return LlmBrain(
        model,
        DeskPrompt.user(spoken = false, persona = deskPersona(app), toolIndex = DeskToolIndex.text, via = via),
        DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
        background = app.desks.background(conversationId),
        log = { UltronProLog.w("UltronProDesk", it) },
        // For inspections where you promised but didn't start working, use a lightweight model; if not available, use the front desk's own
        judge = app.tasks.modelSnapshot(app, session, mainOverride).oneShotLight ?: model,
    )
}

/** New dialogues accepted at the front desk are titled without going through the quest side; start once by the first sentence; Lightweight models come first, main models come as backup, and usage is recorded in this conversation. */
suspend fun titleDeskConversation(app: UltronProApp, conversationId: String, first: String) {
    val conversations = app.conversations
    withContext(conversations.meter(conversationId)) {
        ConversationTitler.ensure(conversations, conversationId, first, {
            val models = app.tasks.modelSnapshot(session = ModelSession.of(conversationId), context = app,
                mainOverride = conversations.settings(conversationId).main)
            listOfNotNull(models.oneShotLight, models.oneShotMain)
        }, language = AppLanguage.resolved(app).tag)
    }
}
