package com.wangzan101.ultronpro.frontdesk

import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.cap.sandbox.SharedFile
import com.wangzan101.ultronpro.core.agent.DeskTurn
import com.wangzan101.ultronpro.core.agent.GeneratedAudio
import com.wangzan101.ultronpro.core.agent.GeneratedPhoto
import com.wangzan101.ultronpro.core.agent.GeneratedVideo
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.core.miniapp.MiniAppMark
import com.wangzan101.ultronpro.core.frontdesk.ActionKind
import com.wangzan101.ultronpro.core.frontdesk.DeskEvent
import com.wangzan101.ultronpro.core.frontdesk.DeskReport
import com.wangzan101.ultronpro.i18n.ChineseTexts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeskNotifierTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    @Test fun sinkAppendsTurnAndNotifies() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("Get me a ticket", "Okay", "desk", deskTasks = listOf("c1")))
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "We have tickets for the 8 in the morning"), "Tickets"))

        val last = store.turns("p").last()
        assertEquals(DeskNotifier.STATUS, last.status)
        assertEquals("", last.userText)
        assertEquals(listOf("c1"), last.deskTasks)
        // We've done the originals from the background, without a name, without interruption
        assertEquals("We have tickets for the 8 in the morning", last.outcome)
        val notice = notices.single()
        assertEquals("p", notice.conversationId)
        assertEquals("Tickets", notice.title)
        assertFalse(notice.needsYou)
    }

    // Users are asked to answer, confirm, take over: the task itself is "you need to handle" notifications with buttons; the front desk is not written (no questions at the end of the chat page) and no second post is sent.
    @Test fun needsYouWritesNoRowAndNoSecondNotification() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "What time's the car?", null), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Confirm), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Takeover), "Tickets"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // The prefix is not met: the mission does not send another reminder that this is a "need you to handle" note.
    @Test fun prerequisiteStillNotifiesAsNeedsYou() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Prerequisite), "Tickets"))
        assertTrue(notices.single().needsYou)
    }

    // In each case, there was a non-empty sentence (including queued positions).
    @Test fun everyEventHasCopy() {
        val events = listOf(
            DeskEvent.Started("c"), DeskEvent.Queued("c", 2), DeskEvent.Progress("c", "Synchronising folder failed: %s: %s"),
            DeskEvent.NeedsAnswer("c", "When?", listOf("Today", "Tomorrow")),
            DeskEvent.NeedsAction("c", ActionKind.Confirm),
            DeskEvent.NeedsAction("c", ActionKind.Takeover),
            DeskEvent.NeedsAction("c", ActionKind.Prerequisite),
            DeskEvent.Succeeded("c", "Okay"), DeskEvent.Failed("c", "No net"), DeskEvent.Cancelled("c"),
        )
        val lines = events.map(DeskNotifier::line)
        lines.forEach { assertTrue(it.isNotBlank()) }
        assertTrue(lines[1].contains("2"))
        assertEquals(events.size, lines.toSet().size)
    }

    // In-situ pages: queue, start, progress without writing or notice (the progress bar on a chat page looks at the real-time status of the task).
    @Test fun queueStartAndProgressWriteNothing() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Queued("c1", 1), "Check the weather"))
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "Check the weather"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "Open the weather"), "Check the weather"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // One thing is to end with the last line of the conversation: it's done in the original, it's not done in the sentence "this:..."
    @Test fun onlyTheEndingIsWritten() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notifier = DeskNotifier(store) { }
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "What time's the car?", null), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "Filling in the car"), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "It's set"), "Tickets"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "No net"), "Exchange rate checks"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals(2, rows.size)
        assertEquals("It's set", rows[0])
        assertTrue(rows[1], rows[1].contains("Exchange rate checks") && rows[1].contains("No net"))
    }

    // The one that stopped while the page was not in place also brought the message back to the session (sic, no notice); the one that did not work followed the completed progress
    @Test fun closingNotesAreWrittenBack() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Cancelled("c1", "We got a 3 home. We haven't even got a price"), "- The price"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "No net", "Login"), "Tickets"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals("We got a 3 home. We haven't even got a price", rows[0])
        assertTrue(rows[1], rows[1].contains("No net") && rows[1].endsWith("\n is already in the login"))
        assertEquals(listOf("Tickets"), notices.map { it.title })
    }

    // The text of the notification is pure text: the Markdown sign in the task answer appears in the notification as it is; the line of return is kept (chat page will be rendered).
    @Test fun notificationTextHasNoMarkdown() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }
            .record("p", DeskReport(DeskEvent.Succeeded("c1", "Andre's version number is... **14**,See `About the phone.`"), "View Andrey version numbers"))
        val text = notices.single().text
        assertTrue(text, text.contains("Andre's version is 14. See, about the phone"))
        assertFalse(text, text.contains("*") || text.contains("`"))
        assertTrue(store.turns("p").last().outcome.contains("**14**"))
    }

    // The report line that you return with the page is also accompanied by the latest round of documents (document cards) exported from the mission; it is done and not done, only by the mission itself.
    @Test fun reportRowCarriesTheTasksLatestFiles() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("Exporting bills and invoices", "Okay", "desk", deskTasks = listOf("c1", "c2")),
            listOf(SharedFile("p.txt", 3, "Download/ULTRON-PRO/p.txt", "content://p")))
        store.append("c1", Turn("Exporting bills", "Let's export it", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/ULTRON-PRO/a.xlsx", "content://x")))
        store.append("c2", Turn("Exporting invoice", "No net", "failed"), listOf(SharedFile("b.pdf", 2, "Download/ULTRON-PRO/b.pdf", "content://y")))
        val notifier = DeskNotifier(store) { }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "Let's export it"), "Exporting bills"))
        assertEquals(listOf("a.xlsx"), store.records("p").last().second.map { it.name })
        assertEquals(store.records("c1").last().second, store.records("p").last().second)

        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "No net"), "Exporting invoice"))
        assertEquals(store.records("c2").last().second, store.records("p").last().second)
    }

    // When no files were exported in the latest round of the task, the report line does not contain files: exports in earlier rounds are not counted.
    @Test fun reportRowHasNoFilesWhenTheLatestTurnExportedNone() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("Exporting bills", "Let's export it", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/ULTRON-PRO/a.xlsx", "content://x")))
        store.append("c1", Turn("How many bills are there?", "12 pen", "succeeded"))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "12 pen"), "Count the bills"))
        val (turn, files) = store.records("p").last()
        assertEquals("12 pen", turn.outcome)
        assertTrue(files.toString(), files.isEmpty())
    }

    // The report line that you wrote back in the absence of the page also brings the small applications that were recently stored in the task, and several applications that you wrote in
    @Test fun reportRowCarriesTheTasksMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val marks = listOf(MiniAppMark("ledger-3f9a", "Account books"), MiniAppMark("ledger-3f9a", "Account books", 3L))
        store.append("c1", Turn("Help me make a little application for my books", "It's done", "succeeded", miniapps = marks))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "It's done"), "A small account application"))
        assertEquals(marks, store.turns("p").last().miniapps)
    }

    @Test fun reportKeepsWorkspaceAudioForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val audio = GeneratedAudio("/workspace/out/audio/line.wav", 1200, "Hello", 42)
        store.append("c1", Turn("Generate Voice", "It's done", "succeeded", audios = listOf(audio)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "It's done"), "Generate Voice"))
        val records = store.records("p")
        assertEquals(listOf(audio), records.single().first.audios)
        val file = ExternalDeskEntry.Located.items("p", records).single()
        assertEquals("audio", file.item.kind)
        assertEquals("line.wav", file.item.name)
        assertTrue(file.item.id.isNotBlank())
        assertEquals(audio.path, file.path)
        assertEquals(listOf("c1"), file.workspaces)
    }

    // The images and videos generated by the cycle of the reporting line with this task (photograms, video cards) were recorded in the reporting cycle: the mission was followed, new maps were generated and the old report was unchanged
    @Test fun reportRowCarriesTheTasksPhotosAndVideos() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photos = listOf(GeneratedPhoto("/workspace/out/image/poster.png", 1024, 1536))
        val videos = listOf(GeneratedVideo("/workspace/out/video/clip.mp4", 5000))
        store.append("c1", Turn("Draw a poster and make a video", "It's done", "succeeded", photos = photos, videos = videos))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "It's done"), "Poster"))
        store.append("c1", Turn("One more", "Another one", "succeeded", photos = listOf(GeneratedPhoto("/workspace/out/image/new.png"))))
        val report = store.turns("p").last()
        assertEquals(photos, report.photos)
        assertEquals(videos, report.videos)
    }

    // (a) The image and video of the AI reading report line on the computer: the working area of the mission only (the old image of the same name may be in the main session, and the chat page is only read by the task area);
    // It's just that the single round is not a reporting line, and the picture is generated by this dialogue, and it's still two parts of this dialogue and mandate
    @Test fun reportKeepsWorkspacePhotosAndVideosForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photo = GeneratedPhoto("/workspace/out/image/sunset.png", 1024, 1024)
        val video = GeneratedVideo("/workspace/out/video/sunset.mp4", 5000)
        store.append("c1", Turn("Draw a sunset", "It's done", "succeeded", photos = listOf(photo), videos = listOf(video)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "It's done"), "Draw Sunset"))
        val report = ExternalDeskEntry.Located.items("p", store.records("p"))
        assertEquals(listOf("image", "video"), report.map { it.item.kind })
        assertEquals(listOf(photo.path, video.path), report.map { it.path })
        assertEquals(listOf(listOf("c1"), listOf("c1")), report.map { it.workspaces })

        val plain = ExternalDeskEntry.Located.items(
            "p", listOf(Turn("draw a sunset", "drawn", DeskTurn.STATUS, deskTasks = listOf("c1"), photos = listOf(photo)) to emptyList<SharedFile>()),
        )
        assertEquals(listOf("p", "c1"), plain.single().workspaces)
    }
}
