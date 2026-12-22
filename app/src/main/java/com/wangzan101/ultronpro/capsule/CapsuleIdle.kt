package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat

/**
 * Which conversation the card will continue when the idle icon is clicked (pure logic): the one the user is currently in ([current], see [CurrentChat]; what has been said in the capsule counts, see [started]); continue when there is no record
 * The most recent one read by the caller ([recent], only available when the process has just started and the old version has no records); if there is neither, it is a new dialogue card.
 *
 * [title] gives the title of the conversation [CurrentChat.Open.id] (given by the user or the first sentence), and returns null if it has not yet been released.
 */
object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        // Remember it's the "user's right now": the other conversation ended and the result was not to take the card
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }

    /**
     * When you start or continue talking in the capsule, write it down as the conversation that the user is talking about: next time you open the free icon and then you start talking about it
     * Does not go back to the last opened app. Failure to write will not affect sending.
     */
    fun started(store: ConversationStore, conversationId: String) {
        runCatching { store.setCurrent(CurrentChat.Open(conversationId)) }
    }
}
