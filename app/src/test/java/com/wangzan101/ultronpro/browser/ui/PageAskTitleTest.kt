package com.wangzan101.ultronpro.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The "Question this Page" continues with the conversation in the last sentence ([pageAskTitle]). */
class PageAskTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("What does this page say?", pageAskTitle("What does this page say?"))
        assertEquals("", pageAskTitle(null))
        assertEquals("Word".repeat(16), pageAskTitle("Word".repeat(16)))
    }

    @Test fun aLongTitleIsCutToSixteenUnits() {
        assertEquals("Word".repeat(16), pageAskTitle("Word".repeat(20)))
    }

    // Emoji occupies two units: when the cut point falls in the middle, no half is left (half a character on the interface), and one space is returned.
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("Word".repeat(15), pageAskTitle("Word".repeat(15) + "There's more behind the twilight"))
        // If the emoji completely falls within the upper limit, keep it as usual
        assertEquals("Word".repeat(14) + "🎉", pageAskTitle("Word".repeat(14) + "There's more behind the twilight"))
    }
}
