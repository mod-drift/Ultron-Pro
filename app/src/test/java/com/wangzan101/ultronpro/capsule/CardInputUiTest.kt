package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.core.screen.user.CapturedScreen
import com.wangzan101.ultronpro.core.screen.user.UserScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The input box of the capsule card: keep the words that were not sent when it was folded, and follow the words after it. */
class CardInputUiTest {
    private val screen = PendingScreen(CapturedScreen(null, UserScreen("", 0L, "com.android.settings", "Settings")), null)

    @Test fun collapsingKeepsTheDraftButClosesTheFieldAndDropsTheScreen() {
        val ui = CardInputUi(open = true, draft = "Help me with this", screen = screen).collapsed()
        assertEquals("Help me with this", ui.draft)
        assertFalse(ui.open)
        assertNull(ui.screen)
    }

    @Test fun spokenTextFollowsTheDraft() {
        assertEquals("Send this to Wang for me", CardInputUi(draft = "Help me with this").withSpoken("Send it to Wang").draft)
        assertEquals("send it to Tom", CardInputUi(draft = "send it").withSpoken("to Tom").draft)
        assertEquals("Send it to Wang", CardInputUi().withSpoken("Send it to Wang").draft)
    }

    @Test fun spokenTextKeepsTheAttachedScreen() {
        assertSame(screen, CardInputUi(draft = "", screen = screen).withSpoken("How do I get this back?").screen)
    }
}
