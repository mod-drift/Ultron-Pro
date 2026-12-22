package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.model.Capabilities
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The only specific facts in the answer are the bottom.:Answer your own account.(Count、Rank、Number of steps)Values not to be checked against and citation number;The fake values stop.。 */
class GroundingClaimsTest {
    private fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private val criteria = Criteria(listOf("Answer the question and heat of the hot list."), "read", fallback = false)
    private val pass = """{"checks": [{"criterion": "Answer the question and heat of the hot list.", "status": "met", "quote": "1561 10,000 heat"}], "verdict": "pass", "reason": "It's on the screen."}"""
    private val hot = "Current App:com.example.qa\nHot list\nWhy is the sky so blue in the fall?\n1561 10,000 heat\nCan you see the galaxy in the city?\n982 10,000 heat\n" +
        "What's the price of staying up all night long?\n655 10,000 heat\nWhy do cats like boxes?\n431 10,000 heat\nWhat's the first job?\n307 10,000 heat"
    private fun screen(fresh: String = hot, shot: ByteArray? = null) =
        Evidence(freshOf(fresh), shot, EvidenceLedger(), listOf("I'm sorry.1Step phone_launch_app(com.example.qa) Entry into force"), protected = false)

    // Actual:Base「Visible ranking from1Present.5」It's... 1、5 Value on screen,Only on the screen「1561 10,000 heat」,The answer to that question was not verified.
    @Test fun narrativeCountsAndRanksInBasisAreNotRequired() = runTest {
        val answer = "Top five.:\n1. Why is the sky so blue in the fall?(156110,000 heat)\n2. Can you see the galaxy in the city?\n3. What's the price of staying up all night long?\n4. Why do cats like boxes?\n5. What's the first job?\n" +
            "Basis: The Hot Pages can be ranked from1Present.5Other Organiser,Total5Article,I'm sorry.1Bar Heat1561Thousand"
        assertEquals(true, Grounding.found("What's the top five?", answer, listOf(hot)))
        assertEquals(Verdict.Pass, Verifier(FakeModel(reply(pass)), null).verify("What's the top five?", criteria, answer, screen()).verdict)
        // Subtotal in conclusions、Step numbers are equally not worth
        assertEquals(true, Grounding.found("What's the hot list?", "I'm sorry.3Step to the hot list,Total 5 Article,The first one is...「Why is the sky so blue in the fall?」\nBasis: Hot Page", listOf(hot)))
    }

    // Actual:「@e46Show」Lee. \b Unrecognized Han-word Boundaries,46 Consider it a check.
    @Test fun citationRefsGluedToChineseAreStripped() {
        val styles = listOf(
            "The hot list is first.「Why is the sky so blue in the fall?」,156110,000 heat\nBasis: @e46Show「Why is the sky so blue in the fall?」,@e47Show1561 10,000 heat",
            "The hot list is first.「Why is the sky so blue in the fall?」@e46,Heat1561Thousand@e47。\nBasis: Hot Page(@e46)Show this title",
            "The hot list is first.「Why is the sky so blue in the fall?」[@e46、@e47]\nBasis:@v2It says, \"I'm not a man.\"「1561 10,000 heat」",
        )
        for (a in styles) assertEquals(a, true, Grounding.found("What's the hot list?", a, listOf(hot)))
        assertEquals(" Show", Grounding.stripRefs("@e46Show"))
    }

