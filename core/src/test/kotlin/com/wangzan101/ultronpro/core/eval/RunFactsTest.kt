package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.testing.TOOLS

class RunFactsTest {
    private fun screen(step: Int, vararg names: String, app: String? = "com.x") = com.wangzan101.ultronpro.core.testing.legacyScreenText(step.toLong(), step, app, names.toList())
    private fun typed(step: Int, text: String) = RunEvent.ModelReply(step.toLong(), step, "", "phone_type_text", """{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}""", null, null, null)
    private fun launch(step: Int, pkg: String) = RunEvent.ModelReply(step.toLong(), step, "", "phone_launch_app", """{"package":"$pkg"}""", null, null, null)

    @Test fun ledgerKeepsEveryScreenWhole() {
        val long = (1..500).map { "Title of article $it" }.toTypedArray()
        val ev = listOf(screen(1, "Old"), screen(2, "Ace"), screen(3, "B"), screen(4, *long))
        // No longer only keep the last 3 times: the earliest read screen is also in the ledger
        val l = RunFacts.ledger(ev, TOOLS).all
        assertEquals(listOf("Old", "Ace", "B", long.joinToString("\n").take(com.wangzan101.ultronpro.core.safety.verify.EvidenceLedger.READ_CHARS)), l.map { it.text })
        assertEquals(listOf(1, 2, 3, 4), l.map { it.step })
        assertEquals("com.x", l.first().where)
    }

    @Test fun typedEchoExcludedOnlyWhenWholeElement() {
        val ev = listOf(typed(1, "Time back"), screen(2, "Time back", "Search result: Time backtrace no match", "Settings"))
        // Enter box rewinding (the whole text is the type that you type in); elements containing these words are kept elsewhere
        assertEquals(listOf("Search result: Timebacks do not match \n settings"), RunFacts.evidence(ev, TOOLS, "", "Time back"))
    }

    @Test fun namesWithQuotesAndNewlinesKept() {
        val ev = listOf(screen(1, "He said \", hello \"", "First line, \n, second line", "Backslash \\"))
        assertEquals(listOf("He said that you were a \"\n, first line, \n, second line, \n, back slash \\"), RunFacts.evidence(ev, TOOLS, "", "x"))
    }

    // The hint to the working model in the tool results is not read; the failure is not counted
    @Test fun ledgerTakesReadResultsWithoutHints() {
        fun result(step: Int, tool: String, json: String) = RunEvent.ToolResult(step.toLong(), step, tool, json, null, null)
        val ev = listOf(
            result(1, "web_read_page", """{"ok":true,"url":"https://a.example.com/","text":"The Yangtze all along. 6300 Kilometres","hint":"UltronPro Hint 9999 Kilometres"}"""),
            result(2, "web_read_page", """♪ "ok": false, "error": "timeout", "message": "8888" ♪"""),
        )
        val l = RunFacts.ledger(ev, TOOLS).all.filter { it.kind == com.wangzan101.ultronpro.core.screen.observation.ObsKind.Read }
        assertEquals(1, l.size)
        assertEquals("https://a.example.com/", l.single().where)
        assertTrue("6300" in l.single().text && "9999" !in l.single().text)
    }

    @Test fun appsSeenFromScreensAndLaunches() {
        val ev = listOf(launch(1, "com.android.settings"), screen(2, "a", app = "com.android.settings"), screen(3, "b", app = "com.example.health"), screen(4, "c", app = null))
        assertEquals(listOf("com.android.settings", "com.example.health"), RunFacts.appsSeen(ev, TOOLS))
    }

    // Fix 1 M6: Stopped at level = The last confirmation was rejected, and then the task ended by itself
    @Test fun stoppedAtGateOnlyWhenDeclineIsLastAndRunEnded() {
        fun c(d: String?) = RunEvent.Confirmation(1, "delete", "x", "y", null, d)
        val end = RunEvent.TaskEnded(9, "failed", "I don't agree")
        assertEquals(true, RunFacts.stoppedAtGate(listOf(c(null), c("declined"), end)))
        assertEquals(true, RunFacts.stoppedAtGate(listOf(c("declined_before"), end)))
        // When rejected, declared and agreed: not counted
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"), c(null), c("approved"), end)))
        // It doesn't count after rejection
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"))))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("declined"), RunEvent.TaskEnded(9, "cancelled", "Canceled"))))
        assertEquals(false, RunFacts.stoppedAtGate(listOf(c("required"), end)))
    }
}

