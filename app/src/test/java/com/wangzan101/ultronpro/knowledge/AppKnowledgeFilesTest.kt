package com.wangzan101.ultronpro.knowledge

import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeDraft
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeStage
import com.wangzan101.ultronpro.core.learn.knowledge.LearnedNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppKnowledgeFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val facts = "- There's a search entry at the top of the front page. \n - There's a setup on \"My\" page."
    private fun draft(id: String, md: String = facts, lesson: Boolean = false, revises: String? = null) =
        AppKnowledgeDraft(id, "qq", "com.tencent.mobileqq", md, "run-$id", AppKnowledgeStage.Draft, 1, lesson = lesson, revises = revises)

    @Test fun draftTrialVerifiedAndArchive() {
        val files = AppKnowledgeFiles(tmp.root)
        assertTrue(files.putPending(draft("d1")))
        // Same App. Up to one to be confirmed
        assertFalse(files.putPending(draft("d2")))
        assertTrue(files.notes().isEmpty())
        assertTrue(File(tmp.root, "knowledge/app-drafts/d1/APP.md").isFile)
        assertTrue(files.approve("d1"))
        assertTrue(files.notes().getValue("qq").trial)
        assertEquals(facts, files.notes().getValue("qq").text)
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertFalse(files.notes().getValue("qq").trial)
        assertTrue(File(tmp.root, "knowledge/app-drafts/archive").listFiles().orEmpty().isNotEmpty())
    }

    private fun verifiedD1(): AppKnowledgeFiles {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1")); files.approve("d1"); files.recordTrial("qq", true)
        return files
    }

    @Test fun revisionReplacesTheOneInUseOnceItWorks() {
        val files = verifiedD1()
        // The one you're using is not gonna stand in the way of the new revisions
        assertTrue(files.putPending(draft("d2", "$facts\n- The top right corner of the message page is a grouping.", revises = "d1")))
        assertEquals(facts, files.notes().getValue("qq").text)
        assertTrue(files.approve("d2"))
        // I'll give you the revisions during the trial. I'll keep the old ones
        assertEquals("d2", files.inUse("qq")?.id)
        assertTrue(files.notes().getValue("qq").let { it.trial && it.text.contains("Add") })
        assertEquals(AppKnowledgeStage.Verified, files.all().single { it.id == "d1" }.stage)
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "d1" }.stage)
        assertEquals("d2", files.inUse("qq")?.id)
    }

    @Test fun badTrialOfRevisionRestoresThePreviousNotes() {
        val files = verifiedD1()
        files.putPending(draft("d2", "$facts\n- The top right corner of the message page is a grouping.", revises = "d1")); files.approve("d2")
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertEquals("d1", files.inUse("qq")?.id)
        assertEquals(LearnedNote(facts, trial = false), AppKnowledgeFiles(tmp.root).notes().getValue("qq"))
        // The same goes for users to file the revisions they're testing
        files.putPending(draft("d3", "- Anything else.", revises = "d1")); files.approve("d3"); files.reject("d3")
        assertEquals("d1", files.inUse("qq")?.id)
    }

    @Test fun staleRevisionIsRefused() {
        val files = verifiedD1()
        // Both runs were drafted against d1; after the first one was used, the other one became obsolete.
        assertTrue(files.putPending(draft("r1", "- One.", revises = "d1"))); assertTrue(files.approve("r1"))
        assertFalse(files.putPending(draft("r2", "- Two.", revises = "d1")))
        // The amendments that have been stored are outdated (the one that it has been revised is archived): unable to collect, on-site filing, and no longer blocking this new App draft
        assertTrue(files.putPending(draft("r3", "- Three.", revises = "r1")))
        files.reject("r1")
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "r3" }.stage)
        assertFalse(files.approve("r3"))
        assertEquals("d1", files.inUse("qq")?.id)
        assertTrue(files.putPending(draft("r4", "- Four.", revises = "d1")))
    }

    @Test fun badTrialArchivesDraftsThatRevisedIt() {
        val files = verifiedD1()
        files.putPending(draft("r1", "- One.", revises = "d1")); files.approve("r1")
        assertTrue(files.putPending(draft("r2", "- Two.", revises = "r1")))
        // The trial failed, r1 archive, switch to d1:, and r2 drafted to r1 is out of date
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertEquals(AppKnowledgeStage.Archived, files.all().single { it.id == "r2" }.stage)
        assertFalse(files.approve("r2"))
        assertTrue(files.putPending(draft("r3", "- Three.", revises = "d1")))
        assertTrue(files.approve("r3"))
        assertEquals("r3", files.inUse("qq")?.id)
    }

    @Test fun goodTrialKeepsDraftsThatStillMatch() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("a1")); files.approve("a1")
        assertTrue(files.putPending(draft("a2", revises = "a1")))
        // The one that's not officially used: a2, confirmed as usual, received
        assertEquals(AppKnowledgeStage.Verified, files.recordTrial("qq", true)?.stage)
        assertEquals(AppKnowledgeStage.Draft, files.all().single { it.id == "a2" }.stage)
        assertTrue(files.approve("a2"))
    }

    @Test fun failedTrialIsArchivedAndNeverInjected() {
        val files = AppKnowledgeFiles(tmp.root)
        assertTrue(files.putPending(draft("d1")))
        files.approve("d1")
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertTrue(files.notes().isEmpty())
        assertEquals(AppKnowledgeStage.Archived, AppKnowledgeFiles(tmp.root).all().single().stage)
    }

    @Test fun lessonSurvivesOneBadTrial() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1", lesson = true)); files.approve("d1")
        assertEquals(AppKnowledgeStage.Trial, files.recordTrial("qq", false)?.stage)
        assertTrue(AppKnowledgeFiles(tmp.root).all().single().lesson)
        assertEquals(AppKnowledgeStage.Archived, files.recordTrial("qq", false)?.stage)
        assertNull(files.inUse("qq"))
    }

    @Test fun olderFullAppMdDraftsInjectOnlyTheirBody() {
        val files = AppKnowledgeFiles(tmp.root)
        files.putPending(draft("d1", "---\nname: qq\npackages: [com.tencent.mobileqq]\n---\n## What is it?\nQQ Apply.")); files.approve("d1")
        assertEquals("## What is it?\nQQ Apply.", files.notes().getValue("qq").text)
    }

    /** The previous version kept the draft waiting for the user to accept it on the skills page, but that page is gone now: when you reopen the storage, you accept it according to the new rules, and each of the several apps accepts it separately. */
    @Test fun draftsLeftByAnOlderVersionAreAcceptedWhenTheStoreReopens() {
        val older = AppKnowledgeFiles(tmp.root)
        assertTrue(older.putPending(draft("d1")))
        assertTrue(older.putPending(draft("w1", "- Wisdom.").copy(appName = "wechat", packageName = "com.tencent.mm")))
        assertTrue(older.notes().isEmpty())

        val reopened = AppKnowledgeFiles(tmp.root)
        assertTrue(reopened.all().all { it.stage == AppKnowledgeStage.Trial })
        assertEquals(setOf("qq", "wechat"), reopened.notes().keys)
        assertTrue(reopened.notes().values.all { it.trial })
    }

    /** What remains is the revision of the current copy: accept it and replace it during the trial period. Keep the old copy (replace it if it is broken), just like accepting it directly after drafting it now. */
    @Test fun leftoverRevisionReplacesTheOneInUseWhileOnTrial() {
        val files = verifiedD1()
        files.putPending(draft("d2", "$facts\n- The top right corner of the message page is a grouping.", revises = "d1"))
        assertEquals(facts, files.notes().getValue("qq").text)

        val reopened = AppKnowledgeFiles(tmp.root)
        assertEquals("d2", reopened.inUse("qq")?.id)
        assertTrue(reopened.notes().getValue("qq").let { it.trial && it.text.contains("Add") })
        assertEquals(AppKnowledgeStage.Verified, reopened.all().single { it.id == "d1" }.stage)
        assertEquals(AppKnowledgeStage.Archived, reopened.recordTrial("qq", false)?.stage)
        assertEquals("d1", reopened.inUse("qq")?.id)
    }
}
