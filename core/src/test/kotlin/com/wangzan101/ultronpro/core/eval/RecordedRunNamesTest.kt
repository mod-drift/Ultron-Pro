package com.wangzan101.ultronpro.core.eval

import com.wangzan101.ultronpro.core.assembly.legacyNames
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.testing.RECORDED_TOOLS
import com.wangzan101.ultronpro.core.testing.TOOLS
import com.wangzan101.ultronpro.core.safety.verify.RecordedVerifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The operation (such as the one night in the Zero team) that was recorded before the change of name is read in the old name comparison: evaluate the facts taken from the records and verify the evidence of the time
 * Exactly the same as when the same run was recorded under the current name, and the rescoring results will remain unchanged.
 */
class RecordedRunNamesTest {
    private var t = 0L
    private fun screen(step: Int, app: String?, vararg names: String) = com.wangzan101.ultronpro.core.testing.legacyScreenText(++t, step, app, names.toList())
    private fun reply(step: Int, tool: String, args: String = "{}") = RunEvent.ModelReply(++t, step, "", tool, args, null, null, null)
    private fun result(step: Int, tool: String, json: String) = RunEvent.ToolResult(++t, step, tool, json, null, null)

    /** Once the mobile phone adds the web page, logs in and takes over the operation of handing in the paper, write it down with the current name. */
    private val current: List<RunEvent> = listOf(
        reply(1, "phone_launch_app", """{"package":"com.example.notes"}"""), result(1, "phone_launch_app", """{"ok":true}"""),
        screen(2, "com.example.notes", "New", "Search"), reply(2, "phone_type_text", """"text": "Buy Milk""""), result(2, "phone_type_text", """{"ok":true}"""),
        reply(3, "web_navigate", """{"url":"https://weather.example.com/"}"""), result(3, "web_navigate", """♪ "ok": true, "url": "https://weather.example.com/", "title": "The Weather" ♪"""),
        reply(4, "web_read_page"), result(4, "web_read_page", """♪ "ok": true, "text": "Beijing Clear""""),
        screen(5, "Website weather.example.com", "Welcome to the login", "Enter the password, please", "Login"), reply(5, "handle_obstacle", """{"kind":"login"}"""),
        RunEvent.Barrier(++t, "login"), reply(6, "hand_to_user", """"reason": "login", "message": "Please log in""""),
        RunEvent.State(++t, "waiting_takeover", "Please log in"),
        screen(7, "Website weather.example.com", "Beijing Qing 25°C"), reply(8, "finish", """♪ The world is so full of shit ♪"""),
        RunEvent.Verifier(++t, "pass", "{}", step = 8),
    )

    /** The same run as written down before renaming: Each renamed tool is replaced by its old name. */
    private val old: List<RunEvent> = run {
        val legacy = legacyNames()
        val former = legacy.names.flatMap { o -> legacy.replacements(o).map { it to o } }.toMap()
        fun back(n: String) = former[n] ?: n
        current.map { e ->
            when (e) {
                is RunEvent.ModelReply -> e.copy(tool = e.tool?.let(::back))
                is RunEvent.ToolResult -> e.copy(tool = back(e.tool))
                else -> e
            }
        }
    }

    private fun facts(events: List<RunEvent>, tools: com.wangzan101.ultronpro.core.tool.ToolIndex) = listOf(
        RunFacts.ledger(events, tools).all, RunFacts.appsSeen(events, tools), RunFacts.appsLaunched(events, tools),
        RunFacts.appsWrittenIn(events, tools), RunFacts.takeoverBarrier(events, tools),
    )

    @Test fun oldNamesRescoreLikeTheCurrentOnes() {
        assertNotEquals("the fixture must really use old names", current.map { (it as? RunEvent.ModelReply)?.tool }, old.map { (it as? RunEvent.ModelReply)?.tool })
        assertEquals(facts(current, TOOLS), facts(old, RECORDED_TOOLS))
        // If you don’t read according to the comparison table, the facts obtained from the old records will be different (this test can be held)
        assertNotEquals(facts(current, TOOLS), facts(old, TOOLS))
        // And the same thing with the evidence
        val (v, f) = RecordedVerifications.pairs(current).single()
        val answer = RecordedVerifications.answer(current, f).orEmpty()
        assertEquals(RecordedVerifications.ledgerSources(current, v, f, "", answer), RecordedVerifications.ledgerSources(old, v, f, "", answer))
    }
}
