package com.wangzan101.ultronpro.skills

import com.wangzan101.ultronpro.core.learn.skills.PersonalSkill
import com.wangzan101.ultronpro.core.learn.skills.PersonalSkills
import com.wangzan101.ultronpro.core.learn.skills.SkillOutcomes
import com.wangzan101.ultronpro.core.learn.skills.SkillResult
import com.wangzan101.ultronpro.core.learn.skills.SkillStatus
import com.wangzan101.ultronpro.core.learn.skills.SkillOrigin
import com.wangzan101.ultronpro.core.learn.teach.TeachSkill
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class PersonalSkillFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun files() = PersonalSkillFiles(tmp.root)
    private fun skill(name: String, body: String = "Text", status: SkillStatus = SkillStatus.active, replaces: String? = null) =
        PersonalSkill(name, "---\nname: $name\n---\n$body", status, "run-7", replaces, 123L, listOf("pass", "fail"))

    /** The draft left by the demonstration teaching: the source is demonstrated, waiting for the user to accept or discard it on the summary page of the teaching. */
    private fun demonstrated(name: String) =
        PersonalSkill(name, "---\nname: $name\nsource: demonstrated\n---\nText", SkillStatus.pending, TeachSkill.PREFIX + "0".repeat(32), null, 123L,
            emptyList(), source = TeachSkill.SOURCE)

    @Test fun roundTripActiveAndPending() {
        val a = skill("lao-ma-msg")
        val s = skill("my-trip", status = SkillStatus.suspended)
        // Reopen the draft of the study and accept it (see draftsLeftByAnOlderVersionGoToTrialWhenTheStoreReopens); the draft of the model teaching is re-opened across the board
        val taught = demonstrated("draft-one")
        files().apply { put(a); put(s); putPending("d1", taught) }
        val f = files()
        assertEquals(listOf(a, s), f.list())
        assertEquals(a, f.get("lao-ma-msg"))
        assertNull(f.get("nope"))
        assertEquals(listOf(taught), f.pending())
        assertTrue(File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").exists())
        assertTrue(File(tmp.root, "skills/pending/d1/meta.json").exists())
        f.remove("my-trip")
        assertEquals(listOf(a), files().list())
        assertTrue(runCatching { f.put(skill("../evil")) }.isFailure)
    }

    @Test fun approveMovesDraftAndAppliesEdit() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        val got = f.approve("d1", editedMarkdown = "---\nname: draft-one\n---\nThe modified text")!!
        assertEquals(SkillStatus.trial, got.status)
        assertEquals(listOf(got), files().list())
        assertEquals("---\nname: draft-one\n---\nThe modified text", files().get("draft-one")!!.markdown)
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertNull(f.approve("d1"))
        // Update drafts to cover existing skills, no new one
        f.putPending("d2", skill("draft-two", body = "New Version", replaces = "draft-one"))
        f.approve("d2")
        assertEquals(listOf("draft-one"), files().list().map { it.name })
        assertTrue(files().get("draft-one")!!.markdown.endsWith("New Version"))
        assertNull(files().get("draft-one")!!.replacesDraftOf)
    }

    @Test fun approveRewritesNameLine() {
        val f = files()
        f.put(skill("draft-one"))
        f.putPending("d2", skill("other-name", replaces = "draft-one"))
        f.approve("d2", editedMarkdown = "---\nname: typed-by-user\n---\nChanged")
        assertEquals("---\nname: draft-one\n---\nChanged", files().get("draft-one")!!.markdown)
    }

    @Test fun staleUpdateDraftDoesNotOverwriteChangedOriginal() {
        val f = files()
        val original = skill("draft-one", body = "Original")
        f.put(original)
        f.putPending("d2", skill("other-name", replaces = "draft-one")
            .copy(baseHash = PersonalSkills.fingerprint(original.markdown)))
        f.put(skill("draft-one", body = "Someone changed it"))
        assertNull(f.approve("d2"))
        assertTrue(f.get("draft-one")!!.markdown.endsWith("Someone changed it"))
        assertEquals(1, f.pending().size)
    }

    @Test fun rejectDeletesDraft() {
        val f = files()
        f.putPending("d1", skill("draft-one"))
        f.reject("d1")
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertTrue(f.list().isEmpty())
    }

    /** In the previous version, the self-study draft was left waiting for the user to accept it on the skills page. That page is gone now: when you reopen the storage, accept it according to the new rules, and everyone accepts it accordingly. */
    @Test fun draftsLeftByAnOlderVersionGoToTrialWhenTheStoreReopens() {
        files().apply {
            put(skill("lao-ma-msg"))
            putPending("d1", skill("draft-one", status = SkillStatus.pending))
            putPending("d2", skill("draft-two", status = SkillStatus.pending))
        }
        val reopened = files()
        assertEquals(listOf("draft-one", "draft-two", "lao-ma-msg"), reopened.list().map { it.name })
        assertEquals(listOf(SkillStatus.trial, SkillStatus.trial, SkillStatus.active), reopened.list().map { it.status })
        assertTrue(reopened.pending().isEmpty())
        assertFalse(File(tmp.root, "skills/pending/d1").exists())
        assertFalse(File(tmp.root, "skills/pending/d2").exists())
    }

    /** The draft of demonstration teaching has its own review interface: after reopening, it is still waiting for acceptance there and does not enter the skill catalog. */
    @Test fun demonstratedDraftsKeepWaitingForTheTeachingSession() {
        files().putPending("t1", demonstrated("demo-abcd1234"))
        val reopened = files()
        assertEquals(listOf(demonstrated("demo-abcd1234")), reopened.pending())
        assertTrue(reopened.list().isEmpty())
    }

    /** What remains is an update of an existing skill: the original skill is built on for trial (old one is in the archive); the change is not hard enough, the "no" is taken away and no longer has a name. */
    @Test fun leftoverUpdateDraftCoversTheUnchangedSkillAndIsDroppedIfItChanged() {
        files().apply {
            put(skill("my-trip", body = "Original"))
            put(skill("other", body = "Old"))
            putPending("u1", skill("my-trip", status = SkillStatus.pending, body = "New Version", replaces = "my-trip")
                .copy(baseHash = PersonalSkills.fingerprint(skill("my-trip", body = "original").markdown)))
            putPending("u2", skill("other", status = SkillStatus.pending, body = "New Version", replaces = "other")
                .copy(baseHash = PersonalSkills.fingerprint(skill("other", body = "old").markdown)))
            put(skill("other", body = "User modified"))
        }
        val reopened = files()
        assertTrue(reopened.pending().isEmpty())
        val updated = reopened.get("my-trip")!!
        assertEquals(SkillStatus.trial, updated.status)
        assertTrue(updated.markdown.endsWith("New Version"))
        assertNull(updated.replacesDraftOf)
        assertTrue("The old version that was covered up will recover", reopened.revisions("my-trip").isNotEmpty())
        assertTrue(reopened.get("other")!!.markdown.endsWith("User modified"))
    }

    @Test fun overwrittenSkillCanBeRestoredFromAppendOnlyJournal() {
        val f = files()
        f.put(skill("my-trip", body = "Old version"))
        f.put(skill("my-trip", body = "New Version"))
        val lines = File(tmp.root, "skills/changes.jsonl").readLines()
        val revision = (Json.parseToJsonElement(lines.last()) as JsonObject)["revision"] as JsonPrimitive
        assertTrue(f.restore(revision.content))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("Old version"))
        assertTrue(File(tmp.root, "skills/changes.jsonl").readLines().size > lines.size)
        f.remove("my-trip")
        assertTrue(File(tmp.root, "skills/archive").listFiles().orEmpty().isNotEmpty())
    }

    @Test fun singleRestoreBringsBackOverwrittenText() {
        val f = files()
        f.put(skill("my-trip", body = "Old version"))
        assertTrue(f.revisions("my-trip").isEmpty()) // No old version written for the first time
        f.put(skill("my-trip", body = "New Version"))
        val revision = f.revisions("my-trip").first()
        assertEquals("put", revision.operation)
        assertTrue("restore put revision", f.restore(revision.id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("Old version"))
    }

    @Test fun restoreCanBeUndoneByRestoringAgain() {
        val f = files()
        f.put(skill("my-trip", body = "Old version"))
        f.put(skill("my-trip", body = "New Version"))
        assertTrue("first restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("Old version"))
        // Again: back to the first one that was replaced
        assertTrue("second restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(f.get("my-trip")!!.markdown.endsWith("New Version"))
        assertTrue("third restore", f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("Old version"))
    }

    @Test fun missingSkillFileStillListed() {
        files().put(skill("lao-ma-msg"))
        File(tmp.root, "skills/personal/lao-ma-msg/SKILL.md").delete()
        assertEquals("", files().get("lao-ma-msg")!!.markdown) // The skills catalogue is "battered."
    }

    @Test fun recordingOutcomesDoesNotArchiveOrJournal() {
        val f = files()
        f.put(skill("my-trip", status = SkillStatus.trial))
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        // Run the job book results: outcomes/status only, not copy the entire skill catalogue, not write the change log
        val got = f.update("my-trip") { SkillOutcomes.record(it, SkillResult.verified, followed = true) }!!
        assertEquals(SkillStatus.active, got.status)
        assertEquals(archiveCount, archives.listFiles().orEmpty().size)
        assertEquals(journalLines, journal.readLines().size)
        // And it was the same
        val saved = files().get("my-trip")!!
        assertEquals(listOf("pass", "fail", "verified"), saved.outcomes)
        assertEquals(SkillStatus.active, saved.status)
    }

    @Test fun editingMarkdownStillArchivesAndJournals() {
        val f = files()
        f.put(skill("my-trip", body = "Old version"))
        f.put(skill("my-trip", body = "New Version")) // We'll build an archive first
        val archives = File(tmp.root, "skills/archive")
        val journal = File(tmp.root, "skills/changes.jsonl")
        val archiveCount = archives.listFiles().orEmpty().size
        val journalLines = journal.readLines().size
        // Changed skills: old version of the old file, one line of changes log
        f.update("my-trip") { it.copy(markdown = it.markdown + "\n Supplement") }
        assertEquals(archiveCount + 1, archives.listFiles().orEmpty().size)
        assertEquals(journalLines + 1, journal.readLines().size)
        assertTrue(files().get("my-trip")!!.markdown.endsWith("Supplementary"))
    }

    @Test fun importedSkillKeepsOriginalFilesAndReachesSandbox() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val s = PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        files().putImported(s, mapOf("scripts/extract.py" to "import pypdf\n".toByteArray(), "reference.md" to "# r".toByteArray()))
        val f = files()
        val got = f.get("pdf")!!
        assertEquals(md, got.markdown)
        assertEquals("https://github.com/o/r", got.origin!!.url)
        assertEquals(listOf("reference.md", "scripts/extract.py"), f.files("pdf"))
        assertEquals("# r", f.readFile("pdf", "reference.md")!!.decodeToString())
        val synced = f.importedFiles()
        assertEquals(md, synced.getValue("imported/pdf/SKILL.md").decodeToString())
        assertTrue("imported/pdf/scripts/extract.py" in synced)
        assertTrue(synced.getValue("imported/pdf/scripts/manifest.json").decodeToString().contains("py:pypdf"))
        // The results of the run-off can't be lost, or the attachments and scripts are gone
        f.update("pdf") { com.wangzan101.ultronpro.core.learn.skills.SkillOutcomes.record(it, com.wangzan101.ultronpro.core.learn.skills.SkillResult.verified, followed = true) }
        val after = files().get("pdf")!!
        assertEquals(SkillStatus.active, after.status)
        assertEquals("https://github.com/o/r", after.origin?.url)
        assertTrue("imported/pdf/scripts/extract.py" in files().importedFiles())
        // Imported in Dialogue to be confirmed, not synchronized to sandbox
        f.putImported(s.copy(name = "other", status = SkillStatus.pending), emptyMap(), pendingId = "p1")
        assertEquals(1, f.pending().size)
        assertFalse(f.importedFiles().keys.any { it.startsWith("imported/other/") })
    }

    // After MemoryRuntime.wipeAll: the entire skill catalogue is gone; the imported files that are put in the cache are cancelled, and the data is not available
    // Otherwise, the sandbox skills catalogue will be checked against the old cache and the script and references for imported skills will be kept until the application is restarted
    @Test fun clearAllDropsSkillsAndCachedImportedFiles() {
        val f = files()
        f.put(skill("my-trip"))
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        f.putImported(PersonalSkill("pdf", md, SkillStatus.trial, null, null, 1L, emptyList(), origin = origin),
            mapOf("scripts/extract.py" to "import pypdf\n".toByteArray()))
        assertTrue("imported/pdf/scripts/extract.py" in f.importedFiles())
        f.clearAll()
        assertTrue(f.list().isEmpty())
        assertTrue(f.pending().isEmpty())
        assertFalse(File(tmp.root, "skills").exists())
        assertTrue(f.importedFiles().isEmpty())
    }

    @Test fun repeatedEditsKeepOnlyTheMostRecentRevisions() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        for (i in 1..9) f.put(skill("my-trip", body = "v$i"))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("Archive should be down to the maximum, actual ${archives.size}", archives.size <= 6)
        // The last editions are: v0..v9 in order of writing, the latest edition of the old edition is v4..v8
        val kept = f.revisions("my-trip").map { File(File(tmp.root, "skills/archive"), it.id).resolve("SKILL.md").readText() }
        assertEquals(5, kept.size)
        assertTrue("revisions() Rewinding, first latest", kept[0].endsWith("v8"))
        assertTrue(kept.last().endsWith("v4"))
        // The retained old version can still be restored, and it is the latest version.
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v8"))
    }

    @Test fun failedRestoreKeepsCurrentFilesAndHistory() {
        val f = files()
        val path = "scripts/old.py"
        val current = "current".toByteArray()
        f.putImported(skill("sample", body = "older"), mapOf(path to "older".toByteArray()))
        f.putImported(skill("sample", body = "current"), mapOf("scripts/current.py" to current))
        val revisions = f.revisions("sample")
        val badFile = File(tmp.root, "skills/archive/${revisions.first().id}/$path").toPath()
        Files.delete(badFile)
        try {
            Files.createSymbolicLink(badFile, badFile.resolveSibling("missing.py"))
        } catch (e: IOException) {
            assumeNoException(e)
        } catch (e: UnsupportedOperationException) {
            assumeNoException(e)
        }

        assertFalse(f.restore(revisions.first().id))
        assertTrue(files().get("sample")!!.markdown.endsWith("current"))
        assertArrayEquals(current, f.readFile("sample", "scripts/current.py"))
        assertNull(f.readFile("sample", path))
        assertEquals(revisions, f.revisions("sample"))
    }

    @Test fun reopensWithPreviousSkillAfterInterruptedSwap() {
        val current = skill("sample", body = "current")
        files().put(current)
        val stage = File(tmp.root, "skills/restore-staging/sample").apply { mkdirs() }
        File(stage, "next").mkdirs()
        Files.move(File(tmp.root, "skills/personal/sample").toPath(), File(stage, "previous").toPath())

        assertEquals(current, files().get("sample"))
        assertFalse(stage.exists())
    }

    @Test fun prunedRevisionsDisappearFromHistoryAndJournal() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        // This line points to v0's archive: a few changes will be cut
        val oldest = Json.parseToJsonElement(File(tmp.root, "skills/changes.jsonl").readLines().last()) as JsonObject
        val pruned = (oldest["revision"] as JsonPrimitive).content
        for (i in 2..9) f.put(skill("my-trip", body = "v$i"))
        assertFalse(File(tmp.root, "skills/archive/$pruned").exists())
        assertNull(f.revisions("my-trip").firstOrNull { it.id == pruned })
        assertFalse("The old version that was cut cannot be restored", f.restore(pruned))
        // Logs are also collected: no lines are pointed to deleted entries
        val journal = File(tmp.root, "skills/changes.jsonl").readLines()
        assertTrue("Log Receivable, Actual ${journal.size} Line", journal.size <= 6)
        assertTrue(journal.none { it.contains(pruned) })
    }

    @Test fun retentionIsPerSkillSoOtherSkillsKeepTheirOwnHistory() {
        val f = files()
        f.put(skill("alpha", body = "a0"))
        f.put(skill("beta", body = "b0"))
        f.put(skill("beta", body = "b1"))
        for (i in 1..9) f.put(skill("alpha", body = "a$i"))
        // beta has only been changed once, its old version should not be squeezed out by alpha changes
        assertEquals(1, f.revisions("beta").size)
        assertTrue(f.restore(f.revisions("beta").first().id))
        assertTrue(files().get("beta")!!.markdown.endsWith("b0"))
        assertEquals(5, f.revisions("alpha").size)
    }

    @Test fun rejectedDraftsAreAlsoBounded() {
        val f = files()
        for (i in 1..8) {
            f.putPending("d$i", skill("draft-$i"))
            f.reject("d$i")
        }
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("Drafts of rejection should be capped, actual ${archives.size} copies", archives.size <= 3)
        assertTrue(f.pending().isEmpty())
        assertTrue(f.list().isEmpty())
    }

    @Test fun orphanArchiveDirectoriesAreCleanedUp() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        // Copy to half the directory left: it's not in the log, and no recovery path can be read
        val orphan = File(tmp.root, "skills/archive/orphan-half-written").apply { mkdirs() }
        File(orphan, "SKILL.md").writeText("Half of it")
        f.put(skill("my-trip", body = "v2"))
        assertFalse(orphan.exists())
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun pruningSurvivesACorruptJournalLine() {
        val f = files()
        f.put(skill("my-trip", body = "v0"))
        f.put(skill("my-trip", body = "v1"))
        val journal = File(tmp.root, "skills/changes.jsonl")
        journal.appendText("No, it's not. json\n")
        f.put(skill("my-trip", body = "v2")) // Bad business shouldn't have let the clippings be deleted from the files that still exist
        assertEquals(2, f.revisions("my-trip").size)
        assertTrue(f.restore(f.revisions("my-trip").first().id))
        assertTrue(files().get("my-trip")!!.markdown.endsWith("v1"))
    }

    @Test fun importedSkillSnapshotsAreBoundedToo() {
        val md = "---\nname: pdf\ndescription: PDF tools\n---\nRun scripts/extract.py\n"
        val origin = SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
        val big = "x".repeat(200_000).toByteArray()
        fun imported(body: String) = PersonalSkill("pdf", md.replace("PDF tools", body), SkillStatus.trial, null, null, 1L, emptyList(), origin = origin)
        val f = files()
        for (i in 1..8) f.putImported(imported("v$i"), mapOf("scripts/extract.py" to big, "reference.md" to big))
        val archives = File(tmp.root, "skills/archive").listFiles().orEmpty()
        assertTrue("Only snapshots within the maximum for the full imported skill, actual ${archives.size}", archives.size <= 6)
        //The retained snapshot has attachments, and the attachments will come back after restoration.
        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertEquals(big.size, restored.readFile("pdf", "scripts/extract.py")!!.size)
        assertEquals("v7", restored.get("pdf")!!.markdown.substringAfter("description: ").substringBefore("\n"))
    }

    private val importOrigin =
        SkillOrigin(kind = SkillOrigin.KIND_GITHUB, url = "https://github.com/o/r", importedAt = 1, format = SkillOrigin.FORMAT_STANDARD)
    private fun importedSkill(body: String) =
        PersonalSkill("pdf", "---\nname: pdf\ndescription: $body\n---\nRead PDFs.\n", SkillStatus.trial, null, null, 1L, emptyList(), origin = importOrigin)

    /**
     * Restore the import skills of the previous version: Replace the entire directory with the old version, and do not keep the extra attachments from the new version - if you keep them, the scripts of the two versions will be synchronized into the sandbox together.
     * The same applies to undo and restore: return to the new version, and the attachments unique to the old version will not be retained.
     */
    @Test fun restoringAnOlderImportLeavesNoFilesFromTheNewerOne() {
        val old = "old script".toByteArray()
        val f = files()
        f.putImported(importedSkill("PDF tools v1"), mapOf("scripts/extract.py" to old, "reference.md" to "# r".toByteArray()))
        f.putImported(importedSkill("PDF tools v2"), mapOf("scripts/extract2.py" to "new script".toByteArray()))

        assertTrue(f.restore(f.revisions("pdf").first().id))
        val restored = files()
        assertTrue(restored.get("pdf")!!.markdown.contains("description: PDF tools v1\n"))
        assertEquals(listOf("reference.md", "scripts/extract.py"), restored.files("pdf"))
        assertArrayEquals(old, restored.readFile("pdf", "scripts/extract.py"))
        assertNull(restored.readFile("pdf", "scripts/extract2.py"))
        assertFalse("imported/pdf/scripts/extract2.py" in restored.importedFiles())

        assertTrue(restored.restore(restored.revisions("pdf").first().id))
        val undone = files()
        assertTrue(undone.get("pdf")!!.markdown.contains("description: PDF tools v2\n"))
        assertEquals(listOf("scripts/extract2.py"), undone.files("pdf"))
    }

    /** Restore deleted import skills from the old version: the directory is no longer there, and the old version and its attachments will come back as they are after restoration. */
    @Test fun restoringARemovedImportBringsBackItsFiles() {
        val f = files()
        f.putImported(importedSkill("PDF tools"), mapOf("reference.md" to "# r".toByteArray()))
        f.remove("pdf")
        assertFalse(File(tmp.root, "skills/personal/pdf").exists())

        assertTrue(f.restore(f.revisions("pdf").first().id))
        assertEquals(listOf("reference.md"), files().files("pdf"))
        assertEquals("# r", files().readFile("pdf", "reference.md")!!.decodeToString())
    }
}
