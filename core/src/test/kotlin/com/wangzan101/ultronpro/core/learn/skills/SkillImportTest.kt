package com.wangzan101.ultronpro.core.learn.skills

import com.wangzan101.ultronpro.core.assembly.knownToolNames
import com.wangzan101.ultronpro.core.learn.knowledge.FrontMatter
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SKILL.md shared by others is waiting for acceptance (#165): source, verification, built-in name, same name update, and existing draft. */
class SkillImportTest {
    private val builtin = GuideCatalog.loadBundled().items.map { it.name }.toSet()

    private fun md(name: String = "meeting-notes", extra: String = "", steps: String = "1. Extracting decisions, responsible persons and deadlines \n2. Collating to-dos by theme") = """
        |---
        |name: $name
        display: Proceedings
        description:, compile the minutes into decisions and to-dos
        |$extra---
        # entrance
        Open a record of the meeting.
        # Steps
        |$steps
        # Where you can't make a mistake
        Decisions and to-dos are to be organized separately.
        # How do you count?
        The summary contains clear decisions, officials and to-dos.
        When will you stop?
        The user is given confirmation when the content is not clear.
        |""".trimMargin()

    private fun prepare(raw: String, store: PersonalSkills = InMemoryPersonalSkills()) =
        SkillImport.prepare(raw, store, builtin, knownToolNames(), scriptTool = null, id = "imp1", now = 42L)

    @Test fun becomesAPendingDraftMarkedImported() {
        val r = prepare(md()) as SkillImport.Result.Ready
        assertEquals("imp1", r.id)
        assertEquals(SkillStatus.pending, r.skill.status)
        assertTrue(r.skill.imported)
        assertNull(r.skill.learnedFrom)
        assertNull(r.skill.replacesDraftOf)
        assertEquals(PersonalSkill.SOURCE_IMPORTED, FrontMatter.parse(r.skill.markdown).first["source"])
    }

    @Test fun localFieldsFromTheSenderAreDropped() {
        // No duplicate or blank machine fields can be left, only coded
        val raw = md(extra = "source: user\nsource: learned\nlearned_from: run-42\nlearned_from : run-43\nupdates: other-skill\nupdates : another-skill\n")
        val result = (prepare(raw) as SkillImport.Result.Ready).skill
        val meta = FrontMatter.parse(result.markdown).first
        assertEquals(PersonalSkill.SOURCE_IMPORTED, meta["source"])
        assertNull(meta["learned_from"])
        assertNull(meta["updates"])
        assertEquals(1, result.markdown.lines().count { it.substringBefore(':').trim() == "source" })
    }

    @Test fun fencedAndCrlfTextIsAccepted() {
        val raw = "```markdown\n" + md().replace("\n", "\r\n") + "\n```"
        assertTrue(prepare(raw) is SkillImport.Result.Ready)
    }

    @Test fun sameChecksAsLearnedDrafts() {
        assertEquals(SkillImport.Result.Rejected("missing_section"), prepare(md().substringBefore("# It's a place where things can go wrong")))
        assertEquals(SkillImport.Result.Rejected("invalid_name"), prepare(md(name = "Meeting Notes")))
        assertEquals(SkillImport.Result.Rejected("unknown_tool"), prepare(md(steps = "1. Call `missing_tool` to clean records")))
        assertEquals(SkillImport.Result.Rejected("too_long"), prepare(md(steps = "1. " + "Long".repeat(SkillDrafter.MAX_CHARS))))
    }

    @Test fun builtinNamesAreRefused() {
        val name = builtin.first()
        assertEquals(SkillImport.Result.Rejected("builtin_name"), prepare(md(name = name)))
    }

    @Test fun sameNameAsMySkillBecomesAnUpdateDraft() {
        val mine = personalSkill("meeting-notes")
        val r = prepare(md(), InMemoryPersonalSkills(mine)) as SkillImport.Result.Ready
        assertEquals("meeting-notes", r.skill.replacesDraftOf)
        assertEquals(PersonalSkills.fingerprint(mine.markdown), r.skill.baseHash)
    }

    @Test fun refusedWhileADraftWithThatNameWaits() {
        val store = InMemoryPersonalSkills().apply { putPending("d1", personalSkill("meeting-notes", status = SkillStatus.pending)) }
        assertEquals(SkillImport.Result.Rejected("draft_pending"), prepare(md(), store))
    }

    @Test fun refusedWhileAnUpdateForThatSkillWaits() {
        val store = InMemoryPersonalSkills().apply {
            putPending("d1", personalSkill("other-notes", status = SkillStatus.pending).copy(replacesDraftOf = "meeting-notes"))
        }
        assertEquals(SkillImport.Result.Rejected("draft_pending"), prepare(md(), store))
    }

    @Test fun shareableDropsLocalFieldsOnly() {
        val shared = SkillImport.shareable(md(extra = "source: user\nsource: learned\nlearned_from: run-42\nlearned_from : run-43\n"))
        val meta = FrontMatter.parse(shared).first
        assertNull(meta["source"])
        assertNull(meta["learned_from"])
        assertEquals("meeting-notes", meta["name"])
        assertTrue(shared, "# Step" in shared)
        assertFalse(shared, "\r" in shared)
    }

    @Test fun importedSkillGoesBackToTrialWhenRestored() {
        val s = (prepare(md()) as SkillImport.Result.Ready).skill.copy(status = SkillStatus.suspended)
        assertEquals(SkillStatus.trial, s.restoredStatus())
    }
}
