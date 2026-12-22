package com.wangzan101.ultronpro.core.run.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunEventClipTest {
    @Test fun resultUnderCapIsKept() {
        val s = "x".repeat(RunEvent.MAX_FIELD * 5)
        assertEquals(s, RunEvent.clipResult(s))
    }

    @Test fun resultOverCapIsCutWithMarkerNamingOriginalLength() {
        val s = "x".repeat(RunEvent.MAX_RESULT + 10)
        val out = RunEvent.clipResult(s)
        assertTrue(out.startsWith("x".repeat(RunEvent.MAX_RESULT)))
        assertTrue(out, out.endsWith("... (shortened, original ${s.length})"))
    }

    @Test fun plainFieldsStillClippedAtMaxField() {
        assertEquals(RunEvent.MAX_FIELD + "... (shortened)".length, RunEvent.clip("x".repeat(RunEvent.MAX_FIELD + 1)).length)
    }
}
