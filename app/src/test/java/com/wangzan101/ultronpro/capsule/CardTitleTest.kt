package com.wangzan101.ultronpro.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

/** The words used as the title in the card title bar ([cardTitle]). */
class CardTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("Give my blessing to Chang San", cardTitle("Give my blessing to Chang San"))
        assertEquals("", cardTitle(null))
        assertEquals("Word".repeat(12), cardTitle("Word".repeat(12)))
    }

    @Test fun aLongTitleIsCutToTwelveUnits() {
        assertEquals("Word".repeat(11) + "And..", cardTitle("Word".repeat(11) + "A little longer"))
        assertEquals("Word".repeat(12) + "…", cardTitle("Word".repeat(13)))
    }

    // Emoji occupies two units: when the cut point falls in the middle, no half is left (half a character on the interface), and one space is returned.
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("Word".repeat(11) + "…", cardTitle("Word".repeat(11) + "Happy birthday, Yuen"))
        // If the emoji completely falls within the upper limit, keep it as usual
        assertEquals("Word".repeat(10) + "🎉", cardTitle("Word".repeat(10) + "🎉"))
    }
}
