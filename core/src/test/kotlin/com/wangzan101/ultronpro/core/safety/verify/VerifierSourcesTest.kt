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

/** The basis for sandbox tasks and web tasks is not on the mobile phone screen: command output and user responses are also evidence, and Grounding is still verified. */
class VerifierSourcesTest {
    private val criteria = Criteria(listOf("Number of lines answering for file"), "read", fallback = false)
    private val pass = """"checks": ["criterion": "Respond to the number of lines giving the file", "status": "met", "quote": "1287 data.csv"], "verdict": "pass", "reason": "reason": "Output has""""
    private fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)

    private fun sandboxOnly(outputs: List<String>, facts: List<String> = emptyList()) =
        Evidence(freshOf(""), null, ledgerOf(outputs = outputs), listOf("Step 1"), protected = false, appOpened = false,
            userFacts = facts)

    @Test fun commandOutputGroundsTheAnswer() = runTest {
        val m = FakeModel(reply(pass))
        val v = Verifier(m, null).verify("data.csv A few lines.", criteria, "Total 1287 Okay.\nBasis: 「1287 data.csv」",
            sandboxOnly(listOf("run_command \"wc -l 3KT\" exit code 0:\n1287 data.csv")))
        assertEquals(Verdict.Pass, v.verdict)
        val body = (m.requests.single().single().parts.single() as Part.Text).text
        assertTrue(body, "\"kind\":\"output\"" in body && "run_command(wc -l data.csv)" in body)
        assertFalse(body, Verifier.NOTHING_READ in body)
    }

    @Test fun numberMissingFromTheOutputIsNotPass() = runTest {
        val v = Verifier(FakeModel(reply(pass)), null).verify("data.csv A few lines.", criteria, "Total 1300 Okay.\nBasis: 「1300 data.csv」",
            sandboxOnly(listOf("run_command \"wc -l 3KT\" exit code 0:\n1287 data.csv")))
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.NOT_IN_READS, v.reason)
    }

    @Test fun userAnswersAreEvidenceToo() = runTest {
        val c = Criteria(listOf("Answer the budget"), "read", fallback = false)
        val ok = """"checks": ["criterion": "Respond to the budget," "status": "met", "quote": "300"], "verdict": "pass", "reason": "reason": "User says""""
        val v = Verifier(FakeModel(reply(ok)), null).verify("Based on budget", c, "The budget of the 300 dollar, \n, is based on:",
            sandboxOnly(emptyList(), listOf("Ask the user \"How much budget\" and answer: 300")))
        assertEquals(Verdict.Pass, v.verdict)
    }
}
