package com.wangzan101.ultronpro.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionOutcomeTest {
    @Test fun parsesCheckedResultAndRejectsUnclearReply() {
        assertEquals(ConditionOutcome.Checked(true, "Found new messages"),
            ConditionOutcome.parse("""♪ "met": ♪ true, "evidence": "Find new news" ♪"""))
        assertEquals(ConditionOutcome.Checked(false, null),
            ConditionOutcome.parse("```json\n{\"met\":false}\n```"))
        assertTrue(ConditionOutcome.parse("Not yet") is ConditionOutcome.Error)
        assertTrue(ConditionOutcome.parse("""{"met":"false"}""") is ConditionOutcome.Error)
    }

    @Test fun readsObservedValueForNextComparison() {
        assertEquals(ConditionOutcome.Checked(false, "Minimum flight-page price", "Minimum 620"),
            ConditionOutcome.parse("""♪ "met": "false", "value": "Lmmbly 620", "evidence": "Flip Page Minimum" ♪"""))
        assertEquals("620", (ConditionOutcome.parse("""{"met":true,"value":620}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":null}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":"  "}""") as ConditionOutcome.Checked).value)
        val long = ConditionOutcome.parse("""{"met":true,"value":"${"Price".repeat(200)}"}""") as ConditionOutcome.Checked
        assertEquals(ConditionOutcome.VALUE_MAX, long.value!!.length)
    }

    // When evidence is JSON null, it is treated as none, not a string "null"
    @Test fun nullEvidenceIsAbsent() {
        assertEquals(ConditionOutcome.Checked(true, null), ConditionOutcome.parse("""{"met":true,"evidence":null}"""))
    }

    // Observation values to plan page and next hint: line breaks, tabs synthesize a space, remove the format characters such as direction control
    @Test fun observedValueIsFlattenedAndStripped() {
        assertEquals("Minimum ¥620 (Including taxes)", (ConditionOutcome.parse("{\"met\":true,\"value\":\"Minimum\\n¥620\\t(Including taxes)\"}") as ConditionOutcome.Checked).value)
        assertEquals("620", (ConditionOutcome.parse("{\"met\":true,\"value\":\"\\u202E620\\u200B\"}") as ConditionOutcome.Checked).value)
        assertEquals("Minimum ¥620 Including taxes", (ConditionOutcome.parse("{\"met\":true,\"value\":\"Minimum\\u3000¥620\\u2028Including taxes\\u00A0\"}") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":{"a":1}}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":[1]}""") as ConditionOutcome.Checked).value)
    }

    // Intersect by character: emoji will not be cut in half
    @Test fun observedValueIsCutByCharactersNotCodeUnits() {
        val v = (ConditionOutcome.parse("{\"met\":true,\"value\":\"${"😀".repeat(100)}\"}") as ConditionOutcome.Checked).value!!
        assertEquals(ConditionOutcome.VALUE_MAX, v.codePointCount(0, v.length))
        assertFalse(Character.isHighSurrogate(v.last()))
    }

    // Based on the same truncation by character: when the truncation point falls in the middle of the emoji, no half of the proxy pair is left
    @Test fun evidenceIsCutByCharactersNotCodeUnits() {
        val e = (ConditionOutcome.parse("{\"met\":true,\"evidence\":\"${"a".repeat(499)}${"😀".repeat(3)}\"}") as ConditionOutcome.Checked).evidence!!
        assertEquals(500, e.codePointCount(0, e.length))
        assertEquals("a".repeat(499) + "😀", e)
        assertFalse(Character.isHighSurrogate(e.last()))
    }
}