    @Test fun madeUpNumberWithUnitIsCaught() = runTest {
        val answer = "The hot list is first.「Why is the sky so blue in the fall?」,Heat 1800 Thousand\nBasis: Page Page Page1Article"
        val g = Grounding.check("What's the hot list?", answer, listOf(hot))
        assertEquals(false, g.found)
        assertEquals(listOf("1800Thousand"), g.unmatched.map { it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify("What's the hot list?", criteria, answer, screen())
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.NOT_IN_READS, v.reason)
        assertEquals(listOf("1800Thousand"), v.notFound)
        // I've seen the screenshots.:Numbers can be written to text,Nothing in the text.
        val seen = Verifier(FakeModel(reply(pass)), FakeModel(reply(pass))).verify("What's the hot list?", criteria, answer, screen(shot = byteArrayOf(1)))
        assertEquals(Verdict.CannotVerify, seen.verdict)
        // Price、Percentage equal
        assertEquals(false, Grounding.found("How much?", "Current price ¥39\nBasis: Commodities Page", listOf("Commodities Page\nCurrent price ¥49")))
        assertEquals(false, Grounding.found("Good rating.", "Good rating. 97%\nBasis: Commodities Page", listOf("Commodities Page\nGood rating. 96%")))
    }

    @Test fun madeUpQuotedTitleIsCaught() = runTest {
        val answer = "The hot list is first.「Why is autumn so difficult?」\nBasis: Page Page Page1Article「Why is autumn so difficult?」"
        assertEquals(false, Grounding.found("What's the hot list?", answer, listOf(hot)))
        val v = Verifier(FakeModel(reply(pass)), null).verify("What's the hot list?", criteria, answer, screen())
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(listOf("Why is autumn so difficult?"), v.notFound)
        // No quotes.「Tab:Value」It's not the truth that's supposed to be written.(The text of the value is determined by the verification model.,The hint requires the name、Title in original language);Write quotes and then do it.
        val detail = listOf("Title:Why is the sky so blue in the fall?\nAuthor Wang")
        assertEquals(false, Grounding.found("Article Title", "Title:「Why is autumn so difficult?」\nBasis: Details Page", detail))
        assertEquals(true, Grounding.found("Article Title", "Title:「Why is the sky so blue in the fall?」\nBasis: Details Page", detail))
        assertTrue(Verifier.PROMPT, "Name、Title" in Verifier.PROMPT)
        // Answer your own structure.(「Conclusions:」)Not a field on screen
        assertEquals(true, Grounding.found("Hot list number one.", "Conclusions:The first hottest.,Yes.「Why is the sky so blue in the fall?」\nBasis: Hot Page", listOf(hot)))
    }

    @Test fun datesAndTimesAreClaims() {
        val s = listOf("Order details\nNext Time 2026-10-23 14:05\nDelivery")
        assertEquals(true, Grounding.found("When did you get the order?", "10Month23Day 14:05 List\nBasis: Order details「Delivery」", s))
        assertEquals(false, Grounding.found("When did you get the order?", "10Month22Day 14:05 List\nBasis: Order details「Delivery」", s))
        assertEquals(false, Grounding.found("When did you get the order?", "10Month23Day 15:05 List\nBasis: Order details「Delivery」", s))
    }

    // Check box、The switch is not in the text.:The checker that saw the screenshot. pass Time count,Mark as a map check
    @Test fun visualStateIsGroundedByImageOnlyWhenAnImageWasSent() = runTest {
        val shown = "Distribution Method\nStandard distribution\n- Get ready for delivery.\n¥12"
        val answer = "Now, the choice is...「Standard distribution」「Selected」,Freight ¥12\nBasis: Distribution Bar"
        val crit = Criteria(listOf("Answer to give the currently selected distribution"), "read", fallback = false)
        val ok = """{"checks": [{"criterion": "Answer to give the currently selected distribution", "status": "met", "quote": "Standard distribution"}], "verdict": "pass", "reason": "The standard distribution in the screenshot is selected."}"""
        val v = Verifier(FakeModel(reply(ok)), FakeModel(reply(ok))).verify("Which kind of delivery is it now?", crit, answer, screen(shown, shot = byteArrayOf(1)))
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(Verifier.IMAGE, v.groundedBy)
        assertEquals(listOf("Selected"), v.notFound)
        // No screenshot.:The same answer can't be verified.
        val noImage = Verifier(FakeModel(reply(ok)), null).verify("Which kind of delivery is it now?", crit, answer, screen(shown))
        assertEquals(Verdict.CannotVerify, noImage.verdict)
        // Text is always text-checked.
        val plain = Verifier(FakeModel(reply(ok)), FakeModel(reply(ok))).verify("Which kind of delivery is it now?", crit, "The choice is...「Standard distribution」\nBasis: Distribution Bar", screen(shown, byteArrayOf(1)))
        assertEquals(null, plain.groundedBy)
    }

    @Test fun timeoutGrowsWithEvidenceAndIsCapped() {
        assertEquals(Verifier.TIMEOUT_MS, Verifier.timeoutMs(500, 0))
        assertTrue(Verifier.timeoutMs(40 * 1024, 1) > Verifier.timeoutMs(500, 1))
        assertTrue(Verifier.timeoutMs(500, 1) > Verifier.timeoutMs(500, 0))
        assertEquals(Verifier.MAX_TIMEOUT_MS, Verifier.timeoutMs(10_000_000, 3))
    }

    @Test fun timeoutRetriesOnceWithTrimmedEvidence() = runTest {
        val bodies = mutableListOf<String>()
        val slowOnce = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                bodies += (messages.single().parts.first() as Part.Text).text
                if (bodies.size == 1) delay(Verifier.MAX_TIMEOUT_MS + 1_000)
                return reply(pass)
            }
        }
        // Each article contains the value in the answer.:Every entry is left when you ask again.,Shorter Excerpt,Keep the action as recent as possible.
        val old = (1..5).map { "Old Read Screen$it\n" + "Word".repeat(1_500) + "\n" + "Word".repeat(1_500) + "\n1561 10,000 heat\n" + "Word".repeat(1_500) }
        val e = Evidence(freshOf(hot), null, ledgerOf(old), (1..30).map { "I'm sorry.${it}Step tap Entry into force" }, protected = false)
        val v = Verifier(slowOnce, null).verify("What's the hot list?", criteria, "The hot list is first.「Why is the sky so blue in the fall?」,156110,000 heat\nBasis: Hot Page", e)
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(2, bodies.size)
        assertTrue("I'm sorry.1Step" in bodies[0] && bodies[0].length < 12_000)
        assertFalse(bodies[1], "I'm sorry.1Step tap" in bodies[1])
        assertTrue("I'm sorry.30Step" in bodies[1] && bodies[1].length < bodies[0].length)
        assertEquals(6, Regex("1561 \u4e07\u70ed\u5ea6").findAll(bodies[1]).count())
    }
}
