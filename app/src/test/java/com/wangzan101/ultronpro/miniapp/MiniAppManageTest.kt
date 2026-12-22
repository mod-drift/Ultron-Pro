package com.wangzan101.ultronpro.miniapp

import com.wangzan101.ultronpro.core.miniapp.ActionResult
import com.wangzan101.ultronpro.core.miniapp.FeedDecl
import com.wangzan101.ultronpro.core.miniapp.FeedOn
import com.wangzan101.ultronpro.core.miniapp.FeedState
import com.wangzan101.ultronpro.core.miniapp.LogLine
import com.wangzan101.ultronpro.core.miniapp.NotificationOn
import com.wangzan101.ultronpro.core.miniapp.ScheduleOn
import com.wangzan101.ultronpro.miniapp.ui.FeedControl
import com.wangzan101.ultronpro.miniapp.ui.LogBatch
import com.wangzan101.ultronpro.miniapp.ui.LogSource
import com.wangzan101.ultronpro.miniapp.ui.UndoOutcome
import com.wangzan101.ultronpro.miniapp.ui.feedControl
import com.wangzan101.ultronpro.miniapp.ui.logBatches
import com.wangzan101.ultronpro.miniapp.ui.logSource
import com.wangzan101.ultronpro.miniapp.ui.shownApps
import com.wangzan101.ultronpro.miniapp.ui.undoOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

/** Android rules are not touched in the management page (data source, change record). */
class MiniAppManageTest {
    @Test fun undoOutcomeIsHonest() {
        assertEquals(UndoOutcome.Done, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L))))
        // Skipped and modified fields: Not just "revocationed"
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "skipped later edits: amount")))
        // The line was changed when the insertion was withdrawn: lines deleted, changes removed, not "later changed and not moved" ; and the mix with the jump was still part of the story
        assertEquals(UndoOutcome.EditsRemoved, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L), "removed later edits: note")))
        assertEquals(UndoOutcome.Partial, undoOutcome(ActionResult.Wrote(5, "undo", listOf(1L, 2L), "skipped later edits: entries#2.amount; removed later edits: entries#1.note")))
        assertEquals(UndoOutcome.AlreadyUndone, undoOutcome(ActionResult.Rejected("already_undone", "x")))
        assertEquals(UndoOutcome.NothingLeft, undoOutcome(ActionResult.Rejected("nothing_to_undo", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(ActionResult.Rejected("no_batch", "x")))
        assertEquals(UndoOutcome.Failed, undoOutcome(null))
    }

    @Test fun sourcesAreNamedByKind() {
        assertEquals(LogSource.You, logSource("user"))
        assertEquals(LogSource.UltronPro, logSource("ultronpro:run-1"))
        assertEquals(LogSource.Computer, logSource("mcp"))
        assertEquals(LogSource.Feed, logSource("feed:bank"))
        assertEquals(LogSource.Script, logSource("script:categorize"))
        assertEquals(LogSource.Import, logSource("import"))
        assertEquals(LogSource.Other, logSource("something"))
    }

    @Test fun linesOfOneBatchBecomeOneRowAndOnlyOthersWritesCanBeUndone() {
        val lines = listOf(
            LogLine(4, 400, "feed:bank", "add", "insert", "entries", "entries +2"),
            LogLine(4, 400, "feed:bank", "tag", "insert", "tags", "tags +1"),
            LogLine(3, 300, "ultronpro:r1", "add", "insert", "entries", "entries +1"),
            LogLine(2, 200, "user", "add", "insert", "entries", "entries +1"),
        )
        assertEquals(
            listOf(
                LogBatch(4, 400, "feed:bank", listOf("add", "tag"), listOf("entries +2", "tags +1"), undoable = true),
                // No revocations after they have been cancelled; users write them out of the book
                LogBatch(3, 300, "ultronpro:r1", listOf("add"), listOf("entries +1"), undoable = false),
                LogBatch(2, 200, "user", listOf("add"), listOf("entries +1"), undoable = false),
            ),
            logBatches(lines, undone = setOf(3L)),
        )
    }

    @Test fun notificationFeedWithoutAccessAsksForItFirst() {
        assertEquals(FeedControl.GrantAccess, feedControl(notification = true, enabled = false, authorized = false))
        // It's already on. It's gonna turn off
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = true, authorized = false))
        assertEquals(FeedControl.Switch, feedControl(notification = true, enabled = false, authorized = true))
        assertEquals(FeedControl.Switch, feedControl(notification = false, enabled = false, authorized = false))
    }

    @Test fun boundAppsWinOverTheManifestsApps() {
        val feed = FeedDecl("notice", "Fetching the code", FeedOn(notification = NotificationOn(listOf("com.courier"), "x")), "add")
        assertEquals(listOf("com.courier"), shownApps(null, feed))
        assertEquals(listOf("com.courier"), shownApps(FeedState(), feed))
        assertEquals(listOf("com.mine"), shownApps(FeedState(apps = listOf("com.mine")), feed))
        val timed = FeedDecl("daily", "Chile", FeedOn(schedule = ScheduleOn(everyMinutes = 60)), "add")
        assertEquals(emptyList<String>(), shownApps(FeedState(apps = listOf("com.mine")), timed))
    }
}
