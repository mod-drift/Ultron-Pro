package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.core.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CallSummaryGeneratorTest {
    private class FakeModel(private val response: String) : ChatModel {
        override val capabilities = Capabilities(false, false, 4096, false)
        var received = ""
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            received = messages.flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString { it.text }
            assertTrue(system.contains("Request cannot be written as a commitment"))
            assertTrue(tools.isEmpty())
            return ModelReply(listOf(Part.Text(response)), StopReason.EndTurn, null)
        }
    }

    @Test fun parsesStructuredSummaryAndLimitsUntrustedOutput() = runBlocking {
        val model = FakeModel("""The summary reads: "purpose": "Recognition of maintenance time", "highlights": ["Friday at door"], "conclusion": "Unscheduled", "uncertainties": "uncertainties": ["Specific time to confirm"], "actions": [{"text": "Recognition confirmation time"], "status": "PENDING"}""")
        val result = CallSummaryGenerator.generate(model, listOf(CallTranscriptLine("caller", "Call me Friday, and confirm it later.")))
        assertEquals("Confirm maintenance time", result?.purpose)
        assertEquals(CallFollowUp.Status.PENDING, result?.actions?.single()?.status)
        assertTrue(model.received.contains("Please contact me on Friday"))
    }

    @Test fun generatesSummaryAndDraftInOneRequestAndBoundsDraft() = runBlocking {
        var calls = 0
        val model = object : ChatModel {
            override val capabilities = Capabilities(false, false, 4096, false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                calls++
                assertTrue(tools.isEmpty())
                assertTrue(system.contains("You can't write the word of the other person as a promise of the master"))
                return ModelReply(listOf(Part.Text("""{"purpose":"Confirmation of request for quotations","followUpDraft":"  ${"Word".repeat(800)}  "}""")), StopReason.EndTurn, null)
            }
        }
        val result = CallSummaryGenerator.generate(model, listOf(CallTranscriptLine("caller", "Please send an offer. Time to confirm")))!!
        assertEquals(1, calls)
        assertEquals("Confirmation of request for quotations", result.purpose)
        assertEquals(CallHistory.MAX_DRAFT_LENGTH, result.followUpDraft!!.length)
    }

    @Test fun absentBlankOrMalformedDraftKeepsSummaryWithoutInventingMessage() = runBlocking {
        for (field in listOf("", ",\"followUpDraft\":null", ",\"followUpDraft\":\"  \"", ",\"followUpDraft\":{}")) {
            val result = CallSummaryGenerator.generate(FakeModel(""""purpose": "Cool" $field"""), listOf(CallTranscriptLine("caller", "Hello")))!!
            assertEquals("- The cold", result.purpose)
            assertNull(result.followUpDraft)
        }
    }

    @Test fun outgoingSummaryNamesTheOtherPartyAsRecipient() = runBlocking {
        val model = FakeModel("{}")
        CallSummaryGenerator.generate(model, listOf(CallTranscriptLine("caller", "Hello")), CallDirection.OUTGOING)
        assertTrue(model.received.startsWith("Answerer:"))
    }

    @Test fun malformedReplyFailsWithoutInventingFields() = runBlocking {
        assertNull(CallSummaryGenerator.generate(FakeModel("That phone call is good."), listOf(CallTranscriptLine("caller", "Hello"))))
    }

    @Test fun deviceKeySubmissionIsNotAttributedToEitherParty() = runBlocking {
        val model = FakeModel("{}")
        CallSummaryGenerator.generate(model, listOf(
            CallTranscriptLine("system", "3 keys submitted, awaiting response"),
            CallTranscriptLine("caller", "Please select the business"),
        ))
        assertEquals("Caller: Select your business", model.received)
        val onlyStatus = FakeModel("{}")
        assertNull(CallSummaryGenerator.generate(onlyStatus, listOf(CallTranscriptLine("system", "Submitted Key"))))
        assertTrue(onlyStatus.received.isEmpty())
    }

    @Test fun emptyTranscriptDoesNotCallModel() = runBlocking {
        val model = FakeModel("{}")
        assertNull(CallSummaryGenerator.generate(model, emptyList()))
        assertTrue(model.received.isEmpty())
    }

    @Test fun currentConsentIsRequiredBeforeSubmittingTranscript() = runBlocking {
        val model = FakeModel(""""purpose": "Maintenance"""")
        val transcript = listOf(CallTranscriptLine("caller", "Please arrange for maintenance"))
        var enabled = false
        assertNull(CallSummaryGenerator.generate(model, transcript, canSend = { enabled }))
        assertTrue(model.received.isEmpty())

        enabled = true
        assertEquals("Maintenance", CallSummaryGenerator.generate(model, transcript, canSend = { enabled })?.purpose)
        assertTrue(model.received.contains("Please arrange for maintenance"))
    }
}
