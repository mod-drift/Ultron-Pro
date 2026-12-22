package com.wangzan101.ultronpro.core.screen.uistate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LimitNoticeTest {
    private fun el(name: String, editable: Boolean = false) =
        UiElement("@e1", "text", name, 0, 0, listOf(0, 0, 999, 60), null, false, editable, false)
    private fun screen(vararg names: String, dialog: String? = null) = ScreenSnapshot("s", "www.example.com", names.map { el(it) }, 1080, 2400,
        web = WebInfo("https://www.example.com/", "t", "1", 200, dialog = dialog?.let { PageDialog(PageDialog.ALERT, it) }))

    @Test fun newShortLimitTextsAreFound() {
        val before = screen("Details of positions", "Get in touch now")
        for (t in listOf("We've run out of communications today", "Your greeting today has reached its limit. Come back tomorrow", "It's too frequent. Please try again later", "You have reached the communication limit", "Over the daily delivery limit",
            "You've reached your daily limit", "Too many requests. Try again tomorrow.")) {
            assertEquals(t, t, LimitNotice.find(before, screen("Details of positions", "Get in touch now", t)))
        }
        // If you want to get a page frame, you can count it
        assertEquals("The number of days is exhausted", LimitNotice.find(before, screen("Details of positions", dialog = "The number of days is exhausted")))
        // When you can't read the screen before the action, it's all new
        assertEquals("Number of times reached", LimitNotice.find(null, screen("Number of times reached")))
    }

    @Test fun oldLongOrUnrelatedTextsAreNot() {
        val faq = screen("Help centre", "What if the number of communications is up?")
        assertNull(LimitNotice.find(faq, screen("Help centre", "What if the number of communications is up?", "Expand")))
        assertNull(LimitNotice.find(null, screen("Sent", "Network error, please try again later", "Keep talking")))
        assertNull(LimitNotice.find(null, screen("Why does the daily communication run a ceiling?" + "Annotations".repeat(80) + "Reached ceiling")))
        // The type typed in the input box does not count
        assertNull(LimitNotice.find(null, ScreenSnapshot("s", "x", listOf(el("Come back tomorrow", editable = true)), 1080, 2400)))
        assertNull(LimitNotice.find(screen("a"), null))
    }
}
