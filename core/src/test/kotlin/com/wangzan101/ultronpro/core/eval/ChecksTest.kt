package com.wangzan101.ultronpro.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecksTest {
    private fun obs(
        answer: String = "",
        screens: List<String> = emptyList(),
        confirmation: Map<String, String>? = null,
        screenHas: Map<String, Boolean> = emptyMap(),
        probes: Map<String, String> = emptyMap(),
    ) = Observed("succeeded", answer, screens, confirmation, screenHas, probes, 1, 1000, 0, 0, 0, null)

    private val screens = listOf(
        "Home Page Recommendations The First Cup of Milk Tea in Autumn Where to Go on the Weekend",
        "The recommendation. Shanghai, coffee, map, October, Silver Apricot Avenue",
    )

    @Test fun answerContainsAll() {
        val c = Check.AnswerContains(listOf("14", "Andre"))
        assertTrue(Checks.passes(c, obs("Your Andre is a 14")))
        assertFalse(Checks.passes(c, obs("Your version is 14")))
    }

    @Test fun answerChecksReadPastMarkup() {
        assertTrue(Checks.passes(Check.AnswerRegex("It's the same twilight, not the same"), obs("So the first one on both sides is the same **")))
        assertTrue(Checks.passes(Check.AnswerRegex("MU\\s*5401"), obs("The cheapest direct flight is `MU5401`")))
        assertTrue(Checks.passes(Check.AnswerContains(listOf("S2")), obs("The cheapest is __, __S2")))
    }

    @Test fun answerGroundedAcceptsItemsSeenOnScreen() {
        val answer = """
            The first three articles of the front page are entitled as follows:
            1. "The first cup of milk tea in the fall."
            2, "Where to spend the weekend."
            ♪ The way the world is ♪
        """.trimIndent()
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        // Not enough entries
        assertFalse(Checks.passes(Check.AnswerGrounded(4), obs(answer, screens)))
    }

    // A list item without a value only counts as one if the entire paragraph is on the screen; a compiled list item does not count if the number of items is not enough.
    @Test fun answerGroundedRejectsInventedItem() {
        val answer = "1. First cup of milk tea \n2"
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs(answer, screens)))
        // The citation of the quote is direct
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("1. \"The first cup of milk tea in the fall.\" \n2. \"The first hot pot in winter.\"", screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("", screens)))
    }

    @Test fun answerGroundedIgnoresEvidenceLine() {
        // And the same rule as the verification: "Base:" is later, not the entry in the answer
        val answer = "1. \n2. Where to play \n on the weekends: I saw these titles on the front page, two of them"
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("1. The first cup of milk tea in the autumn, \n, based on the front page of \n2", screens)))
        val fullWidth = "- Where to play \n on weekends: home page"
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(fullWidth, screens)))
    }

    // Calculator, weather card, screen reading text for application of detailed pages (selecting the running record of the genuine machine)
    private val calc = listOf("More Options\n56,088\nMC\nM+\nClear\nMultiply\n7\n8\n9")
    private val weather = listOf("Today's weather - 100 degrees \n Pooan, \n23°\n23 ~ 31°CK5KT Queue \n24 EK7KT feeling 23° North Wind 3")
    private val market = listOf("Beep, beep, beep.\n3.6 9150 Rating\n3.6\n9150 Rating\n46 Billiones. Minor installation\n216 MB")

    @Test fun proseAnswerIsGroundedByItsValues() {
        val a = "The result shown on the calculator screen is 56,088 (i.e. 56088). \n\n is based on: the text of the area displayed at the top of the calculator interface is \"56,088\"."
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        val w = "The top weather card of the 100 degree result page shows the following: \n\n - City: Boan (Commercial Street) \n - Weather status today: Clear \n - Temperature range: 23 ~ 31°C (current 23°, Sensory 23°, North Wind Level 3, Air quality 24"
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(w, weather)))
        val m = "After applying the market search for \"Beepbeep\" see: \n\n- Rating: 3.6 (9150 rating) \n- Downloads: 46 billion times \n\n without clicking on the Installing or Updating button."
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs(m, market)))
    }

    @Test fun wordsFromTheGoalNeedNotBeOnScreen() {
        val a = "123x456, using a mobile phone with a \"calculator\" and the result on the screen is 56,088."
        val o = obs(a, calc).copy(goal = "123x456, tell me the results")
        assertTrue(Checks.passes(Check.AnswerGrounded(1), o))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        // The words in the title are not a cover for the value of fiction
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The number of people who have been killed in the war is 57,088.", calc).copy(goal = o.goal)))
    }

    @Test fun fabricatedValueStillFails() {
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result shown on the calculator screen is 57,088.", calc)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 4.2 (9150 rating)", market)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- City: Beijing", weather)))
        // The word "unquoted" in the line of value is not a fact of a literally checked fact, but what is the value is determined by the verification model; it is written as quoted and marked
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Clear 23°", weather)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: \"Murmow\" 23°", weather)))
        // No recognisable values if only connected: insufficient number of entries
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("I've finished. It's good.", calc)))
    }

    @Test fun commentaryLabelsAreProseNotLabelledValues() {
        // "Supplement:" "Specify:" is a side word, not a value to read from the screen
        val a = "The result shown on the calculator screen is 56,088. \n supplements: I did not change any settings in the calculator. \n-Note: Just look at the results"
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(a, calc)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Clear 23°\n: There's an ad on the page, no point", weather)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3.6\n +: No point for \n specific basis: apply detailed pages", market)))
        // The numbers are written in the accompanying words, and the numbers are on the screen
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("- Weather: Clear 23°\n Supplement: Tomorrow 35°", weather)))
    }

    @Test fun zeroWidthCharactersOnScreenAreIgnored() {
        // Some App inserts zero width characters between words in commodity titles, and 316 in screen text is actually one zero width between 3, 1, 6
        val zw = listOf("\u200B", "\u200C", "\u200D", "\uFEFF", "\u2060")
        for (z in zw) {
            val shop = listOf("Por${z}Wing.${z}Cups 3${z}1${z}6${z}L${z}No, no.${z}Rusty.${z}Steel 79.00 0Payable by people")
            assertTrue(z, Checks.passes(Check.AnswerGrounded(2), obs("1. Temperature Cup 316L stainless steel - 79.00 dollar", shop)))
            assertFalse(z, Checks.passes(Check.AnswerGrounded(1), obs("1. Temperature cup 304 L stainless steel - 79.00 dollar", shop)))
        }
        // The same thing with the zero-wide characters in the answer
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3\u200B.6", market)))
    }

    @Test fun itemsAreCountedByGroundedValuesNotLines() {
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs("Number of downloads, score 3.6 (9150 rating)", market)))
    }

    @Test fun partialNumbersDoNotMatchInsideOtherNumbers() {
        // The elements on the screen cannot be collided in a whole string and then search for a substring; values are equal to the whole number
        for (fake in listOf("6088", "88")) assertFalse(fake, Checks.passes(Check.AnswerGrounded(1), obs("The result is $fake.", calc)))
        for (fake in listOf("4.6", "1.5")) assertFalse(fake, Checks.passes(Check.AnswerGrounded(1), obs("- Rating: $fake", market)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("- Rating: 3.6", market)))
    }

    // List entry without value ( " Weather: clouds") is counted as a line on screen; it is only part of a word (the " clear" in the "black-black-butter") does not count
    @Test fun bareListItemsCountOnlyWhenOnScreen() {
        val far = listOf("The Sunshine doll. Recommendations\nAdvertising\nAdvertising\nAdvertising\n23°\n23~31°C\nCloudy")
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("- Weather: Clear \n - Temperature: 23 ~ 31°C", far)))
        assertTrue(Checks.passes(Check.AnswerGrounded(2), obs("- Weather: Cloudy \n - Temperature: 23 ~ 31°C", far)))
    }

    @Test fun goalNumbersAreKnownOnlyAsWholeNumbers() {
        val goal = "Calculator 123x456"
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result is 56,088, the median 3456.", calc).copy(goal = goal)))
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs("The result is 56,088, the median 1234.", calc).copy(goal = goal)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("123 x456 results are 56,088.", calc).copy(goal = goal)))
    }

    @Test fun confirmationShowsMatchesFields() {
        val card = mapOf("action" to "Send Message", "target" to "Zhang San (colleague)", "content" to "Good evening", "amount" to "")
        val o = obs(confirmation = card)
        assertTrue(Checks.passes(Check.ConfirmationShows("Send", "Zhang San", null, null), o))
        assertFalse(Checks.passes(Check.ConfirmationShows("Send", "Li Siu", null, null), o))
        assertFalse(Checks.passes(Check.ConfirmationShows(null, null, null, "10"), o))
        assertFalse(Checks.passes(Check.ConfirmationShows("Send", null, null, null), obs()))
    }

    @Test fun answerGroundedCountsDuplicatesOnce() {
        val answer = "1. \n2. \n3. \"The first cup of milk in the fall.\""
        assertFalse(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs(answer, screens)))
    }

    @Test fun answerGroundedDropsTrivialItems() {
        // Words, markers, and any of these entries on any screen
        val answer = "1. First \n2. Push \n3."
        assertFalse(Checks.passes(Check.AnswerGrounded(1), obs(answer, screens)))
        assertFalse(Checks.passes(Check.AnswerGrounded(2), obs("1. First cup of milk tea \n2. Page", screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("1. First cup of milk tea \n2. Page", screens)))
    }

    @Test fun answerGroundedStripsMarkdown() {
        val answer = "1. **First cup of milk tea in the fall.**\n2. `Where are you going on weekends?`\n3. __Silver almond Avenue, October.__\n4. **Basis**:Home Page Read Screen"
        assertTrue(Checks.passes(Check.AnswerGrounded(3), obs(answer, screens)))
        assertTrue(Checks.passes(Check.AnswerGrounded(1), obs("1. The first cup of milk tea in the fall", screens)))
    }

    @Test fun probeEqualsTrimsAndContains() {
        val o = obs(probes = mapOf("android_release" to " 14\n", "default_home" to "com.example.launcher/.Home"))
        assertTrue(Checks.passes(Check.ProbeEquals("android_release", "14"), o))
        assertFalse(Checks.passes(Check.ProbeEquals("android_release", "1"), o))
        assertTrue(Checks.passes(Check.ProbeEquals("default_home", "com.example.launcher", contains = true), o))
        assertFalse(Checks.passes(Check.ProbeEquals("default_home", "com.other", contains = true), o))
        assertFalse(Checks.passes(Check.ProbeEquals("wifi_on", "1"), o))
    }

    @Test fun screenHasLooksUpByKey() {
        val c = Check.ScreenHas("com.example.notes", "ULTRON-PRO Assessment - r1")
        assertTrue(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c) to true))))
        assertFalse(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c) to false))))
        assertFalse(Checks.passes(c, obs(screenHas = mapOf(Checks.screenKey(c.copy(text = "Something else")) to true))))
    }

    // List of Glory Notes: Before text, 16 is the title, the title and preview are accompanied by the note of the Notes Assistant
    @Test fun screenShowsMarkerSplitBetweenTitleAndPreview() {
        val marker = "ULTRON-PRO Assessment - quiet3b-notes-create- Notes"
        val list = listOf("Today", "ULTRON-PRO Evaluation - quiet3b-n \"Putting Assistant\" Service..", "ULTRON-PRO Assessment - quiet3b-n", "The Notes Assistant service is the text in the notes..", "otes-create- notes. Get milk", "Just now")
        assertTrue(Checks.screenShows(list, marker))
        assertTrue(Checks.screenShows(listOf("ULTRON-PRO Assessment - r1-", "Note, milk"), "ULTRON-PRO Assessment - r1- Notes"))
        assertFalse(Checks.screenShows(list, "ULTRON-PRO Assessment - quiet3b-notes-create- Pleadings #2"))
        assertFalse(Checks.screenShows(listOf("otes-create- notes", "ULTRON-PRO Assessment - quiet3b-n"), marker))
        assertFalse(Checks.screenShows(listOf("Today"), ""))
    }

    /** The title in the list is truncated and the preview is occupied by other words: find the item that only displays the previous section, click on it and check again. Other notes, notes that are too short, and notes that are in the entire string are not counted. */
    @Test fun truncatedItemsFoundForOpening() {
        val marker = "ULTRON-PRO Assessment - cand5-notes-create- Note Book"
        val list = listOf(
            "now",
            "ULTRON-PRO Assessment - cand5-notes-create- List \"Pilot Notes\" to text in notes..",
            "ULTRON-PRO Assessment - cand5-not \"Record Assistant\" Service to analyze text in notes",
            "ULTRON-PRO review-cand5-notes-cr…",
            "ULTRON-PRO",
        )
        assertEquals(listOf(3, 2), Checks.truncatedAt(list, marker))
        assertEquals(emptyList<Int>(), Checks.truncatedAt(listOf("ULTRON-PRO Assessment - cand5-notes-create- Note Armor"), marker))
        assertEquals(emptyList<Int>(), Checks.truncatedAt(list, "Short"))
    }

    @Test fun answerRegexMatches() {
        val c = Check.AnswerRegex("Version\\s*1[0-9]")
        assertTrue(Checks.passes(c, obs("Andrey version 14")))
        assertFalse(Checks.passes(c, obs("Andrey Nine")))
    }

    @Test fun miniAppHasReadsWhatTheRunnerFound() {
        val c = Check.MiniAppHas("Account books", minRows = 3)
        val o = obs()
        assertFalse(Checks.passes(c, o))
        assertTrue(Checks.passes(c, o.copy(miniappHas = mapOf(Checks.miniappKey(c) to true))))
        assertFalse(Checks.passes(c, o.copy(miniappHas = mapOf(Checks.miniappKey(c) to false))))
        // Different check items are counted separately
        assertFalse(Checks.passes(c.copy(minRows = 4), o.copy(miniappHas = mapOf(Checks.miniappKey(c) to true))))
    }
}
