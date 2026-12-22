package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.CurrentChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Which conversation will be followed by the card when the idle icon is clicked: the one the user is in in the App ([CurrentChat]), if there is no record, the most recent one will be followed (the bottom line read by the caller),
 * A newly opened dialogue that has not yet been spoken is a new dialogue card. Pure logic, no disk reading; only the [CapsuleIdle.started] conversation record in the temporary directory is read and written.
 */
class CapsuleIdleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val recent = CardView.Chat("c-old", title = "Tickets")

    @Test fun noRecordFallsBackToTheMostRecentConversation() {
        assertEquals(recent, CapsuleIdle.chat(null, recent))
        // Not a single dialogue: new dialogue card
        assertEquals(CardView.Chat(null), CapsuleIdle.chat(null, null))
    }

    @Test fun aBrandNewConversationIsAFreshCard() {
        val card = CapsuleIdle.chat(CurrentChat.Fresh, recent)
        assertEquals(CardView.Chat(null, fresh = true), card)
        // No number: one new from the caller when speaking in the card
        assertEquals(null, card.target)
    }

    @Test fun theConversationOnScreenWins() {
        val asked = mutableListOf<String>()
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { id -> asked += id; "Check the delivery" }
        assertEquals(CardView.Chat("c-new", title = "Check the delivery", current = true), card)
        // Just look at the title: The bottom title doesn't work
        assertEquals(listOf("c-new"), asked)
        // Remember it's the "user's right now" and the card doesn't let the old job get over it
        assertEquals(true, card.current)
    }

    /** Conversations without titles (already numbered but not yet named) will continue as usual, except that the title will not be written on the top of the card. */
    @Test fun aConversationWithoutATitleIsStillContinued() {
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { null }
        assertEquals(CardView.Chat("c-new", title = null, current = true), card)
        assertEquals("c-new", card.target)
    }

    /** The conversation started or continued in the capsule is recorded as the current conversation (read and write the real conversation directory): click the idle icon again to continue it without going back to the last one opened in the app. */
    @Test fun aConversationStartedInTheCapsuleBecomesCurrent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.setCurrent(CurrentChat.Open("c-app"))
        CapsuleIdle.started(store, "c-capsule")
        assertEquals("c-capsule", CapsuleIdle.chat(store.currentChat(), recent).target)
        // On the disk: it's what it reads when it's restarted
        assertEquals(CurrentChat.Open("c-capsule"), ConversationStore(dir).currentChat())
    }
}
