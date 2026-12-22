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
 * Create a new text frontend for conversation [conversationId] based on the model in the current settings (the same one is used for the chat page and external entrance); it is null when there is no model.
 * A new one is created for each round (reply, report), so if the model is changed in the settings, the new one will be used in the next sentence.
 * [via] is which other AI the user is speaking through at the moment (external entry); it is null when speaking in ULTRON-PRO.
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
        // "Speech promised, but no work" check with light-weight models, and no time for the front desk
        judge = app.tasks.modelSnapshot(app, session, mainOverride).oneShotLight ?: model,
    )
}

/** The new dialogue received at the front desk will not be titled through the task, just press the first sentence to start it once; the lightweight model is first, the main model is the bottom, and the usage is recorded on this dialogue. */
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
