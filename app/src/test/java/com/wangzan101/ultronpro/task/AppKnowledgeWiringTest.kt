package com.wangzan101.ultronpro.task

import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.core.agent.FailKind
import com.wangzan101.ultronpro.core.agent.RunOutcome
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.assembly.knownTools
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeDrafter
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeDraft
import com.wangzan101.ultronpro.core.learn.knowledge.AppKnowledgeStage
import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.screen.observation.Place
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.run.RunOrigin
import com.wangzan101.ultronpro.knowledge.AppKnowledgeFiles
import com.wangzan101.ultronpro.settings.MemorySwitches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppKnowledgeWiringTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()
    private val knowledge = KnowledgeStore(KnowledgeStore.loadBundled())
    private val facts = "- The search box at the top of the first page enters the search page, resulting in two labels for goods and users."
    private val more = "$facts\n- The "I'm issuing" page lists the goods I hang out with."
    private val unreviewed = TaskState.Succeeded("Viewed", verified = false, reviewed = false)

    private fun runEvents(trial: Boolean = false, steps: Int = 5): List<RunEvent> {
        val out = mutableListOf<RunEvent>(RunEvent.Observed(1, 1, "Free Fish Header", place = Place.app("com.taobao.idlefish")))
        listOf("phone_launch_app", "phone_tap", "phone_tap", "phone_scroll", "phone_tap").take(steps).forEachIndexed { i, name ->
            out += RunEvent.ModelReply((i + 2).toLong(), i + 1, "", name,
                if (i == 0) """{"package":"com.taobao.idlefish"}""" else """{"x":500,"y":500}""", null, null, null)
            out += RunEvent.ToolResult((i + 20).toLong(), i + 1, name, """{"ok":true}""", true, null)
        }
        if (trial) out += RunEvent.State(99, "knowledge_trial_used", "xianyu")
        out += RunEvent.TaskEnded(100, "succeeded", "done")
        return out
    }

    private fun aftermath(events: List<RunEvent>, end: TaskState = unreviewed, outcome: RunOutcome = RunOutcome.Done, origin: RunOrigin = RunOrigin.Ui) =
        RunAftermath("c1", "r1", "View idle fish", end, emptyList(), emptyList(), emptyList(), emptySet(), knownTools(), { events },
            origin = origin, knowledge = knowledge, outcome = outcome)

    private var seq = 0
    private fun learning(files: AppKnowledgeFiles, model: TextModel, learn: Boolean = true) = RunLearning(MemorySwitches(learnSkills = learn), null, MapSkills(),
        GuideCatalog.loadBundled(), null, null, { "d${++seq}" }, appDrafter = AppKnowledgeDrafter(model), appDrafts = files)

    /** After drafting, you can go directly to the trial without asking the user or the result card. Use it and it will become official. */
    @Test fun draftGoesStraightToTrialThenDoneTrialVerifies() = runBlocking {
        val files = AppKnowledgeFiles(tmp.root)
        val learning = learning(files, TextModel(facts))
        val notes = learning.learn(aftermath(runEvents()))
        assertEquals(AppKnowledgeStage.Trial, files.all().single().stage)
        assertTrue(notes.skillNotes.isEmpty())
        assertTrue(files.notes().getValue("xianyu").trial)
        // Released, unrun, no verification: trial to formal
        learning.learn(aftermath(runEvents(trial = true, steps = 1)))
        assertEquals(AppKnowledgeStage.Verified, files.all().single().stage)
    }

    @Test fun failedRunLearnsALessonAndLaterRevisionReplaces() = runBlocking {
        val files = AppKnowledgeFiles(tmp.root)
        val gaveUp = TaskState.Failed("I can't find the portal I released", FailKind.GaveUp)
        learning(files, TextModel(facts)).learn(aftermath(runEvents(steps = 3), gaveUp, RunOutcome.Unknown))
        val first = files.all().single()
        assertTrue(first.lesson)
        assertEquals(AppKnowledgeStage.Trial, first.stage)
        // Once again: a test of the drafting amendments that are in use
        learning(files, TextModel(more)).learn(aftermath(runEvents()))
        val revision = files.all().single { it.id != first.id }
        assertEquals(first.id, revision.revises)
        assertEquals(AppKnowledgeStage.Trial, revision.stage)
    }

    /**
     * The previous version left the draft waiting for the user to accept it on the skills page, but that page is gone now. Drafts left before the upgrade will be accepted according to the new rules when the storage is reopened:
     * If you leave it, the knowledge of this App will not be injected, and it will block future drafting (draftApps will no longer draft when it sees what needs to be confirmed).
     */
    @Test fun draftsLeftByAnOlderVersionGoToTrialAndStopBlockingNewOnes() = runBlocking {
        val dir = tmp.newFolder()
        val older = AppKnowledgeFiles(dir)
        assertTrue(older.putPending(AppKnowledgeDraft("old", "xianyu", "com.taobao.idlefish", facts, "r0", AppKnowledgeStage.Draft, 1)))
        assertTrue(older.notes().isEmpty())

        val files = AppKnowledgeFiles(dir)
        val model = TextModel(more)
        learning(files, model).learn(aftermath(runEvents()))
        assertEquals(AppKnowledgeStage.Trial, files.all().single { it.id == "old" }.stage)
        // It's not blocked by the old draft: it's been drafted for revision, and it's been tested directly
        assertEquals("old", files.all().single { it.id != "old" }.revises)
        assertTrue(model.requests.isNotEmpty())
    }

    @Test fun notLearnedWhenOffCancelledOrNotFromChat() = runBlocking {
        for ((a, learn) in listOf(
            aftermath(runEvents()) to false,
            aftermath(runEvents(), TaskState.Cancelled, RunOutcome.Unknown) to true,
            aftermath(runEvents(), origin = RunOrigin.Trigger) to true,
        )) {
            val files = AppKnowledgeFiles(tmp.newFolder())
            val model = TextModel(facts)
            learning(files, model, learn).learn(a)
            assertTrue(files.all().isEmpty() && model.requests.isEmpty())
        }
    }
}
