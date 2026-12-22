package com.wangzan101.ultronpro.cap.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentsNamingTest {
    @Test fun stripsSeparatorsKeepsChinese() {
        assertEquals("Report (1).csv", Attachments.safeName("Report (1).csv"))
        assertEquals("etcpasswd", Attachments.safeName("../etc/passwd"))
        assertEquals("ab.txt", Attachments.safeName("a\\b.txt"))
        assertEquals("ab.txt", Attachments.safeName("a\u0000\u0007\nb.txt"))
        // Rewrite direction and zero width characters: the name displayed and the actual difference
        assertEquals("invoicefdp.exe", Attachments.safeName("invoice‮fdp.exe"))
        assertEquals("ab", Attachments.safeName("a​ b"))
        assertEquals("attachment", Attachments.safeName("/../\u0001"))
        assertEquals("hidden", Attachments.safeName(".hidden"))
        // Max. 120 words, and UTF-8 does not exceed 240 bytes (serialize system) and extension remains
        val long = Attachments.safeName("Long".repeat(300) + ".txt")
        assertTrue(long.toByteArray().size <= 240)
        assertTrue(long.endsWith(".txt"))
        assertEquals(120, Attachments.safeName("a".repeat(300)).length)
        val emoji = Attachments.safeName("😀".repeat(200))
        assertFalse(emoji.last().isHighSurrogate())
    }

    @Test fun numberedKeepsExtension() {
        assertEquals("a.csv", Attachments.numbered("a.csv", 1))
        assertEquals("a (2).csv", Attachments.numbered("a.csv", 2))
        assertEquals("README (3)", Attachments.numbered("README", 3))
        assertTrue(Attachments.numbered("x.tar.gz", 2).endsWith(".gz"))
    }

    @Test fun nameWithoutExtensionGetsOneFromItsType() {
        // The name given by the provider is not added by type ( "IMG_1234" ) so the photo is recognized and the page is opened
        assertEquals("IMG_1234.jpg", Attachments.withExtension("IMG_1234", "jpg"))
        assertEquals("attachment.pdf", Attachments.withExtension(Attachments.safeName(""), "pdf"))
        // Extension already in place, type not to move when extension is not given
        assertEquals("a.png", Attachments.withExtension("a.png", "jpg"))
        assertEquals("README", Attachments.withExtension("README", null))
        assertEquals("README", Attachments.withExtension("README", ""))
    }

    @Test fun onlyASpecificTypeGivesAnExtension() {
        // The broad type doesn't mean that it's not a file: it doesn't add an extension
        assertEquals(null, Attachments.specificType("application/octet-stream"))
        assertEquals(null, Attachments.specificType("*/*"))
        assertEquals(null, Attachments.specificType("image/*"))
        assertEquals(null, Attachments.specificType("jpeg"))
        assertEquals(null, Attachments.specificType(null))
        assertEquals("image/jpeg", Attachments.specificType("image/jpeg"))
        assertEquals("text/plain", Attachments.specificType("Text/Plain; charset=utf-8"))
    }

    @Test fun shareQuotaPerTask() {
        val q = ShareQuota(maxFiles = 2, maxBytes = 100)
        q.reserve(10); q.reserve(20)
        val third = runCatching { q.reserve(1) }.exceptionOrNull() as com.wangzan101.ultronpro.core.workspace.SandboxError
        assertEquals("share_limit", third.code)
        // Failed export is no more
        q.release(20)
        q.reserve(60)
        // Bytes as actually copied: less than reserved, still useful
        q.settle(60, 10)
        val bytes = ShareQuota(maxBytes = 100)
        bytes.reserve(90); bytes.settle(90, 50)
        bytes.reserve(50)
        assertEquals("share_limit", (runCatching { bytes.reserve(1) }.exceptionOrNull() as com.wangzan101.ultronpro.core.workspace.SandboxError).code)
    }
}
