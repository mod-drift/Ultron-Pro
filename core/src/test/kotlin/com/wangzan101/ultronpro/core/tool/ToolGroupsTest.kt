package com.wangzan101.ultronpro.core.tool

import com.wangzan101.ultronpro.core.agent.AgentLoop
import com.wangzan101.ultronpro.core.agent.SystemPrompt
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.cap.sandbox.FakeSandbox
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.prompt.Prompts
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.core.run.RunProvenance
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.fakeModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tools are divided into two layers: common tools that are always there plus the entrance of each group (short description). When a group is used for the first time, the entire group (full text) is expanded and left until the end of the task;
 * The order is fixed, and the expansion only changes the part starting from that group; at the beginning, the groups used in the previous round and the workspace files brought are pre-expanded.
 */
class ToolGroupsTest {
    private var seq = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("g${++seq}", name, args)
    private fun all() = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" })
    private fun names(specs: List<ToolSpec>) = specs.map { it.name }

    /** Only sent to the model during chat: general tools (excluding taking over, reporting obstacles, and reviewing the screen) plus entrances to each ability. */
    private val chatOnly = listOf(
        "wait", "ask_user", "request_confirmation", "end_not_done",
        "phone_system_command", "phone_list_apps", "phone_launch_app", "phone_take_user_app", "phone_set_alarm", "phone_set_timer", "phone_add_calendar_event",
        "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command",
    )

    @Test fun chatOnlyGetsBaseAndEntries() {
        val d = all()
        assertEquals(chatOnly, names(d.offeredNow()))
        assertEquals(emptySet<String>(), d.expanded)
        // Use a short description when closing the entry, and the parameters are the same as the full text.
        val now = d.offeredNow().associateBy { it.name }
        val full = d.definitions().associateBy { it.name }
        for (e in listOf("phone_launch_app", "phone_list_apps", "phone_set_alarm", "phone_set_timer", "phone_add_calendar_event", "phone_calendar_bulk_insert", "web_navigate", "web_read_page", "run_command")) {
            assertEquals(Prompts.entry(e), now.getValue(e).description)
            assertEquals(full.getValue(e).parametersJsonSchema, now.getValue(e).parametersJsonSchema)
            assertTrue(e, now.getValue(e).description.length < full.getValue(e).description.length)
        }
        // All tools (expand each group) one at a time
        assertTrue(names(d.definitions()).containsAll(listOf("phone_tap", "web_tap", "read_file", "hand_to_user", "handle_obstacle", "view_past_screens")))
    }

    /**
     * It is a tool that can be used without relying on the screen. The model must know that it exists when it is stored: either it is the entrance, or it is named in the entrance instructions or system prompts sent to the model.
     * The missing model will be hard-tested with other tools (#1045: no phone_system_command, run_command in sandbox, pm, settings, no channel).
     * The entry point says "To bring out the screen" when you want to read the screen, open the App or the web page.
     */
    @Test fun offScreenToolsAreNamedWhileTheirGroupIsFolded() {
        val d = allCapabilitiesDispatcher()
        val now = d.offeredNow()
        val shown = names(now).toSet()
        val folded = (now.map { it.description } + d.promptSections(now)).joinToString("\n")
        val unnamed = d.definitions().map { it.name }
            .filter { it !in shown && d.offScreen(it) && !Regex("\\b$it\\b").containsMatchIn(folded) }
        assertEquals(emptyList<String>(), unnamed)
        // Andre shell and Sandbox: The shell on the phone was also there when it was in it, and the entrance to the sandbox indicated that it was not shell on the phone
        assertTrue("phone_system_command" in shown)
        assertTrue(now.first { it.name == "run_command" }.description.contains("not the phone's own Android shell"))
    }

