package com.wangzan101.ultronpro.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cleaning and restoration when the model spits tool call markers into the text.
 * The sample output is based on actual leaks seen (double vertical bar DSML, call name memory_write, a tool that does not exist).
 */
class LeakedToolMarkupTest {
    private val bars = "｜｜"
    private val dsml = "<${bars}DSML${bars} calls>" +
        "<${bars}DSML${bars} invoke name=\"memory_write\">" +
        "<${bars}DSML${bars} parameter name=\"content\" string=\"true\">Price obtained=KRW×0.9160125-2681.25</${bars}DSML${bars} parameter>" +
        "<${bars}DSML${bars} parameter name=\"reason\" string=\"true\">The user requested to write the formula into memory</${bars}DSML${bars} parameter>" +
        "</${bars}DSML${bars} invoke></${bars}DSML${bars} calls>"

    @Test fun recoversDoubledPipeDsmCalls() {
        val scan = LeakedToolMarkup.scan(dsml)
        assertEquals(1, scan.calls.size)
        assertEquals("memory_write", scan.calls[0].name)
        assertEquals("", scan.text)
        val args = Json.parseToJsonElement(scan.calls[0].argsJson).jsonObject
        assertEquals("At Hand Price = Korean Won x 0.9160125-2681.25", args["content"]!!.jsonPrimitive.content)
        assertEquals("User requests to write the formula into memory", args["reason"]!!.jsonPrimitive.content)
    }

    @Test fun recoversCanonicalSinglePipeAndJsonParameter() {
        val text = "<｜DSML｜invoke name=\"phone_tap\">" +
            "<｜DSML｜parameter name=\"ref\" string=\"true\">a1</｜DSML｜parameter>" +
            "<｜DSML｜parameter name=\"count\" string=\"false\">3</｜DSML｜parameter>" +
            "</｜DSML｜invoke>"
        val scan = LeakedToolMarkup.scan(text)
        assertEquals("phone_tap", scan.calls.single().name)
        val args = Json.parseToJsonElement(scan.calls.single().argsJson).jsonObject
        assertEquals("a1", args["ref"]!!.jsonPrimitive.content)
        assertEquals("3", args["count"]!!.jsonPrimitive.content)
    }

    @Test fun stripsWrapperOnlyMarkup() {
        val scan = LeakedToolMarkup.scan("<${bars}DSML${bars} calls>\n<${bars}DSML${bars} function_calls>\nIt's a nice day.")
        assertTrue(scan.calls.isEmpty())
        assertEquals("It's a nice day", scan.text)
    }

    @Test fun keepsTextAroundTheMarkup() {
        val text = "Let's start with a \n$dsml\n"
        val scan = LeakedToolMarkup.scan(text)
        assertEquals(1, scan.calls.size)
        assertTrue(scan.text.contains("Let me say something first"))
        assertTrue(scan.text.contains("There's one more line"))
        assertFalse(scan.text.contains("DSML"))
    }

    @Test fun recoversJsonToolCallBlock() {
        val text = "<tool_call>\n{\"name\":\"phone_tap\",\"arguments\":{\"ref\":\"a1\"}}\n</tool_call>"
        val scan = LeakedToolMarkup.scan(text)
        assertEquals("phone_tap", scan.calls.single().name)
        assertEquals("{\"ref\":\"a1\"}", scan.calls.single().argsJson)
        assertEquals("", scan.text)
    }

    @Test fun plainTextIsUntouched() {
        val text = "2 < 3It's a nice day. <b> Tags, too."
        val scan = LeakedToolMarkup.scan(text)
        assertEquals(text, scan.text)
        assertTrue(scan.calls.isEmpty())
        assertEquals(text, LeakedToolMarkup.stripMarkup(text))
    }

    /** There is `<` in the text and the word DSML is mentioned, but it is not a mark: not a word is stripped. */
    @Test fun textMentioningDsmlAfterALessThanIsUntouched() {
        val text = "Compared to a<b, by the way, to DSML,"
        assertEquals(text, LeakedToolMarkup.stripMarkup(text))
        assertEquals(text, LeakedToolMarkup.scan(text).text)
    }

    /** The incomplete half end tag will not be displayed either. */
    @Test fun partialClosingTagIsHiddenInPreview() {
        assertEquals("Let me check.", LeakedToolMarkup.stripMarkup("Let me check.</${bars}DSM"))
    }

    /** `<tool_call>` is not legal JSON (such as XML writing): leave it as it is and hand it over to AgentLoop’s missed call check, without stripping it down to just the previous sentence. */
    @Test fun unparsableToolCallBlockIsKept() {
        val text = "Let me check.\n<tool_call>\n<function=phone_observe>\n</function>\n</tool_call>"
        val reply = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, null)
        assertEquals(reply, LeakedToolMarkup.repair(reply))
    }

    @Test fun repairTurnsLeakedMarkupIntoToolUse() {
        val reply = ModelReply(listOf(Part.Text(dsml)), StopReason.EndTurn, null)
        val fixed = LeakedToolMarkup.repair(reply)
        assertEquals(StopReason.ToolUse, fixed.stopReason)
        assertTrue(fixed.parts.none { it is Part.Text })
        val call = fixed.parts.filterIsInstance<Part.ToolCall>().single()
        assertEquals("memory_write", call.name)
        assertTrue(call.id.isNotEmpty())
    }

    @Test fun repairLeavesNormalReplyAlone() {
        val reply = ModelReply(listOf(Part.Text("Okay, we got it")), StopReason.EndTurn, null)
        assertEquals(reply, LeakedToolMarkup.repair(reply))
    }

    @Test fun repairKeepsThinkingAndTextAlongsideRecoveredCall() {
        val reply = ModelReply(
            listOf(Part.Thinking("Think about it."), Part.Text("Let me check.\n$dsml"), Part.Text("Wait a minute.")),
            StopReason.EndTurn, null,
        )
        val fixed = LeakedToolMarkup.repair(reply)
        assertEquals(StopReason.ToolUse, fixed.stopReason)
        assertTrue(fixed.parts.contains(Part.Thinking("Think about it")))
        val text = fixed.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        assertTrue(text.contains("Let me check"))
        assertTrue(text.contains("Wait a minute"))
        assertFalse(text.contains("DSML"))
        assertEquals(1, fixed.parts.filterIsInstance<Part.ToolCall>().size)
    }

    @Test fun streamingPreviewNeverShowsMarkup() {
        // The current preview is swiped by cumulative text, and the frame before the drop is not coded
        val frames = listOf(
            "Ikushita Ikushita\n<${bars}DSML",
            "Ikushita Ikki\n$dsml",
        )
        for (f in frames) assertFalse(LeakedToolMarkup.stripMarkup(f).contains("DSML"))
    }
}
