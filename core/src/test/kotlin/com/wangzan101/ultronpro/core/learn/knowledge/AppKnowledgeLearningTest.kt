package com.wangzan101.ultronpro.core.learn.knowledge

import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.assembly.knownTools
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppKnowledgeLearningTest {
    private val store = KnowledgeStore(KnowledgeStore.loadBundled())
    private val app = store.byPackage("com.taobao.idlefish")!!
    private val facts = "- The search box at the top of the first page goes into the search page, and results are divided into two labels for goods and users. \n - \"I'm issuing\" on my page lists the goods that I hang out."
    private val unreviewed = TaskState.Succeeded("Viewed", verified = false, reviewed = false)

    /** [results] The results of each step; valid by default. */
    private fun events(vararg results: String = Array(5) { """{"ok":true}""" }, extra: List<RunEvent> = emptyList()): List<RunEvent> {
        val out = mutableListOf<RunEvent>()
        val names = listOf("phone_launch_app", "phone_tap", "phone_tap", "phone_scroll", "phone_tap", "phone_back", "phone_back")
        results.forEachIndexed { i, r ->
            val name = names[i]
            out += RunEvent.ModelReply(i.toLong(), i + 1, "", name,
                if (i == 0) """{"package":"com.taobao.idlefish"}""" else """{"x":500,"y":500}""", null, null, null)
            out += RunEvent.ToolResult((i + 20).toLong(), i + 1, name, r, !r.contains("false") && !r.contains("unchanged"), null)
        }
        return out + extra
    }

    private fun model(reply: String) = FakeModel(ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null))
    private fun request(m: FakeModel) = m.requests.single().single().parts.filterIsInstance<Part.Text>().single().text

    private fun draft(m: FakeModel, ev: List<RunEvent>, end: TaskState = unreviewed, outcome: RunOutcome = RunOutcome.Done,
        current: AppKnowledgeDraft? = null, goal: String = "View idle fish") = runBlocking {
        AppKnowledgeDrafter(m).draft(AppRunInput("r1", goal, end, outcome, ev, knownTools()), app, store.builtIn(app.name), current, "d1", 5)
    }

    @Test fun doneRunAddsFactsWithExistingKnowledgeInRequest() {
        val m = model(facts)
        val d = draft(m, events())!!
        assertEquals(AppKnowledgeStage.Draft, d.stage)
        assertEquals("xianyu", d.appName)
        assertEquals("Free fish", d.display)
        assertEquals(facts, d.markdown)
        assertFalse(d.lesson)
        assertNull(d.revises)
        val req = request(m)
        assertTrue(req, req.contains("Talk to me")) // Internalised text
        assertTrue(req, req.contains("phone_tap"))
    }

    @Test fun nothingWorthAddingYieldsNothing() {
        assertNull(draft(model("NONE"), events()))
        assertNull(draft(model("  "), events()))
    }

    @Test fun repliesThatAreNotAFactListAreRejected() {
        assertNull(draft(model("---\nname: xianyu\n---\n## What is it?\nFree fish."), events()))
        assertNull(draft(model("- Search page point `phone_fly` can fly."), events()))
        assertNull(draft(model((1..20).joinToString("\n") { "- $it is written here." }), events()))
    }

    @Test fun revisionOfCurrentSupplement() {
        val current = AppKnowledgeDraft("d0", "xianyu", "com.taobao.idlefish", "- Old one.", "r0", AppKnowledgeStage.Trial, 1)
        val m = model(facts)
        val d = draft(m, events(), current = current)!!
        assertEquals("d0", d.revises)
        assertTrue(request(m).contains("The old one"))
        // Changed as usual: Not revised
        assertNull(draft(model("- Old one."), events(), current = current))
    }

    @Test fun failureReasonIsSentAsIs() {
        val bad = """{"ok":false,"error":"obscured"}"""
        val m = model("NONE")
        draft(m, events("""{"ok":true}""", bad, bad), TaskState.Failed("I can't find the portal I released", FailKind.GaveUp), RunOutcome.Unknown)
        assertTrue(request(m), request(m).contains("I can't find the portal I released"))
        assertTrue(request(m).contains("not_done"))
    }

    @Test fun verifiedNotesAndAPlainDoneRunAskNothing() {
        val verified = AppKnowledgeDraft("d0", "xianyu", "com.taobao.idlefish", "- Old one.", "r0", AppKnowledgeStage.Verified, 1)
        val m = model(facts)
        assertNull(draft(m, events(), current = verified))
        assertTrue(m.requests.isEmpty())
        // Please do the same
        val bad = """{"ok":false,"error":"obscured"}"""
        assertTrue(draft(model(facts), events("""{"ok":true}""", bad, bad), current = verified) != null)
    }

    @Test fun olderFullAppMdSupplementCanBeRevised() {
        val old = AppKnowledgeDraft("d0", "xianyu", "com.taobao.idlefish", "---\nname: xianyu\n---\n## Interface\nThere is a search entrance at the top of the front page.", "r0", AppKnowledgeStage.Trial, 1)
        assertEquals("- There's a search entrance at the top of the front page.", AppKnowledgeDrafter.facts(old.markdown))
        val m = model("- There's a search entrance at the top of the front page. \n - \"My\" page has \"I'm Released.\"")
        assertEquals("d0", draft(m, events(), current = old)!!.revises)
        assertTrue(request(m).contains("- There's a search entrance at the top of the front page."))
    }

    @Test fun revisionOnTrialShadowsThePreviousOne() {
        val v1 = AppKnowledgeDraft("v1", "xianyu", "p", "- a", "r", AppKnowledgeStage.Verified, 1)
        val v2 = AppKnowledgeDraft("v2", "xianyu", "p", "- b", "r", AppKnowledgeStage.Trial, 2, revises = "v1")
        assertEquals("v2", AppKnowledgeTrial.inUse(listOf(v1, v2), "xianyu")?.id)
        assertEquals("v1", AppKnowledgeTrial.inUse(listOf(v1, v2.copy(stage = AppKnowledgeStage.Archived)), "xianyu")?.id)
        assertEquals("v1", AppKnowledgeTrial.inUse(listOf(v1, v2.copy(stage = AppKnowledgeStage.Draft)), "xianyu")?.id)
    }

    @Test fun failedAndBumpyRunsLearnLessons() {
        val bad = """{"ok":false,"error":"obscured"}"""
        val ok = """{"ok":true}"""
        // I didn't do it. I've been out of my hands for a few steps
        val gaveUp = model(facts)
        val lesson = draft(gaveUp, events(ok, bad, ok), TaskState.Failed("I can't find the portal I released", FailKind.GaveUp), RunOutcome.Unknown)!!
        assertTrue(lesson.lesson)
        val req = request(gaveUp)
        assertTrue(req, req.contains("It didn't work out") && req.contains("obscured"))
        assertTrue(draft(model(facts), events(ok, ok, ok), TaskState.Succeeded("It's just a part of it", verified = false, reviewed = false), RunOutcome.Partial)!!.lesson)
        // It's done, but it's tripped
        val bumpy = draft(model(facts), events(ok, bad, bad))!!
        assertTrue(bumpy.lesson)
        assertTrue(draft(model(facts), events(ok, ok, ok, ok, ok, ok, ok), unreviewed)!!.lesson) // He returned twice
    }

    @Test fun runsThatTeachNothingAboutTheAppAskNoModel() {
        val ok = """{"ok":true}"""
        val cases = listOf(
            Triple(events(), TaskState.Cancelled as TaskState, RunOutcome.Unknown),
            Triple(events(), unreviewed, RunOutcome.Unknown),
            Triple(events(), TaskState.Succeeded("ok", verified = false, note = "x"), RunOutcome.Done), // Checking out or not
            Triple(events(), TaskState.Failed("Model error", FailKind.Model), RunOutcome.Unknown),
            Triple(events(ok, ok, ok), unreviewed, RunOutcome.Done), // It's done well. It's too little
            Triple(events(ok, ok), TaskState.Failed("x", FailKind.GaveUp), RunOutcome.Unknown), // I'll stop at one or two steps
            Triple(events(extra = listOf(RunEvent.Takeover(50, "login", "skipped", 10, 0))), unreviewed, RunOutcome.Done),
            Triple(events(extra = listOf(RunEvent.Takeover(50, "payment", "user_finished", 10, 4))), unreviewed, RunOutcome.Done),
            Triple(events(extra = listOf(RunEvent.Replay(50, "r", 1, 3, true, ""))), unreviewed, RunOutcome.Done),
        )
        for ((ev, end, outcome) in cases) {
            val m = model(facts)
            assertNull("$end $outcome", draft(m, ev, end, outcome))
            assertTrue("$end $outcome", m.requests.isEmpty())
        }
    }

    @Test fun touchedAppsAreThoseActedIn() {
        val ev = events() + listOf(
            RunEvent.ModelReply(80, 9, "", "phone_launch_app", """{"package":"com.tencent.mm"}""", null, null, null),
            RunEvent.ToolResult(81, 9, "phone_launch_app", """{"ok":true}""", true, null),
            RunEvent.ModelReply(82, 10, "", "phone_launch_app", """{"package":"com.unknown.app"}""", null, null, null),
            RunEvent.ToolResult(83, 10, "phone_launch_app", """{"ok":true}""", true, null),
        )
        assertEquals(listOf("xianyu", "wechat"), AppKnowledgeDrafter.touched(ev, knownTools(), store).map { it.name })
    }

    @Test fun lessonsNeedTwoBadTrialsInARow() {
        val done = AppKnowledgeDraft("d1", "xianyu", "p", facts, "r", AppKnowledgeStage.Trial, 1)
        assertEquals(AppKnowledgeStage.Verified, AppKnowledgeTrial.next(done, good = true).stage)
        assertEquals(AppKnowledgeStage.Archived, AppKnowledgeTrial.next(done, good = false).stage)
        val lesson = done.copy(lesson = true)
        val once = AppKnowledgeTrial.next(lesson, good = false)
        assertEquals(AppKnowledgeStage.Trial, once.stage)
        assertEquals(AppKnowledgeStage.Archived, AppKnowledgeTrial.next(once, good = false).stage)
        assertEquals(AppKnowledgeStage.Verified, AppKnowledgeTrial.next(once, good = true).stage)
    }
}
