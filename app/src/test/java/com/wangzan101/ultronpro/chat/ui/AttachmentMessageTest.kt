package com.wangzan101.ultronpro.chat.ui

import org.junit.Rule
import com.wangzan101.ultronpro.core.agent.AttachmentLines
import com.wangzan101.ultronpro.i18n.ChineseTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentMessageTest {
    @get:Rule val texts = ChineseTexts()

    @Test fun photosAndFilesAreSplitOutOfTheWords() {
        val text = "Check out these two maps and the annexes to the contract \n: /workspace/inbox/IMG_1.jpg(1.2TMB) \n Annex: /workspace/inbox/ Rental Contract (draft) pdf(48TT10KT) \n Annex: /workspace/inbox/b.HEIC(900KB)"
        val p = AttachmentMessage.parse(text)
        assertEquals("Look at these two maps and the contracts", p.words)
        assertEquals(listOf("IMG_1.jpg", "b.HEIC"), p.photos.map { it.name })
        assertEquals(listOf("1.2 MB", "900 KB"), p.photos.map { it.size })
        assertEquals(listOf(AttachmentMessage.Item("/workspace/inbox/Rental contract (draft).pdf", "48 KB")), p.files)
        assertTrue(p.hasAttachments)
    }

    /** The writing method saved in the old conversation: brackets in the name, only attachments without words, and size in bytes. */
    @Test fun oldMessagesParseTheSameWay() {
        val p = AttachmentMessage.parse("Annex: /workspace/inbox/ Statement (1). csv (2 KB) \n Annex: /workspace/inbox/x (512B)")
        assertEquals("", p.words)
        assertEquals(listOf("/workspace/inbox/ Report (1).csv", "/workspace/inbox/x"), p.files.map { it.path })
        assertEquals(listOf("2 KB", "512 B"), p.files.map { it.size })
        assertTrue(p.photos.isEmpty())
    }

    @Test fun linesThatOnlyLookLikeAttachmentsStayInTheWords() {
        for (t in listOf("Annex: /etc/passwd (1 KB)", "Annex: /workspace/inbox/a.pdf", "Annex: /workspace/inbox/a.pdf (large)", "Look at the attachment: /workspace/inbox/a.pdf (1 KB)")) {
            val p = AttachmentMessage.parse(t)
            assertFalse(t, p.hasAttachments)
            assertEquals(t, p.words)
        }
        assertEquals("A normal sentence", AttachmentMessage.parse("  A normal sentence ").words)
    }

    @Test fun composeWritesWhatParseReads() {
        val text = AttachmentLines.compose("Check it out", listOf("/workspace/inbox/a.png" to "3 KB", "/workspace/inbox/b.docx" to "1.0 MB"))
        assertEquals("Check \n Annex: /workspace/inbox/a.png(3KB) \n Annex: /workspace/inbox/b.docx (1.0KKKK9KT)", text)
        val p = AttachmentMessage.parse(text)
        assertEquals("Check it out", p.words)
        assertEquals(1, p.photos.size)
        assertEquals(1, p.files.size)
        assertEquals("Annex: /workspace/inbox/a.png (3 KB)", AttachmentLines.compose("", listOf("/workspace/inbox/a.png" to "3 KB")))
        // The writing method of assigning tasks is the same as before
        assertEquals(text, ChatViewModel.withAttachments("Check it out", listOf("/workspace/inbox/a.png" to 3072L, "/workspace/inbox/b.docx" to 1024L * 1024)))
    }

    @Test fun plainDropsThePathLines() {
        assertEquals("Car number", AttachmentMessage.plain("Car search \n attachment: /workspace/inbox/a.pdf (1 KB)"))
        assertEquals("Photos", AttachmentMessage.plain("Annex: /workspace/inbox/a.jpg (1 KB)"))
        assertEquals("2 Photo", AttachmentMessage.plain("Annex: /workspace/inbox/a.jpg (1KB) \n Annex: /workspace/inbox/b.png (1KB)"))
        assertEquals("a.pdf", AttachmentMessage.plain("Annex: /workspace/inbox/a.pdf (1 KB)"))
        assertEquals("a.pdf and other files", AttachmentMessage.plain("Annex: /workspace/inbox/a.pdf (1KB) \n Annex: /workspace/inbox/b.zip (1KB)"))
        assertEquals("Photos and documents", AttachmentMessage.plain("Annex: /workspace/inbox/a.jpg (1KB) \n Annex: /workspace/inbox/b.zip (1KB)"))
        assertEquals("No attachment \n, second row", AttachmentMessage.plain("No attachment \n, second row"))
    }

    @Test fun gridColumnsByCount() {
        assertEquals(1, PhotoGrid.columns(1))
        assertEquals(2, PhotoGrid.columns(2))
        assertEquals(3, PhotoGrid.columns(3))
        assertEquals(3, PhotoGrid.columns(4))
        assertEquals(3, PhotoGrid.columns(9))
        assertEquals(listOf(0, 1, 1, 1, 2, 2, 2, 3), listOf(0, 1, 2, 3, 4, 6, 5, 9).map(PhotoGrid::rows))
    }

    @Test fun badgeByExtension() {
        assertEquals("PDF", FileBadge.text("Contract pdf"))
        assertEquals("XLSX", FileBadge.text("Table xlsx"))
        assertEquals("Documentation", FileBadge.text("README"))
        assertEquals(FileBadge.Kind.Pdf, FileBadge.kind("a.PDF"))
        assertEquals(FileBadge.Kind.Sheet, FileBadge.kind("a.csv"))
        assertEquals(FileBadge.Kind.Doc, FileBadge.kind("a.docx"))
        assertEquals(FileBadge.Kind.Slides, FileBadge.kind("a.pptx"))
        assertEquals(FileBadge.Kind.Archive, FileBadge.kind("a.zip"))
        assertEquals(FileBadge.Kind.Other, FileBadge.kind("a.apk"))
    }

    private fun photo(n: Int) = PendingAttachment("content://m/$n", "p$n.jpg", 1L)
    private val file = PendingAttachment("content://f/1", "a.pdf", 1L)

    @Test fun traySelectsDeselectsAndStopsAtNine() {
        var items = emptyList<PendingAttachment>()
        for (i in 0 until AttachTray.LIMIT) {
            val t = AttachTray.toggle(items, photo(i))
            assertFalse(t.full)
            items = t.items
        }
        val full = AttachTray.toggle(items, photo(99))
        assertTrue(full.full)
        assertEquals(items, full.items)
        // You can cancel one and then you can choose
        items = AttachTray.toggle(items, photo(3)).items
        assertEquals(AttachTray.LIMIT - 1, items.size)
        assertNull(AttachTray.order(items, "content://m/3"))
        assertEquals(4, AttachTray.order(items, "content://m/4"))
        assertFalse(AttachTray.toggle(items, photo(99)).full)
    }

    @Test fun trayAddSkipsDuplicatesAndCountsWhatDidNotFit() {
        val (items, dropped) = AttachTray.add(listOf(photo(0)), listOf(photo(0), file) + (1..9).map(::photo))
        assertEquals(AttachTray.LIMIT, items.size)
        assertEquals(listOf("content://m/0", "content://f/1"), items.take(2).map { it.uri })
        assertEquals(2, dropped)
        // The serial number of the photo is only a few
        assertEquals(2, AttachTray.order(items, "content://m/1"))
        assertNull(AttachTray.order(items, "content://f/1"))
        assertFalse(file.photo)
        assertTrue(photo(1).photo)
    }

    @Test fun sendNeedsWordsOrAttachmentsAndNotWhileCopying() {
        assertFalse(AttachTray.canSend("", emptyList(), importing = false))
        assertFalse(AttachTray.canSend("  ", emptyList(), importing = false))
        assertTrue(AttachTray.canSend("hi", emptyList(), importing = false))
        assertTrue(AttachTray.canSend("", listOf(file), importing = false))
        assertFalse(AttachTray.canSend("hi", listOf(file), importing = true))
    }
}
