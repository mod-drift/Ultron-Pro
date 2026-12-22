package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.core.run.record.PlaybackMark
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.i18n.ChineseTexts
import com.wangzan101.ultronpro.record.RunRecordStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskReportViewModelTest {
    @get:Rule val texts = ChineseTexts()
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { RunRecordStore(tmp.root, { null }, 30, { 1_760_000_000_000L }) { it } }

    @Test fun reportPreservesFullMarkdownAndOutcome() {
        val answer = "# Turns out to be \n" + "Full answer".repeat(200) + "\n| Number of times ticket price |\n|------T\n|G6042|302|"
        val h = store.open("Check tickets")
        h.event(RunEvent.TaskStarted(1, "Check tickets", "m"))
        h.event(RunEvent.TaskEnded(2001, "succeeded", answer))
        h.event(RunEvent.OutcomeJudged(2002, "partial", "Some of the cars are not found"))
        h.close()
        val report = TaskReportViewModel(store, h.runId).load()!!
        assertEquals(answer, report.answer)
        assertEquals("It's only part of it", report.header.outcome)
        assertTrue(report.playback.isEmpty())
        assertEquals(241, TaskReportViewModel.excerpt(answer).length)
        assertEquals("Brief answer", TaskReportViewModel.excerpt("Brief answer"))
    }

    /** The excerpt is cut to 240 by unit: when the cut point falls in the middle of the emoji, one space is returned and does not end with half a proxy; the entire emoji is within the upper limit as usual. */
    @Test fun excerptIsNotCutInsideAnEmoji() {
        assertEquals("x".repeat(239) + "…", TaskReportViewModel.excerpt("x".repeat(239) + "And the twilight and the twilight"))
        assertEquals("x".repeat(238) + "🎉", TaskReportViewModel.excerpt("x".repeat(238) + "🎉"))
    }

    @Test fun preservesBeforeAfterAndBatchActionsInTheSameStep() {
        val events = listOf(
            RunEvent.TaskPlayback(1, 4, "phone_tap", "a", 10, 11, PlaybackMark("tap", 900, 50)),
            RunEvent.TaskPlayback(2, 4, "phone_swipe", "b", 12, null, PlaybackMark("swipe", 500, 800, 500, 300), source = "batch"),
            RunEvent.Media(3, 11, 4, null),
        )
        val steps = TaskReportViewModel.playbackSteps(events)
        assertEquals(2, steps.size)
        assertEquals(listOf(PlaybackFrame(10, false), PlaybackFrame(11, true)), steps[0].frames)
        assertEquals(listOf(PlaybackFrame(12, false)), steps[1].frames)
        assertEquals("swipe", steps[1].mark!!.kind)
    }

    @Test fun legacyRecordsNeverInventMarkersOrDuplicateBeforeAfter() {
        val steps = TaskReportViewModel.playbackSteps(listOf(
            RunEvent.Media(1, 8, 2, "com.x"), RunEvent.Media(2, 8, 2, "com.x"), RunEvent.Media(3, 9, 2, "com.x"),
        ))
        assertEquals(2, steps.size)
        assertTrue(steps.all { it.legacy && it.mark == null && it.frames.size == 1 && it.frames.single().after == null })
    }

    @Test fun invalidOrFailedMarkersAreHiddenAndMissingRecordsAreExplicit() {
        val steps = TaskReportViewModel.playbackSteps(listOf(
            RunEvent.TaskPlayback(1, 1, "phone_tap", "a", 10, 11, PlaybackMark("tap", -1, 50)),
            RunEvent.TaskPlayback(2, 2, "phone_tap", "b", 12, 13, PlaybackMark("tap", 500, 50), succeeded = false),
            RunEvent.TaskPlayback(3, 3, "phone_tap", "c", null, 14, PlaybackMark("tap", 500, 50)),
        ))
        assertTrue(steps.all { it.mark == null })
        assertNull(TaskReportViewModel(store, "../../other").load())
        val h = store.open("Failed Test")
        h.event(RunEvent.TaskEnded(2, "failed", "Request restricted")); h.close()
        val r = TaskReportViewModel(store, h.runId).load()!!
        assertEquals("Request restricted", r.answer)
        assertNotEquals("It's done", r.header.outcome)
        assertNull(TaskReportViewModel(store, h.runId).screen(12))
    }
    @Test fun launchWithoutBeforeFrameAndUnavailableFilesNeverCreateBlankPlaybackItems() {
        val h = store.open("A job with a real record")
        h.media(2, byteArrayOf(1)); h.media(4, byteArrayOf(2))
        h.event(RunEvent.TaskPlayback(1, 1, "phone_launch_app", "a", null, 2))
        h.event(RunEvent.TaskPlayback(2, 2, "phone_tap", "b", 3, 4, PlaybackMark("tap", 500, 500)))
        h.event(RunEvent.TaskEnded(3, "succeeded", "Completed")); h.close()
        val r = TaskReportViewModel(store, h.runId).load()!!
        assertEquals(listOf(2, 4), r.frames.map { it.frame.screenshotId })
        assertEquals(1, r.missingFrames) // null was never collected, not included in missing files
        assertTrue(r.frames.all { it.mark == null }) // Only the frame. You can't move the click loop to the frame
        assertEquals("End Page", r.pages.single().title)
    }

    @Test fun keyPagesRequireAnswerEvidenceAndExactCallAssociation() {
        val steps = listOf(
            PlaybackStep(1, "phone_clear_text", 1, 2, callId = "clear"),
            PlaybackStep(2, "phone_tap", 3, 4, callId = "read"),
            PlaybackStep(2, "phone_tap", 5, 6, callId = "other"),
        )
        val frames = steps.flatMapIndexed { i, s -> s.frames.map { ReplayFrame(i, it, null) } }
        val events = listOf(
            RunEvent.Observed(1, 1, "Empty input box", id = 1),
            RunEvent.Activity(2, 1, "act", "phone_clear_text", obsIds = listOf(1), callId = "clear"),
            RunEvent.Observed(3, 2, "The author of \n's ex-Maritime Stone Park has nothing to do with the citywalk period", id = 2),
            RunEvent.Activity(4, 2, "act", "phone_tap", obsIds = listOf(2), callId = "read"),
            RunEvent.Observed(5, 2, "Former Seastone Park has the best citywalk period", id = 3),
            RunEvent.Activity(6, 2, "act", "phone_tap", obsIds = listOf(3), callId = "read"),
        )
        val pages = TaskReportViewModel.keyPages(events, "The blog is a blog that has been published in the blog of the \"Favorite citywalk Period of Former Seastone Park\".", steps, frames)
        assertEquals(listOf(ReportPage("Former Seastone Park has the best citywalk period", 1, 4)), pages)
        assertEquals(listOf(0, 1), TaskReportViewModel.stages(steps, frames, pages).map { it.stepIndex })
        assertTrue(TaskReportViewModel.FRAME_DURATION_MS >= 2400)
    }

}
