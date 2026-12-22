package com.wangzan101.ultronpro.browser

import com.wangzan101.ultronpro.cap.web.DataUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** blob:/data in the built-in browser: download routing, naming and content decoding; does not run on the device. */
class PageDownloadsTest {
    @Test
    fun routesOnlyWebBlobAndDataAddresses() {
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("https://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HTTP://example.com/a.pdf"))
        assertEquals(PageDownloads.Kind.BLOB, PageDownloads.kind("blob:https://example.com/1a2b"))
        assertEquals(PageDownloads.Kind.DATA, PageDownloads.kind("DATA:text/plain,hi"))
        assertNull(PageDownloads.kind("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(PageDownloads.kind("file:///sdcard/a.pdf"))
        assertNull(PageDownloads.kind("content://com.example/a.pdf"))
        assertNull(PageDownloads.kind(""))
    }

    @Test
    fun schemeCaseIsNormalizedBeforeRouting() {
        assertEquals("http://example.com/a.pdf", PageDownloads.normalized("HTTP://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
        assertEquals("data:text/plain,hi", PageDownloads.normalized("DATA:text/plain,hi"))
        assertEquals("blob:https://a/1", PageDownloads.normalized("blob:https://a/1"))
        // I don't recognize the agreement, I don't know what it is
        assertEquals("not a url", PageDownloads.normalized("not a url"))
        assertEquals("", PageDownloads.normalized(""))
        assertEquals("intent://scan/#Intent;scheme=zxing;end", PageDownloads.normalized("intent://scan/#Intent;scheme=zxing;end"))
        // Only protocol name, no back host name, path
        assertEquals("http://Example.COM/A?B=C", PageDownloads.normalized("HTTP://Example.COM/A?B=C"))
        // Serial and decoding are the same address: uppercase protocol recognized as WEB, then then formalise it as lowercase
        assertEquals(PageDownloads.Kind.WEB, PageDownloads.kind("HtTpS://example.com/a.pdf"))
        assertEquals("https://example.com/a.pdf", PageDownloads.normalized("HtTpS://example.com/a.pdf"))
    }

    @Test
    fun pickedNameFollowsHeaderThenPageThenMime() {
        assertEquals("from-header.pdf", PageDownloads.name("attachment; filename=\"from-header.pdf\"", "page.csv", "text/plain"))
        assertEquals("page.csv", PageDownloads.name(null, "page.csv", "text/plain"))
        // Page Cleans up names: Remove Path
        assertEquals("x.sh", PageDownloads.name(null, "../../x.sh", null))
        // None of them used download, and one by type when no extension was available
        assertEquals("download", PageDownloads.name(null, null, null))
        assertEquals("download.csv", PageDownloads.name(null, "", "text/csv"))
        assertEquals("report.csv", PageDownloads.name(null, "report", "text/csv"))
        // Long-term name cut short, keep extension
        val capped = PageDownloads.name(null, "a".repeat(200) + ".pdf", null)
        assertTrue(capped, capped.length <= 80 && capped.endsWith(".pdf"))
    }

    @Test
    fun overlongPageDownloadNameStaysBounded() {
        // <a download> The super long name given is still bounded and the extension is retained.
        val name = PageDownloads.name(null, "a".repeat(5_000) + ".pdf", null)
        assertTrue(name, name.length <= 100)
        assertTrue(name, name.endsWith(".pdf"))
    }

    @Test
    fun contentTypeIsKeptOnlyWhenItLooksLikeOne() {
        assertEquals("text/csv", PageDownloads.mimeOf("text/csv; charset=utf-8"))
        assertEquals("image/png", PageDownloads.mimeOf("IMAGE/PNG"))
        assertNull(PageDownloads.mimeOf(""))
        assertNull(PageDownloads.mimeOf(null))
        // The strange type of web report doesn't go to the download library
        assertNull(PageDownloads.mimeOf("<script>"))
        assertNull(PageDownloads.mimeOf("text"))
        assertNull(PageDownloads.mimeOf("text/"))
    }

    @Test
    fun dataUrlDecodesBase64AndPercentPayloads() {
        val base64 = DataUrl.decode("data:text/plain;base64,aGVsbG8=", 1024) as DataUrl.Content.Ok
        assertEquals("text/plain", base64.mime)
        assertArrayEquals("hello".toByteArray(), base64.bytes)

        val raw = DataUrl.decode("data:application/octet-stream,%FF%80+a", 1024) as DataUrl.Content.Ok
        assertEquals("application/octet-stream", raw.mime)
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x2B, 0x61), raw.bytes)

        // No head type, no type, the content is still original
        val plain = DataUrl.decode("data:,abc", 1024) as DataUrl.Content.Ok
        assertNull(plain.mime)
        assertEquals("abc", String(plain.bytes))

        // protocol name recognized; type does not bring "DATA:" together
        val upper = DataUrl.decode("DATA:text/csv;base64,YSxi", 1024) as DataUrl.Content.Ok
        assertEquals("text/csv", upper.mime)
        assertArrayEquals("a,b".toByteArray(), upper.bytes)
        assertEquals("download.csv", PageDownloads.name(null, null, upper.mime))
    }

    @Test
    fun dataUrlRejectsBadPayloadsAndOversizedContent() {
        for (payload in listOf("%", "%0", "%GG", "%G0", "abc%2")) {
            val failed = DataUrl.decode("data:application/octet-stream,$payload", 1024) as DataUrl.Content.Failed
            assertEquals(payload, DataUrl.BAD, failed.error)
        }
        assertEquals(DataUrl.BAD, (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).error)
        // The long, long base64, is rejected before decoded
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64," + "A".repeat(200), 30) as DataUrl.Content.Failed).error)
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain," + "a".repeat(100), 30) as DataUrl.Content.Failed).error)
        // Undo once after decoupling: 64 byte content is released by length at upper limit 60, decoded and rejected
        val b64 = Base64.getEncoder().encodeToString(ByteArray(64))
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain;base64,$b64", 60) as DataUrl.Content.Failed).error)
        // The failure record still has a type, so it's easier to name
        assertEquals("text/plain", (DataUrl.decode("data:text/plain;base64,!!!!", 1024) as DataUrl.Content.Failed).mime)
    }

    @Test
    fun dataUrlStopsAtByteLimitWhileDecoding() {
        // Non-Base64: is released by length (300 < 200 upper limit 3) but bytes are released beyond 200, writing to 200 more than stop
        val payload = "Snow".repeat(100) // 3 bytes for each word
        assertEquals(DataUrl.TOO_LARGE, (DataUrl.decode("data:text/plain,$payload", 200) as DataUrl.Content.Failed).error)
        // Small content within the upper limit remains the same
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 400) as DataUrl.Content.Ok).bytes.size)
        // It's the same as the ceiling
        assertEquals(300, (DataUrl.decode("data:text/plain,$payload", 300) as DataUrl.Content.Ok).bytes.size)
        // Combining the percentage transliteration and multi-bytes: 32 word overwrite (up to 180 when cap 60) actually deciphered bytes above the limit and stop in half
        assertEquals(
            DataUrl.TOO_LARGE,
            (DataUrl.decode("data:text/plain,%41" + "Snow".repeat(30), 60) as DataUrl.Content.Failed).error,
        )
    }
}
