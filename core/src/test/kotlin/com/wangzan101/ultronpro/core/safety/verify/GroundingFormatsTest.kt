package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The format of the responses varies from model to model, from quoted to original: the answer is not "unable" because of the format, compared to the first two. */
class GroundingFormatsTest {
    private val screen = listOf("Current App:com.example.notes\nJetpack Compose Introduction\nReading 5.3Thousand\nPrice ¥128")

    @Test fun citationStylesAreNotPartOfTheAnswer() {
        val styles = listOf(
            "The latest is the Jetpack Compose Introduction (@e16) \n Source: The screen title \"Jetpack Compose Introduction\" (@e16)",
            "The latest article is \"Jetpack Compose Introduction\" (@e16, @e17) based on \"Jetpack Compose Introduction\"",
            "The latest is \"Jetpack Compose Introduction\" based on \"Jetpack Compose Introduction\" [^1]",
            "The latest article is Getting Started with Jetpack Compose @e16.\nBased on: Getting Started with Jetpack Compose【2】",
            // Full-width alphanumeric, full-width colon
            "The latest article is \"Jetpack Commove Introduction\" by \n, \"Jetpack Commove Introduction\"",
        )
        for (a in styles) assertEquals(a, true, Grounding.found("What's the latest?", a, screen))
    }

    @Test fun numbersWithUnitsCompareByValue() {
        assertEquals(true, Grounding.found("How much reading?", "Read 53000\n: Read 530,000", screen))
        assertEquals(true, Grounding.found("How much reading?", "5 30,000 times read \n: \"Read 5 30,000\"", screen))
        assertEquals(true, Grounding.found("How much?", "128 dollar \n based on: price ¥128", screen))
        // It's not the same as counting
        assertEquals(false, Grounding.found("How much reading?", "Read 6 30,000KT Source: Read 6 30,000", screen))
        assertEquals(false, Grounding.found("How much?", "128.5 Dollar (@e3) \n Based on: Price 128.5", screen))
    }

    /** The answer is a quote (JSON ', 'empty '): The whole mission was "unusually interrupted" when it was taken. */
    @Test fun emptyQuotesAreSkipped() {
        // One more blank field does not change the judgment
        val withEmpty = "```json\n{\"title\": \"Jetpack Compose Introduction\", \"recent\": \"\", \"price\": \"¥128\"}\n```"
        val without = "```json\n{\"title\": \"Jetpack Compose Introduction\", \"price\": \"¥128\"}\n```"
        assertEquals(Grounding.found("Title and price", without, screen), Grounding.found("Title and price", withEmpty, screen))
        assertEquals(true, Grounding.found("Title", "Title: \"Jetpack Compose Introduction\", label \"\"", screen))
        assertEquals(false, Grounding.found("Price", "{\"price\": \"¥256\", \"recent\": \"\"}", screen))
    }

    @Test fun refsInQuotesStillMatch() {
        assertTrue(Grounding.quoteInReads("Jetpack Compose Introduction (@e16)", screen))
        assertFalse(Grounding.quoteInReads("Kotlin Accompaniment (@e16)", screen))
    }

    /** The webpage title is in the tool results but not in the page body: this is also evidence, the verifier can see it, and it will recognize it. */
    @Test fun toolFactsAreEvidence() = runTest {
        val criteria = Criteria(listOf("Answer to give the page header"), "read", fallback = false)
        val pass = """"checks": ["criterion": "Answer the Large Title of the Page", "status": "met", "quote": "Example Domain"], "verdict": "pass", "reason": "reason": "The Title is Right""""
        val m = FakeModel(ModelReply(listOf(Part.Text(pass)), StopReason.EndTurn, null))
        val e = Evidence(freshOf("Current Page:https://example.com/\nThis domain name can be used for example in the document"), null,
            ledgerOf(facts = listOf("web_navigate:Website https://example.com/,Web TitleExample Domain」,HTTP Status 200")), listOf("I'm sorry.1Step web_navigate(https://example.com) Entry into force"),
            protected = false, appOpened = false)
        val v = Verifier(m, null).verify("Open example.com and tell me the title", criteria, "The page title is \"Example Domain\" based on \n: The web title \"Example Domain\"", e)
        assertEquals(Verdict.Pass, v.verdict)
        val body = (m.requests.single().single().parts.single() as Part.Text).text
        assertTrue(body, "\"kind\":\"fact\"" in body && "Example Domain" in body)
    }

    // The text that was cut off on the screen is only part of the value: the answers that were built on it are not complete
    @Test fun truncatedTextIsPartialEvidence() = runTest {
        val shown = listOf("Current App:com.example.jobs\nAndroid Engineer · Kotlin + Jetpack…\nSalaries 25-40K")
        assertTrue(Grounding.builtOnTruncated("The job is requested.Kotlin + Jetpack ...」\nBasis: List 1", shown))
        assertTrue(Grounding.builtOnTruncated("Request Kotlin + Jetpack...\n basis: List 1", shown))
        assertTrue(Grounding.builtOnTruncated("Ask for \"Kotlin + Jetpack\" \n Source: List 1", shown))
        // Uninterrupted values or other complete text: As usual
        assertFalse(Grounding.builtOnTruncated("Pay \"25-40K\" based on:", shown))
        assertFalse(Grounding.builtOnTruncated("Ask for \"Kotlin + Jetpack\" \n Source: Details Page", shown + "Job Requirements Kotlin + Jetpack Compose"))

        val criteria = Criteria(listOf("Answer the job request"), "read", fallback = false)
        val pass = """"checks": ["criterion": "Respond to a job request", "status": "met", "quote": "Kotlin+ Jetpack..."], "verdict": "pass", "reason": "reason": "Yes""""
        val v = Verifier(FakeModel(ModelReply(listOf(Part.Text(pass)), StopReason.EndTurn, null)), null).verify("What's the job requirement?", criteria,
            "Asking for \"Kotlin + Jetpack...\"",
            Evidence(freshOf(shown.single()), null, EvidenceLedger(), emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.TRUNCATED, v.reason)
        assertTrue("Interrupt" in Verifier.PROMPT)
    }
}