    @Test fun entryCallExpandsItsGroup() = runTest {
        val d = all()
        val r = d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content
        assertTrue("phone" in r["moreTools"]!!.jsonPrimitive.content)
        assertEquals(setOf("phone"), d.expanded)
        val now = d.offeredNow()
        // The whole group and the general tools that are only available when there's a screen are here
        assertTrue(names(now).containsAll(listOf("phone_observe", "phone_tap", "hand_to_user", "handle_obstacle", "view_past_screens")))
        assertEquals(d.definitions().single { it.name == "phone_launch_app" }, now.single { it.name == "phone_launch_app" })
        // The web page, the sandbox, it's still in the house
        assertFalse("web_tap" in names(now))
        assertEquals(Prompts.entry("web_navigate"), now.single { it.name == "web_navigate" }.description)
        // I'll call you back
        assertNull(d.execute(call("phone_launch_app", """{"package":"com.x"}""")).content["moreTools"])
        assertEquals(setOf("phone"), d.used)
    }

    @Test fun readersAloneDoNotExpand() = runTest {
        val d = all()
        d.execute(call("phone_list_apps"))
        // An alarm clock, a clock, enough: no cell phone sets
        d.execute(call("phone_set_alarm", """{"hour":9,"minute":40}"""))
        d.execute(call("phone_set_timer", """{"seconds":600}"""))
        d.execute(call("phone_calendar_bulk_insert", """{"events":[{"title":"t","start":"2026-11-02T14:30"}]}"""))
        d.execute(call("web_read_page", """{"url":"https://example.com"}"""))
        assertEquals(emptySet<String>(), d.expanded)
        assertEquals(emptySet<String>(), d.used)
        assertEquals(chatOnly, names(d.offeredNow()))
    }

    @Test fun collapsedToolCalledFromMemoryRunsAndExpands() = runTest {
        val d = all()
        // The model doesn't see phone_observe. It's on memory: as usual, cell phones are active
        val r = d.execute(call("phone_observe")).content
        assertEquals("true", r["ok"]!!.jsonPrimitive.content)
        assertTrue(r["moreTools"] != null)
        assertEquals(setOf("phone"), d.expanded)
        // Parameters are also spread out in error: next time, the full text is read and changed
        val w = d.execute(call("web_tap", """{"bogus":1}""")).content
        assertEquals("false", w["ok"]!!.jsonPrimitive.content)
        assertTrue(w["moreTools"] != null)
        assertEquals(setOf("phone", "web"), d.expanded)
    }

