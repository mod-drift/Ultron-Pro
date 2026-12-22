package com.wangzan101.ultronpro.memory.ui

import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.task.memoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime
import java.time.ZoneId
import com.wangzan101.ultronpro.chat.ui.draft
import com.wangzan101.ultronpro.settings.ui.models.edit

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()
    // Date shown in line by local time zone: the noon of the day of the machine's time zone, running in which time zone is 10 month, 23 day
    private val said = MemorySource("user_said", "No cilantro for the next part of the day", "c1", LocalDateTime.of(2025, 10, 23, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
    private val store = memoryStore().apply {
        add(MemoryKind.fact, "User lives in Zhang Jiang", listOf("Home"), MemorySource("manual", atMs = 1)).getOrThrow()
        add(MemoryKind.preference, "The user order no cilantro", listOf("Out of the way"), said).getOrThrow()
        add(MemoryKind.preference, "The user drinks coffee without sugar", listOf("Coffee"), said).getOrThrow()
        add(MemoryKind.procedure, "We'll have to make a deal", listOf("Out of the way"), said).getOrThrow()
    }
    private val broken = MutableStateFlow<String?>(null)

    private fun TestScope.vm(): MemoryViewModel {
        return MemoryViewModel(store, null, backgroundScope, broken).also { runCurrent() }
    }

    // ULTRON-PRO's own piece: it's a summary, and it's the one that the user asked for, not "you said."
    @Test fun inferredMemoryShowsItWasUltronProsConclusion() = runTest {
        store.add(MemoryKind.fact, "Users are often active around Zhang Jiang Road", emptyList(), said.copy(type = com.wangzan101.ultronpro.core.learn.memory.MemoryContext.INFERRED, quote = "You'll have to summarize some of the notes for your memory")).getOrThrow()
        val vm = vm()
        assertEquals("ULTRON-PRO, in 10 month, 23 Day, as you asked: \"You summarize a few pieces into your memory.\"", vm.ui.value.rows.first { it.content == "Users are often active around Zhang Jiang Road" }.source)
    }

    @Test fun memoriesListAllKindsWithKind() = runTest {
        val vm = vm()
        assertEquals(
            setOf("User lives in Zhang Jiang", "The user order no cilantro", "The user drinks coffee without sugar", "We'll have to make a deal"),
            vm.ui.value.rows.map { it.content }.toSet(),
        )
        assertEquals(MemoryKind.fact, vm.ui.value.rows.first { it.content == "User lives in Zhang Jiang" }.kind)
        assertEquals("You wrote it", vm.ui.value.rows.first { it.content == "User lives in Zhang Jiang" }.source)
        assertEquals("You said on 10 Day, \"No cigarettes for future takeout.\"", vm.ui.value.rows.first { it.kind == MemoryKind.preference }.source)
    }

    /** The method is personally requested by the user. Just like the preference, it is directly written down and listed in the memory without waiting for approval. */
    @Test fun proceduresAreListedWithoutApproval() = runTest {
        val vm = vm()
        runCurrent()
        assertEquals(MemoryKind.procedure, vm.ui.value.rows.single { it.content == "We'll have to make a deal" }.kind)
    }

    @Test fun searchUsesIndex() = runTest {
        val vm = vm()
        vm.search("Coffee"); runCurrent()
        assertEquals(listOf("The user drinks coffee without sugar"), vm.ui.value.rows.map { it.content })
        vm.search(""); runCurrent()
        // Empty queries are re-ordered by the time of update (and practice is also in it)
        assertEquals(4, vm.ui.value.rows.size)
    }

    // Set page search is a user's initiative: the same word is in several memories, and all are listed, and cannot be shown as "not found"
    @Test fun searchListsEveryMemoryContainingTheWord() = runTest {
        store.add(MemoryKind.fact, "Users live in Shanghai", listOf("Home"), MemorySource("manual", atMs = 1)).getOrThrow()
        store.add(MemoryKind.preference, "The users like Shanghai food", listOf("Taste"), MemorySource("manual", atMs = 1)).getOrThrow()
        val vm = vm()
        vm.search("Shanghai"); runCurrent()
        assertEquals(setOf("Users live in Shanghai", "The users like Shanghai food"), vm.ui.value.rows.map { it.content }.toSet())
    }

    @Test fun editPersists() = runTest {
        val vm = vm()
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals(null, vm.save(id, MemoryKind.fact, "User lives in Zhang Gang Koko", listOf("Home", "Address"))); runCurrent()
        val row = vm.ui.value.rows.first { it.id == id }
        assertEquals("User lives in Zhang Gang Koko", row.content)
        assertEquals(listOf("Home", "Address"), row.keywords)
        assertEquals("User lives in Zhang Jiang", row.replaces)
        vm.setPinned(id, true); runCurrent()
        assertTrue(vm.ui.value.rows.first { it.id == id }.pinned)
        vm.delete(id); runCurrent()
        assertTrue(vm.ui.value.rows.none { it.id == id })
    }

    // Add a new / modified input box: if you cannot get in, then take the reason back and show it in the box without a hint on the page, and the text typed in the box is kept as it was called
    @Test fun saveReturnsReasonInsteadOfPoppingMessage() = runTest {
        val vm = vm()
        assertEquals("A memory to write 1 to 200", vm.save(null, MemoryKind.fact, "Word".repeat(201), emptyList()))
        assertEquals("A memory to write 1 to 200", vm.save(null, MemoryKind.fact, "   ", emptyList()))
        assertEquals(null, vm.ui.value.message)
        assertEquals(4, vm.ui.value.rows.size)
        // Renumber: return the cause as it is
        val id = vm.ui.value.rows.first { it.kind == MemoryKind.fact }.id
        assertEquals("A memory to write 1 to 200", vm.save(id, MemoryKind.fact, "   ", emptyList()))
        assertEquals("User lives in Zhang Jiang", store.items.value.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
        // The passwords are also stored: the user gave them to you
        assertEquals(null, vm.save(null, MemoryKind.fact, "My Wi-Fi. The password is P@ssw0rd!", emptyList()))
        // It's stored in, returns to null, puts in the contents
        assertEquals(null, vm.save(null, MemoryKind.fact, "The user's mother is Mom", listOf("Mom")))
        assertEquals(null, vm.save(id, MemoryKind.fact, "User lives in Zhang Gang Koko", listOf("Home")))
        runCurrent()
        assertEquals(6, vm.ui.value.rows.size)
        assertEquals("You wrote it", vm.ui.value.rows.first { it.content == "The user's mother is Mom" }.source)
        assertEquals("User lives in Zhang Gang Koko", vm.ui.value.rows.first { it.id == id }.content)
        assertEquals(null, vm.ui.value.message)
    }

    @Test fun brokenNoticeShown() = runTest {
        val vm = vm()
        broken.value = "memory.bin.broken-20261023120000"; runCurrent()
        assertEquals("memory.bin.broken-20261023120000", vm.ui.value.brokenNotice)
    }

    private fun skillMd(name: String, body: String) = "---\nname: $name\ndisplay: Summary of meetings\ndescription: Make a decision and to-do a record of the meeting\n---\n$body"
    private fun fullMd(name: String, steps: String) = skillMd(name, "## The entrance.\nOpen a record of the meeting.\n## Steps\n$steps\n## It's a place where you can make mistakes.\nMissing decision-making matters\n## How do you get it done?(Verification of evidence)\nSummary contains decisions and to-dos\n## When to stop, give it to the user.\nWhen to login")

    private fun TestScope.skillsVm(skills: com.wangzan101.ultronpro.task.MapSkills, builtin: Set<String> = emptySet()): MemoryViewModel =
        MemoryViewModel(store, skills, backgroundScope, builtinSkillNames = builtin)
            .also { runCurrent() }

    @Test fun restoreSuspended() = runTest {
        val s = com.wangzan101.ultronpro.core.learn.skills.PersonalSkill("meeting-notes", skillMd("meeting-notes", "# Step \n1. Dot search"), com.wangzan101.ultronpro.core.learn.skills.SkillStatus.suspended, "r0", null, 0, listOf("failed", "verified", "unverified"))
        val skills = com.wangzan101.ultronpro.task.MapSkills(s)
        val vm = skillsVm(skills)
        val row = vm.ui.value.skills.installed.single()
        assertTrue(row.suspended)
        assertEquals(listOf("It didn't work out", "Verification passes", "Could not verify"), row.recent)
        vm.restoreSkill("meeting-notes"); runCurrent()
        assertEquals(com.wangzan101.ultronpro.core.learn.skills.SkillStatus.active, skills.get("meeting-notes")!!.status)
        assertTrue(skills.get("meeting-notes")!!.outcomes.isEmpty())
        assertTrue(!vm.ui.value.skills.installed.single().suspended)
        vm.suspendSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.single().suspended)
        vm.deleteSkill("meeting-notes"); runCurrent()
        assertTrue(vm.ui.value.skills.installed.isEmpty())
    }

    @Test fun editInstalledSkillKeepsSourceStatusAndOutcomes() = runTest {
        val s = com.wangzan101.ultronpro.core.learn.skills.PersonalSkill("meeting-notes", fullMd("meeting-notes", "1. Search for `phone_tap` points"),
            com.wangzan101.ultronpro.core.learn.skills.SkillStatus.active, null, null, 7, listOf("verified"), source = com.wangzan101.ultronpro.core.learn.skills.PersonalSkill.SOURCE_USER)
        val skills = com.wangzan101.ultronpro.task.MapSkills(s)
        val vm = skillsVm(skills)
        // However, verification: the reason is given to the edit box, and the original skill is not moved.
        assertTrue(vm.editSkill("meeting-notes", skillMd("meeting-notes", "# Step \n1. Point Search Box"))!!.contains("Five subsections"))
        assertEquals(s, skills.get("meeting-notes"))
        assertEquals(null, vm.editSkill("meeting-notes", fullMd("renamed", "1. Confirm date first using the `phone_tap` point search box \n2"))); runCurrent()
        val got = skills.get("meeting-notes")!!
        assertTrue(got.markdown.startsWith("---\nname: meeting-notes\n"))
        assertTrue(got.markdown.contains("Confirmation date"))
        assertEquals(listOf(s.status, s.source, s.outcomes, s.createdAt), listOf(got.status, got.source, got.outcomes, got.createdAt))
    }
}
