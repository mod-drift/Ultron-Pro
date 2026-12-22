package com.wangzan101.ultronpro.core.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** The way the attachment line is written: words first, one line for each attachment at the end, split back; the way it was written in the old dialogue just looked like the words in the attachment line. */
class AttachmentLinesTest {
    @Test fun composeWritesWhatParseReads() {
        val files = listOf("/workspace/inbox/a.png" to "3 KB", "/workspace/inbox/b.docx" to "1.0 MB")
        val text = AttachmentLines.compose("Check it out", files)
        assertEquals("Check \n Annex: /workspace/inbox/a.png(3KB) \n Annex: /workspace/inbox/b.docx (1.0KKKK9KT)", text)
        assertEquals(AttachmentLines.Parsed(files, "Check it out"), AttachmentLines.parse(text))
        assertEquals("Annex: /workspace/inbox/a.png (3 KB)", AttachmentLines.compose("", listOf("/workspace/inbox/a.png" to "3 KB")))
    }

    // The writings that were left in the old conversation: names with brackets, attachments without words, sizes bytes
    @Test fun oldMessagesParseTheSameWay() {
        assertEquals(
            AttachmentLines.Parsed(listOf("/workspace/inbox/ Report (1).csv" to "2 KB", "/workspace/inbox/x" to "512 B"), ""),
            AttachmentLines.parse("Annex: /workspace/inbox/ Statement (1). csv (2 KB) \n Annex: /workspace/inbox/x (512B)"),
        )
    }

    @Test fun linesThatOnlyLookLikeAttachmentsStayInTheWords() {
        for (t in listOf("Annex: /etc/passwd (1 KB)", "Annex: /workspace/inbox/a.pdf", "Annex: /workspace/inbox/a.pdf (large)", "Look at the attachment: /workspace/inbox/a.pdf (1 KB)")) {
            assertEquals(t, AttachmentLines.Parsed(emptyList(), t), AttachmentLines.parse(t))
        }
        assertEquals(AttachmentLines.Parsed(emptyList(), "A normal sentence"), AttachmentLines.parse("  A normal sentence "))
    }

    // Rounded to 1024 KB re-sized to MB without "1024 KB"
    @Test fun sizeLabelNeverShows1024Kb() {
        assertEquals("1023 KB", AttachmentLines.sizeLabel(1_048_063))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_064))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_500))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_575))
        assertEquals("1.0 MB", AttachmentLines.sizeLabel(1_048_576))
        assertEquals("1023 B", AttachmentLines.sizeLabel(1023))
        assertEquals("1 KB", AttachmentLines.sizeLabel(1024))
    }
}