    @Test fun orderIsFixedAndExpandingOnlyChangesFromItsGroup() = runTest {
        val d = all()
        val collapsed = d.offeredNow()
        d.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        val web = d.offeredNow()
        d.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val both = d.offeredNow()
        d.execute(call("run_command", """{"command":"ls"}"""))
        val everything = d.offeredNow()
        // The ones that are always there are always at the front and remain unchanged word for word.
        val base = collapsed.takeWhile { it.name !in setOf("phone_system_command", "phone_list_apps", "phone_launch_app") }
        for (l in listOf(web, both, everything)) assertEquals(base, l.take(base.size))
        // Open the web page first and then the mobile phone, the same as the other way around: the order only looks at the group, not the order of expansion.
        assertEquals(both, toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" }).also {
            it.expand("phone"); it.expand("web")
        }.offeredNow())
        // Expand sandbox (last in) only at the end: the previous cell phone, web page, and each group of pages remain the same word for word
        val runCommandAt = both.indexOfFirst { it.name == "run_command" }
        assertEquals(both.take(runCommandAt), everything.take(runCommandAt))
        // Each set is in place: the whole set of tools (in order of order)
        assertEquals(d.definitions().map { it.name }.toSet(), names(everything).toSet())
        assertEquals(everything, d.offeredNow(all = true))
        // The screen-based utility sets are always in the back, the cell phone sets
        val i = names(everything)
        assertTrue(i.indexOf("end_not_done") < i.indexOf("hand_to_user") && i.indexOf("view_past_screens") < i.indexOf("phone_observe"))
    }

    @Test fun batchSpecGoesWithScreenGroups() {
        val d = all()
        val batch = ToolSpec("do_steps", "d", "{}")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("sandbox")
        assertFalse("do_steps" in names(d.offeredNow(listOf(batch))))
        d.expand("web")
        val now = names(d.offeredNow(listOf(batch)))
        // Line up at the end of the screened utility group, followed by the cell phone group (sitting, only entrance)
        assertEquals(now.indexOf("handle_obstacle") + 1, now.indexOf("do_steps"))
        assertEquals("phone_system_command", now[now.indexOf("do_steps") + 1])
    }

    @Test fun preloadRules() {
        // Groups used in the previous round
        assertEquals(listOf("phone", "web"), all().preload("Take another look", listOf("web", "phone")))
        // Bring the papers from the work area.(It says in annex I /workspace/ Path Down)
        assertEquals(listOf("sandbox"), all().preload("Summarizing \n Annex: /workspace/inbox/a.pdf (12 KB)", emptyList()))
        // Asked from the browser page to a page: that page is already the current tab
        val page = com.wangzan101.ultronpro.core.agent.AttachedPage.compose(com.wangzan101.ultronpro.core.agent.AttachedPage.Page("https://shop.example.com/", "Shop"), "Pick one")
        assertEquals(listOf("web"), all().preload(page, emptyList()))
        // Device does not support sandboxes: do not expand
        val none = toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.Unsupported("x86")), workspace = { "w" })
        assertEquals(emptyList<String>(), none.preload("Annex: /workspace/inbox/a.pdf", listOf("sandbox")))
        // The group that doesn't have this mission is not going to be open; nothing is going to be left behind
        assertEquals(emptyList<String>(), toolDispatcher(FakeScreen()).preload("Look at that", listOf("web")))
        assertEquals(emptyList<String>(), all().preload("1+1 equals what?", emptyList()))
    }

    @Test fun loopPreloadsFromPreviousTurnAndRecordsUsedGroups() = runTest {
        val m = fakeModel("main") { call("phone_launch_app", "package" to "com.x"); answer("Okay") }
        val loop = AgentLoop(m, all(), SystemPrompt.identity())
        loop.run("Open it")
        assertEquals(setOf("phone"), loop.usedGroups)
        // Next round with the last phone: the first request for a first call is a whole set of mobile tools and cell phones
        val m2 = fakeModel("main") { answer("Okay") }
        AgentLoop(m2, all(), SystemPrompt.identity()).run("Take another look", listOf(Turn("Open it", "Okay", "succeeded", groups = loop.usedGroups.toList())))
        val first = m2.requests.first()
        assertTrue("phone_tap" in first.tools.map { it.name })
        assertFalse("web_tap" in first.tools.map { it.name })
        assertTrue(SystemPrompt.read("phone").lineSequence().first() in first.system)
    }

    @Test fun childAndScheduledRunsUseTheSameLayers() = runTest {
        // The side mission has a web page and sandbox (no cell screen): as with the main mission, only the entrance, and only the main task
        val child = toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(), workspace = { "w" },
            runSpec = RunSpec(RunId("c"), "Cha", "t", provenance = RunProvenance(RunOrigin.Child, Attendance.Unattended),
                capabilities = setOf("web", "sandbox"), parallelChild = true))
        val start = names(child.offeredNow())
        assertEquals(listOf("web_navigate", "web_read_page"), start.filter { it.startsWith("web_") || it.startsWith("phone_") })
        assertTrue("run_command" in start)
        assertTrue(child.expanded.isEmpty())
        child.execute(call("web_navigate", """{"url":"https://example.com"}"""))
        assertEquals(setOf("web"), child.expanded)
        assertTrue("web_observe" in names(child.offeredNow()) && "web_tap" in names(child.offeredNow()))
        // Time-triggered mission (no one present): take over, the rest are equally layered
        val scheduled = toolDispatcher(FakeScreen(), web = FakeWebPort(), runSpec = RunSpec(RunId("s"), "Cha", "t",
            provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended)))
        assertFalse("phone_observe" in names(scheduled.offeredNow()))
        scheduled.execute(call("phone_launch_app", """{"package":"com.x"}"""))
        val now = names(scheduled.offeredNow())
        assertTrue("phone_observe" in now && "handle_obstacle" in now && "hand_to_user" !in now)
    }
}
