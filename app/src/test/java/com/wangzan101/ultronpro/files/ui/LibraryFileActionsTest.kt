package com.wangzan101.ultronpro.files.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFileActionsTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** The copy together with `.tmp` should fit into 255 bytes of the file name, keep the extension (according to its recognition type when put into draft and preview), and do not split the characters. */
    @Test fun copyNameKeepsTheExtensionAndFitsTheFileSystem() {
        val ascii = LibraryFileActions.copyName("r".repeat(230) + ".xlsx")
        assertTrue(ascii, ascii.endsWith(".xlsx"))
        assertTrue(bytes("$ascii.tmp") <= 255)

        // Bytes:Chinese 83 One word and one word. .pdf Yes. 253 Bytes,Put it on. .tmp It's over.
        val cjk = LibraryFileActions.copyName("Report".repeat(83) + ".pdf")
        assertTrue(cjk, cjk.endsWith(".pdf"))
        assertTrue(bytes("$cjk.tmp") <= 255)

        // The 240 byte that emoji can't put it away, throw it all away, leave it half
        assertEquals("a".repeat(233) + ".txt", LibraryFileActions.copyName("a".repeat(233) + "\uD83D\uDE00" + ".txt"))

        assertEquals("Contract pdf", LibraryFileActions.copyName("Contract pdf"))
        assertEquals("a_b.txt", LibraryFileActions.copyName("a/b.txt"))
        assertEquals("attachment", LibraryFileActions.copyName(".."))
    }
}
