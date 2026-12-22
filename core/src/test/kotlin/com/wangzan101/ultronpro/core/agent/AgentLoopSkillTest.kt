package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.record.RunSink
import com.wangzan101.ultronpro.core.learn.skills.InMemoryPersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.core.learn.skills.personalSkill
import com.wangzan101.ultronpro.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

class AgentLoopSkillTest {
    private class ListSink : RunSink {
        val events = mutableListOf<RunEvent>()
        override fun event(e: RunEvent) { events += e }
    }

    private fun call(name: String, args: String = "{}") = Part.ToolCall("k$name${args.hashCode()}", name, args)
    private fun reply(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private val finish = com.wangzan101.ultronpro.core.testing.answerReply("ok")
    private val bundled = GuideCatalog.loadBundled()

    private class Run(val requests: List<List<Message>>, val events: List<RunEvent>)

    private fun run(task: String, vararg personal: PersonalSkill, recommend: Boolean = true, script: List<Any> = listOf(finish)): Run {
        val catalog = GuideCatalog.withPersonal(bundled, InMemoryPersonalSkills(*personal))
        val model = FakeModel(*script.toTypedArray())
        val sink = ListSink()
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), skills = catalog), "B", sink = sink,
                skills = catalog, recommendSkills = recommend).run(task)
        }
        return Run(model.requests, sink.events)
    }

    private fun List<Message>.userTexts() = filter { it.role == Role.User }.map { it.plainText() }
    private fun List<Message>.index() = userTexts().filter { it.startsWith(SKILL_INDEX_HEADER) || it.startsWith(KNOWLEDGE_INDEX_HEADER) }
    private fun List<Message>.skillLines() = index().flatMap { it.substringAfter(SKILL_INDEX_HEADER + "\n", "").lines() }.filter { it.startsWith("- ") }
    private val zhihu = personalSkill("zhihu-collections", display = "View list of collections", description = "Opens up my collection, counting the collections and bars",
        extraMeta = "aliases: [Known collection folders, my collections, collections] \n")

    @Test fun knowledgeIndexStillByTaskWords() {
        val r = run("Check your cell phone with a free fish, send a little message to Wang, and search it")
        val idx = r.requests.first().index().single()
        // Knowledge and skills are under their own headings (which tool is used to read the full text in the title)
        assertTrue(idx.lines().first() == KNOWLEDGE_INDEX_HEADER && idx.lines().any { it.startsWith("- app:xianyu (free fish):") })
        assertTrue(SKILL_INDEX_HEADER in idx.lines())
        // Index line after the original task
        val texts = r.requests.first().userTexts()
        assertTrue(texts.indexOf(idx) > texts.indexOfFirst { it.startsWith("Use free fish") })
    }

    // The target and skill name are not literally the same: skills are listed in the same way, and the model is used to describe them
    @Test fun allSkillsListedEvenWithoutSharedWords() {
        val r = run("How many collections have I built? Which collections have the most content?", zhihu, personalSkill("a-trip", display = "My trip"))
        val lines = r.requests.first().skillLines()
        val builtIn = bundled.items.filter { it.kind == "skill" }.map { it.name }.sorted()
        assertEquals(builtIn.map { "skill:$it" } + listOf("personal:a-trip", "personal:zhihu-collections"), lines.map { it.removePrefix("- ").substringBefore('(') })
        assertTrue(lines.contains("- personal:zhihu-collections (see list of collections): Open collections, collections and bars"))
        // And it's not about the mission: not the real thing
        assertTrue(run("Turn the screen up a little bit", zhihu).requests.first().skillLines().any { it.startsWith("- personal:zhihu-collections(") })
    }

    @Test fun suspendedAndPendingNotListedTrialMarked() {
        val store = InMemoryPersonalSkills(zhihu.copy(status = SkillStatus.trial), personalSkill("old-one", status = SkillStatus.suspended))
        store.putPending("d1", personalSkill("draft-one"))
        val catalog = GuideCatalog.withPersonal(bundled, store)
        val lines = GuideRecommender.index(catalog, "Whatever")!!.lines()
        assertTrue(lines.any { it.startsWith("- personal:zhihu-collections (see list of collections): [unverified]") })
        assertTrue(lines.none { "old-one" in it || "draft-one" in it })
    }

    // Start with index only. The full text of the personal skills is modelled for the skill_read
    @Test fun noPersonalFullTextAtStart() {
        val mine = personalSkill("lao-ma-msg", body = "# The entrance to \n opens the mail to Mom", display = "Send a message to Mom")
        val r = run("Send a message to Mom saying she'll be late", mine)
        val first = r.requests.first()
        assertTrue(first.userTexts().none { "Open up the mail and find Mom" in it })
        assertTrue(first.userTexts().any { "- personal:lao-ma-msg (message to mom):" in it })
        assertTrue(r.events.none { it is RunEvent.SkillUsed })
    }

    @Test fun skillReadOfPersonalRecordsSkillUsed() {
        val r = run("How many collections have I built?", zhihu, personalSkill("my-trip", display = "My trip"), script = listOf(
            reply(call("skill_read", """{"name":"zhihu-collections"}""")),
            reply(call("knowledge_read", """{"name":"app:wechat"}""")), // Inlined not to remember
            finish,
        ))
        // The full text is given by the result of skill_read
        assertTrue(r.requests.last().any { m -> m.parts.any { it is Part.ToolResult && "Open App" in it.content } })
        val used = r.events.filterIsInstance<RunEvent.SkillUsed>().map { it.name to it.how }
        assertEquals(listOf("zhihu-collections" to "viewed"), used)
    }

    @Test fun indexOffWhenRecommendDisabled() {
        val off = run("Send a message to Mom", personalSkill("lao-ma-msg", display = "Send a message to Mom"), recommend = false)
        assertTrue(off.requests.first().index().isEmpty())
    }
}
