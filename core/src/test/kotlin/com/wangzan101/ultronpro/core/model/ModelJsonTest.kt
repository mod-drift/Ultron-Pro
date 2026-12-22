package com.wangzan101.ultronpro.core.model

import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.model.ModelJson.field
import com.wangzan101.ultronpro.core.safety.verify.Criteria
import com.wangzan101.ultronpro.core.safety.verify.Evidence
import com.wangzan101.ultronpro.core.safety.verify.Verdict
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The models turn back the JSONs in a different way: a tolerance reading, not a question again, just JSON. */
class ModelJsonTest {
    private val verdict = """{"checks": [{"criterion": "Electricity", "status": "met", "quote": "86%"}], "verdict": "pass", "reason": "It's on the screen."}"""

    @Test fun readsObjectsInTheShapesModelsReplyIn() {
        val shapes = listOf(
            verdict,
            "```json\n$verdict\n```",
            "Okay, the verification results are as follows:\n$verdict\nAbove. ",
            // Behind objects is a note with brackets: cannot be taken from the first {to the last}
            "$verdict\nNote: The citation format is {original}.",
            // There's a box that doesn't have a JSON
            "Answering in checks, verdict} format: $verdict",
            // The brackets in the string do not mix the square
            """{"checks": [{"criterion": "Title contains } and {", "status": "met", "quote": "a}b{"}], "verdict": "pass", "reason": "x"}""",
        )
        for (s in shapes) assertTrue(s, Verifier.parse(s)?.verdict == Verdict.Pass)
        assertNull(ModelJson.firstObject("No, no, no, no, no, no, no, no, no, no, no, no, no, no"))
        assertNull(ModelJson.firstObject("Bad"))
    }

    @Test fun keyVariantsAreAccepted() {
        val o = ModelJson.firstObject("""{"Final_Verdict": "x", "VERDICT": "pass"}""")!!
        assertEquals("pass", o.field("verdict")!!.jsonPrimitive.content)
        val v = Verifier.parse("""♪ "Checks": ["Criterion": "Status": "MET", "Quote": "86" ♪ ♪ Verdict: "Pass" and "Reason": "ok" ]""")!!
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals("met", v.checks.single().status)
    }

    @Test fun verifierRetriesOnceAskingForJsonOnly() = runTest {
        val criteria = Criteria(listOf("Electricity"), "read", fallback = false)
        val ev = Evidence(com.wangzan101.ultronpro.core.safety.verify.freshOf("Current App: sets \n charge %"), null, com.wangzan101.ultronpro.core.safety.verify.EvidenceLedger(), emptyList(), protected = false)
        fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
        val m = FakeModel(reply("I think it's adopted."), reply(verdict))
        val v = Verifier(m, null).verify("- Let's see how much electricity we got", criteria, "Electricity 86%\n: \"86%\"", ev)
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(2, m.requests.size)
        assertEquals(ModelJson.JSON_ONLY, (m.requests[1].last().parts.single() as Part.Text).text)
        // I can't read it twice: I couldn't verify it, because I told you the truth
        val bad = Verifier(FakeModel(reply("Pass"), reply("Or through?")), null).verify("- Let's see how much electricity we got", criteria, "Electricity 86%\n: \"86%\"", ev)
        assertEquals(Verdict.CannotVerify, bad.verdict)
        assertEquals("The checker's response cannot be deciphered", bad.reason)
    }
}
