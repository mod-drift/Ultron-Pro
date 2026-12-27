package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat

/**
 * Which conversation the card will continue when the idle icon is clicked (pure logic): the one the user is currently in ([current], see [CurrentChat]; what was said in the capsule also counts, see [started]); continue when there is no record
 * The most recent one read by the caller ([recent], only available when the process has just started and the old version has no records); if there is neither, it is a new dialogue card.
 *
 * [title] gives the title of the conversation [CurrentChat.Open.id] (given by the user or the first sentence), or returns null if it has not yet been released.
 */
object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        // Remember it is "the one the user is in at the moment": do not grab the card for other conversations that have ended and are still pending (see [CapsuleCards.of])
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }

    /**
     * When a conversation [conversationId] is started or continued in the capsule, it is recorded as the current conversation of the user: click the idle icon next time to continue it,
     * Does not go back to the last opened app. Failure to write will not affect sending.
     */
    fun started(store: ConversationStore, conversationId: String) {
        runCatching { store.setCurrent(CurrentChat.Open(conversationId)) }
    }
}
