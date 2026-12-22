package com.wangzan101.ultronpro.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** How do you connect an intermediate result when you move the decoded window back? The example with the word "real" is the pattern that has emerged in the real service response. */
class PartialStitchTest {
    private fun stitch(vararg parts: Triple<String, Long, Long>): PartialStitch =
        PartialStitch().also { s -> for ((text, start, duration) in parts) s.feed(text, start, duration) }

    private fun assertShown(carried: String, tail: String, s: PartialStitch) = assertEquals(carried to tail, s.carried to s.tail)

    @Test fun windowThatHasNotMovedReplacesTheWholeText() {
        val s = stitch(Triple("Today we..", 0, 1000), Triple("Let's talk about it today", 0, 2000))
        assertShown("", "Let's talk about it today", s)
    }

    // The new opening words were rewritten (real: "it's more successful" to "he's successful"): "it's right, it's not reworded."
    @Test fun rewrittenHeadStillAlignsWithoutRepeatingText() {
        val s = stitch(
            Triple("The cell phone you just talked about, it's even less successful. I think today", 0, 15000),
            Triple("He's got a lower success rate. I think he'll need it today", 5000, 20000),
        )
        assertShown("You just talked about the phone, it's more successful than it is. I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-I-", "I thought I'd use it today", s)
    }

    // The new one starts with a window that is cut off from the front, and the text is solved wrong (real: "It's different thinking, it's different experience" and becomes "same thinking, but different"):
    // This is the same thing that's shown to you
    @Test fun headOfTheNewWindowKeepsTheTextAlreadyShown() {
        val s = stitch(
            Triple("Several tools that have been used recently, which are actually different ideas, different experiences, such as this function", 0, 15000),
            Triple("It's just a different idea, but it's different. It can work directly", 4000, 19000),
        )
        assertShown("A few tools that have been used recently, which are actually different ideas, experiences", "It's different. It's a function that works directly", s)
    }

    // Too short a overlap to be comparable after the beginning: from the whole beginning of the window to the whole new
    @Test fun shortOverlapSwitchesAtTheWindowStart() {
        val s = stitch(Triple("Acetate Peptide is a good thing", 0, 8000), Triple("The Pedestrian is a good match", 2000, 10000))
        assertShown("A-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-", "The Pedestrian is a good match", s)
    }

    // No new one found in the displayed word (the result of the recognition changed): time-scaled window start
    @Test fun unalignedTextFallsBackToTime() {
        assertShown("A-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-", "Ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, bad, bad, bad, bad, bad, bad, bad, bad,", stitch(Triple("It's a little bit of a cynicism", 0, 10000), Triple("Ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, ugly, bad, bad, bad, bad, bad, bad, bad, bad,", 2000, 12000)))
        // The last one has no comparable duration: don’t keep it
        assertShown("", "Ugly", stitch(Triple("A-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-B-", 0, 0), Triple("Ugly", 1000, 1000)))
    }

    // Do not change between English words, leave spaces in the first half
    @Test fun latinWordsAreNotSplit() {
        val s = stitch(
            Triple("For example, the computer use function can directly operate computers", 0, 15000),
            Triple("computer use, which directly handles the computer interface, but..", 1500, 16500),
        )
        assertShown("Like computer ", "use, this function can directly operate the computer interface, but..", s)
    }

    // The whole sentence is a word with a blank syllable: replace between a word, not unopen it, and not re-phrase it
    @Test fun spaceSeparatedTextSwitchesBetweenWords() {
        val s = stitch(
            Triple("I have been using a few tools lately because they take quite different approaches", 0, 15000),
            Triple("Using a few tools lately because they take quite different approaches and the experience", 1000, 16000),
        )
        assertShown("I have been using a few ", "tools lately because they take quite different approaches and the experience", s)
    }

    // Punctuation, spaces, case not involved in position
    @Test fun punctuationAndCaseAreIgnoredWhenAligning() {
        val s = stitch(
            Triple("Today, we're talking about the use of API and its limitations and the price", 0, 15000),
            Triple("Let's talk about the use of api, its limitations, and the price, and..", 1000, 16000),
        )
        assertShown("Today, we'll talk about API ", "And the price, and the price", s)
    }

    @Test fun emptyPartialChangesNothingAndResetStartsOver() {
        val s = stitch(Triple("Let's talk about it today", 0, 15000), Triple("Let's talk about the voice", 1000, 16000))
        s.feed("", 2000, 17000)
        assertShown("Today", "Let's talk about the voice", s)
        s.reset()
        assertShown("", "", s)
        s.feed("Second paragraph", 19000, 20000)
        assertShown("", "Second paragraph", s)
    }
}
