package com.wangzan101.ultronpro.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every word in the bubble with its source, the reporting round does not. */
class ViaShownTest {
    private fun desk(goal: String, via: String? = null) =
        Exchange(goal, emptyList(), ExchangeStatus.Done("Okay", null), live = false, deskReply = "Okay", via = via)

    @Test
    fun writtenOnEveryTurnThatCarriesASource() {
        val list = listOf(
            desk("Order me a high iron", "Claude"),
            desk("Second class", "Claude"),
            desk("", null), // If you don't have a user, you don't have a source
            desk("One more", "Claude"),
            desk("It's by the window"),
            desk("I'll pay you", "Claude"),
            desk("And by the way, look at the weather", "Today"),
        )
        assertEquals(listOf("Claude", "Claude", null, "Claude", null, "Claude", "Today"), list.indices.map { viaShown(list, it) })
    }
}
