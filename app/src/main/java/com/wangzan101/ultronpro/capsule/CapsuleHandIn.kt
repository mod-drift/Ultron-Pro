package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.chat.UserScreenSend
import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import kotlinx.coroutines.launch

/**
 * The other sentence from the other side (the default digital assistant) is [words], which is the same as the current screen, KK0KL: which is sent to the "send screen" on the capsule, and the conversation in the card that [expand] will be opening
 * When free, continue the conversation the user is currently in (see [loadIdle]); then the card will follow that conversation to see the answer. When that card has no input box (requiring you to take over and agree),
 * Send the idle card to the next conversation. Even when the capsule is closed, it is still issued (which card to choose only depends on the task status, not whether the capsule is displayed or not).
 * If it is not sent during teaching, it will prompt a sentence and return false; after sending it, use this sentence to give it to whoever adjusts it [sent]. It is called in the main thread and runs in the coroutine of the capsule (it will not be interrupted when the assistant panel is closed).
 */
internal fun CapsuleController.handIn(shot: CapturedScreen?, words: String, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    scope.launch {
        val chat = loadIdle()
        val card = CapsuleCards.of(model.cardRuns(), follow, chat)
        val input = card?.let(CapsuleCards::input)?.kind
        val (target, kind) = if (card != null && input != null) card to input else chat to CardInputKind.Start
        if (shot == null) {
            submit(target, kind, words, CapsuleCards.conversationOf(target))
            refresh()
            sent(kind)
            return@launch
        }
        UserScreenSend.send(
            context, scope, shot, words,
            conversationId = { CapsuleCards.conversationOf(target) ?: com.wangzan101.ultronpro.chat.ConversationStore.shared(context).newConversation() },
            onExpired = {},
        ) { text, conversationId ->
            submit(target, kind, text, conversationId)
            refresh()
            sent(kind)
        }
    }
    return true
}
