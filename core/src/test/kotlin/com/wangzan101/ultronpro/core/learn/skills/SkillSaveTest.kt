package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.assembly.toolDispatcher
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.GuideView
import com.wangzan101.ultronpro.core.learn.memory.UserUtterances
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.Attendance
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.tool.execute
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillSaveTest {
    private val bundled = GuideCatalog.loadBundled()
    private val ask = "I need a skill: some coffee, check the coupons and put a bill"

    private fun md(name: String = "order-coffee", steps: String = "1. Open coffee. App\n2") = """
        |---
        |name: $name
        display:, order coffee
        |description: for coffee for users
        aliases:
        |---
        # entrance
        ♪ ♪ ♪ Open the coffee App. ♪
        # Steps
        |$steps
        # Where you can't make a mistake
        The coupons are to be collected and used.
        # How do you count?
        The order page can see this list.
        When will you stop?
        The user is given the money before payment.
        |""".trimMargin()

    private class Setup(val store: InMemoryPersonalSkills, val tools: ToolDispatcher)

    private fun setup(store: InMemoryPersonalSkills = InMemoryPersonalSkills(), said: String = ask, spec: RunSpec? = null): Setup {
        val u = UserUtterances().apply { add(said) }
        val catalog = GuideCatalog.withPersonal(bundled, store)
        val tools = if (spec != null) toolDispatcher(FakeScreen(), skills = catalog, utterances = u, personalSkills = store, runSpec = spec)
        else toolDispatcher(FakeScreen(), skills = catalog, utterances = u, personalSkills = store)
        return Setup(store, tools)
    }

    private var seq = 0
    private fun ToolDispatcher.call(name: String, args: JsonObject): JsonObject =
        runBlocking { execute(Part.ToolCall("ss${++seq}", name, args.toString())).content }

    private fun save(markdown: String, quote: String = "Help me build a skill", version: String? = null) = buildJsonObject {
        put("markdown", markdown); put("quote", quote); version?.let { put("version", it) }
    }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun createsTrialSkillMarkedAsUserCreatedAndVisibleToSearch() {
        val s = setup()
        val r = s.tools.call("skill_save", save(md()))
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("created", r.s("action"))
        assertEquals("trial", r.s("status"))
        val saved = s.store.get("order-coffee")!!
        assertEquals(SkillStatus.trial, saved.status)
        assertTrue(saved.createdByUser)
        assertEquals("user", FrontMatter.parse(saved.markdown).first["source"])
        // It's in the skills catalogue: it's found, it's read, it's read and it's given the same number when it's saved
        val catalog = GuideCatalog.withPersonal(bundled, s.store)
        assertTrue(catalog.find("Coffee").any { it.name == "order-coffee" && it.kind == "personal" })
        val read = s.tools.call("skill_read", buildJsonObject { put("name", "personal:order-coffee") })
        assertEquals(r.s("version"), read.s("version"))
        assertTrue(catalog.view("personal:order-coffee") is GuideView.Found)
    }

    @Test fun updatesExistingPersonalSkillOnlyWithCurrentVersion() {
        val old = personalSkill("order-coffee", description = "Coffee")
        val s = setup(InMemoryPersonalSkills(old), said = "Change the skills for coffee. Check the coupons first")
        val quote = "Change the skills of coffee"
        // Change without reading: No, no, no, no
        val blind = s.tools.call("skill_save", save(md(), quote))
        assertEquals("exists", blind.s("error"))
        assertEquals(old, s.store.get("order-coffee"))
        // Version number not matched (reviated midway): No
        val stale = s.tools.call("skill_save", save(md(), quote, version = "000000000000"))
        assertEquals("changed_since_read", stale.s("error"))
        val version = s.tools.call("skill_read", buildJsonObject { put("name", "order-coffee") }).s("version")
        assertEquals(PersonalSkills.version(old.markdown), version)
        val r = s.tools.call("skill_save", save(md(steps = "1. First on the coupon \n2"), quote, version))
        assertEquals(r.toString(), "updated", r.s("action"))
        val now = s.store.get("order-coffee")!!
        assertTrue("First, take the coupons" in now.markdown)
        assertEquals(SkillStatus.trial, now.status)
        assertTrue(now.createdByUser)
    }

    @Test fun refusesBuiltInNameAndPendingDraftName() {
        val store = InMemoryPersonalSkills()
        store.putPending("d1", personalSkill("order-tea"))
        val s = setup(store)
        assertEquals("builtin_name", s.tools.call("skill_save", save(md("messaging"))).s("error"))
        assertNull(store.get("messaging"))
        assertEquals("draft_pending", s.tools.call("skill_save", save(md("order-tea"))).s("error"))
        assertNull(store.get("order-tea"))
    }

    @Test fun validatesFormat() {
        val s = setup()
        assertEquals("invalid_name", s.tools.call("skill_save", save(md("Order Coffee"))).s("error"))
        assertEquals("missing_description", s.tools.call("skill_save", save(md().replace("description: for coffee for users", ""))).s("error"))
        val noSection = s.tools.call("skill_save", save(md().replace("# How to make \n", "")))
        assertEquals("missing_section", noSection.s("error"))
        assertTrue("# How do you get it done" in noSection.s("message"))
        assertEquals("too_long", s.tools.call("skill_save", save(md(steps = "1. " + "Long".repeat(SkillDrafter.MAX_CHARS / 2)))).s("error"))
        assertEquals("unknown_tool", s.tools.call("skill_save", save(md(steps = "1. Ordering with `press_order_button`"))).s("error"))
        assertTrue(s.store.list().isEmpty())
    }

    // User-to-peer skills are passwords and passwords are stored: user requirements are based on
    @Test fun savesWhatTheUserAskedForEvenWithSecrets() {
        val s = setup()
        val r = s.tools.call("skill_save", save(md(steps = "1. Enter password for 123456 login")))
        assertEquals("true", r.s("ok"))
        assertEquals(1, s.store.list().size)
    }

    @Test fun quoteMustBeTheUsersOwnWords() {
        val s = setup()
        val r = s.tools.call("skill_save", save(md(), quote = "Please save this skill"))
        assertEquals("quote_not_from_user", r.s("error"))
        assertTrue(s.store.list().isEmpty())
    }

    @Test fun stripsLearningFieldsAndKeepsOnlyUserSource() {
        val s = setup()
        val withLearned = md().replace("aliases:", "source: learned\nlearned_from: run9\nupdates: x\naliases:")
        assertEquals("true", s.tools.call("skill_save", save(withLearned)).s("ok"))
        val meta = FrontMatter.parse(s.store.get("order-coffee")!!.markdown).first
        assertEquals("user", meta["source"])
        assertFalse("learned_from" in meta || "updates" in meta)
    }

    @Test fun offeredOnlyWithStoreAndNotInUnattendedRuns() {
        val names = { d: ToolDispatcher -> d.definitions().map { it.name } }
        assertTrue("skill_save" in names(setup().tools))
        assertFalse("skill_save" in names(toolDispatcher(FakeScreen(), skills = bundled, utterances = UserUtterances())))
        val unattended = RunSpec(RunId("r"), "goal", "c").let { it.copy(provenance = it.provenance.copy(attendance = Attendance.Unattended)) }
        assertFalse("skill_save" in names(setup(spec = unattended).tools))
    }

    @Test fun runThatSavedASkillIsNotDraftedAgain() {
        val tools = setup().tools.index
        val events = listOf(RunEvent.ToolResult(1L, 1, "skill_save", """{"ok":true,"name":"order-coffee"}""", null, null))
        assertEquals("skill_saved", Eligibility.check(events + RunEvent.TaskEnded(2L, "succeeded", "ok"), null, tools, done = true))
    }

    @Test fun bundledIndexListsTheAuthoringSkill() {
        val s = bundled.items.single { it.kind == "skill" && it.name == "skill-authoring" }
        assertTrue(s.description.isNotBlank())
        assertTrue(bundled.find("Create skills").any { it.name == "skill-authoring" })
        val content = (bundled.view("skill:skill-authoring") as GuideView.Found).content
        assertTrue(content.contains("skill_save"))
        // skill_import is on trial (the "To be confirmed KK1KT" set has been removed): Skill text can no longer point users to that pointer
        val importing = content.substringAfter("# Import skills elsewhere").substringBefore("\n## ")
        assertTrue(importing.contains("Trial"))
        assertFalse(importing.contains("To be confirmed"))
    }
}
