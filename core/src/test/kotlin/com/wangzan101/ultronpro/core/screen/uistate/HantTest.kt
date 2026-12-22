package com.wangzan101.ultronpro.core.screen.uistate

import org.junit.Assert.assertEquals
import org.junit.Test

class HantTest {
    //Two strings are matched word by word: if the lengths are not equal, they will be quietly truncated and the entire table will be misaligned; one traditional Chinese character can only match one simplified Chinese character
    @Test fun tableLinesUp() {
        assertEquals(Hant.TRADITIONAL.length, Hant.SIMPLIFIED.length)
        assertEquals(Hant.TRADITIONAL.length, Hant.TRADITIONAL.toSet().size)
        assertEquals("", Hant.TRADITIONAL.filter { it in Hant.SIMPLIFIED })
    }

    @Test fun foldsWordsToSimplified() {
        assertEquals("Write-off accounts", Hant.fold("Refund account"))
        assertEquals("Reply", Hant.fold("Reply"))
        assertEquals("Release", Hant.fold("Organisation"))
        assertEquals("Contact each other", Hant.fold("Contact each other"))
        assertEquals("# Already #", Hant.fold("# Already #"))
    }
}
