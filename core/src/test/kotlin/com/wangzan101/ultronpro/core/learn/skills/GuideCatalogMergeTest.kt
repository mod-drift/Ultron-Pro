package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.learn.knowledge.PERSONAL_KIND
import com.wangzan101.ultronpro.core.learn.knowledge.RECOMMEND_MIN_SCORE
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.learn.knowledge.GuideView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideCatalogMergeTest {
    private val bundled = GuideCatalog.loadBundled()
    private fun merged(vararg s: PersonalSkill) = GuideCatalog.withPersonal(bundled, InMemoryPersonalSkills(*s))

    @Test fun personalOverridesBundled() {
        val c = merged(personalSkill("xianyu", body = "# The way I'm doing my free fish at the entrance to \n", display = "My free fish"))
        val xianyus = c.items.filter { it.name == "xianyu" }
        assertEquals(listOf(PERSONAL_KIND), xianyus.map { it.kind })
        val v = c.view("xianyu") as GuideView.Found
        assertEquals(PERSONAL_KIND, v.info.kind)
        assertEquals("# The way I'm doing my free fish at the entrance to \n", v.content)
        assertTrue(c.view("personal:xianyu") is GuideView.Found)
        assertEquals("skill_not_found", (c.view("app:xianyu") as GuideView.Failed).error)
        //Does not affect other built-in skills
        assertTrue(c.view("app:wechat") is GuideView.Found)
        assertEquals(bundled.items.size, c.items.size)
    }

    @Test fun invalidPersonalFailsLoudly() {
        val broken = PersonalSkill("xianyu", "No head-codes", SkillStatus.active, null, null, 0L, emptyList())
        val c = merged(broken)
        assertEquals("personal_skill_invalid", (c.view("xianyu") as GuideView.Failed).error)
        assertNull(c.fullText(c.items.first { it.name == "xianyu" }))
        // It's not a good name, it's a bad text
        assertEquals("personal_skill_invalid", (merged(personalSkill("xianyu").copy(name = "xianyu2")).view("xianyu2") as GuideView.Failed).error)
        assertEquals("personal_skill_invalid", (merged(personalSkill("my-x", body = "  ")).view("my-x") as GuideView.Failed).error)
    }

    @Test fun pendingAndSuspendedHidden() {
        val store = InMemoryPersonalSkills(personalSkill("xianyu", status = SkillStatus.suspended), personalSkill("my-trip"))
        store.putPending("d1", personalSkill("my-draft"))
        val c = GuideCatalog.withPersonal(bundled, store)
        assertTrue(c.find("my-draft").isEmpty())
        assertEquals("skill_not_found", (c.view("my-draft") as GuideView.Failed).error)
        // Deactivated personal skills do not replace built-in skills
        assertEquals(listOf("app"), c.items.filter { it.name == "xianyu" }.map { it.kind })
        assertEquals(listOf("my-trip"), c.find("my-trip").map { it.name })
        // See you when you take it
        store.approve("d1")
        assertEquals(listOf("my-draft"), c.find("my-draft").map { it.name })
    }

    @Test fun minScoreFilters() {
        val c = merged(personalSkill("family-msg", description = "Send a message to the family"))
        assertEquals(listOf("family-msg"), c.find("Family", kind = PERSONAL_KIND).map { it.name })
        assertTrue(c.find("Family", kind = PERSONAL_KIND, minScore = RECOMMEND_MIN_SCORE).isEmpty())
        // The full sentence displays an alias /: the count is up
        assertTrue("xianyu" in c.find("Help me find the routes to the company with the free fish", minScore = RECOMMEND_MIN_SCORE).map { it.name })
        assertFalse(bundled.find("How's the weather coming?", minScore = RECOMMEND_MIN_SCORE).any { it.name == "xianyu" })
    }
}
