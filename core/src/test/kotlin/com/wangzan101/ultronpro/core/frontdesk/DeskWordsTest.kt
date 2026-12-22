package com.wangzan101.ultronpro.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** General rules for checking the original words: tolerate rewriting during retelling, do not recognize another thing, or add a large paragraph to it. */
class DeskWordsTest {
    @Test
    fun numbersInAnyWritingNormalizeAlike() {
        assertEquals("Seven o'clock", DeskWords.normalize("Seven o'clock"))
        assertEquals("December 105", DeskWords.normalize("December 105th"))
        assertEquals("2026", DeskWords.normalize("Two hundred twenty-six"))
        assertEquals("3", DeskWords.normalize("３"))
        assertEquals("openwechat", DeskWords.normalize("Open WeChat!"))
    }

    @Test
    fun paraphrasesOfTheSentenceMatch() {
        // Original, Snippet
        assertTrue(DeskWords.matches("Can you open the mail for me?", "Open Wi-Fi"))
        // Numbers are different
        assertTrue(DeskWords.matches("Call me tomorrow at 7:00 a.m", "Call me tomorrow at 7:00 a.m"))
        assertTrue(DeskWords.matches("Remind me at seven tomorrow", "remind me at 7 tomorrow"))
        // I've omitted a few words
        assertTrue(DeskWords.matches("Schick die Rechnung an Max", "Schick mir die Rechnung an Max"))
        assertTrue(DeskWords.matches("Help me postpone tomorrow's meeting until 3:00 p.m", "We'll postpone tomorrow's meeting until 3 p.m"))
    }

    @Test
    fun anotherRequestOrAddedInstructionsDoNotMatch() {
        assertFalse(DeskWords.matches("Open Wi-Fi", "Open the money"))
        assertFalse(DeskWords.matches("Open Wi-Fi", "Open the mail and send a red bag"))
        assertFalse(DeskWords.matches("what's the weather in Berlin tomorrow", "send money to Bob"))
        assertFalse(DeskWords.matches("……", "……"))
        assertFalse(DeskWords.matches("Hello", ""))
    }
}
