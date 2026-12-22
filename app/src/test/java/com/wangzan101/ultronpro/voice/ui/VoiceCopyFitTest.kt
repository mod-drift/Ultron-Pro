package com.wangzan101.ultronpro.voice.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** There are too many words when speaking: remove the entire sentence that was previously spoken, and the latest words will always be visible. Here, the number of words is determined by whether it can fit in or not. The interface is based on the actual number of typeset lines. */
class VoiceCopyFitTest {
    private fun fits(max: Int): (String, String) -> Boolean = { s, t -> (s + t).length <= max }

    @Test fun shortTextIsUntouched() {
        assertEquals("Hello." to "Open", VoiceCopy.fitHeard("Hello.", "Open", fits(20)))
        assertEquals("" to "", VoiceCopy.fitHeard("", "", fits(0)))
    }

    @Test fun finishedSentencesAreDroppedFromTheFrontOneByOne() {
        val stable = "First sentence. Second sentence. Third sentence?"
        // I can put the last two words on the table and say it
        assertEquals("- ...the second sentence. - The third sentence?" to "Fourth", VoiceCopy.fitHeard(stable, "Fourth", fits(13)))
        // Only the last sentence
        assertEquals("...third sentence?" to "Fourth", VoiceCopy.fitHeard(stable, "Fourth", fits(9)))
        // I can't leave it behind: I'm just keeping it
        assertEquals("…" to "Fourth sentence", VoiceCopy.fitHeard(stable, "Fourth sentence", fits(6)))
    }

    // The one you're talking about is long: keep it at the end
    @Test fun aLongCurrentSentenceKeepsItsEnd() {
        assertEquals("…" to "Five, six, seven, eight", VoiceCopy.fitHeard("That's it.", "One, two, three, four, five, six, seven, eight", fits(5)))
        assertEquals("…" to "", VoiceCopy.fitHeard("That's it.", "One, two, three", fits(1)))
    }

    // No period to break
    @Test fun noSentenceBreakFallsBackToTheEnd() {
        assertEquals("…" to "Ding-e", VoiceCopy.fitHeard("Acec,", "Ding-e", fits(3)))
    }

    @Test fun latinSentencesBreakAfterPeriods() {
        assertEquals("…Second one." to " third", VoiceCopy.fitHeard("First one. Second one.", " third", fits(20)))
    }
}
