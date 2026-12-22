package com.wangzan101.ultronpro.about

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class UltronProLinksTest {
    private val device = UltronProLinks.Device("Google", "Pixel 8", "14", 34, "0.1.0", "65fcf92")

    @Test
    fun fieldsPrefillVersionModelAndSystem() {
        val f = UltronProLinks.issueFields(device)
        assertEquals("0.1.0 (65fcf92)", f["ultron-version"])
        assertEquals("Google Pixel 8", f["model"])
        assertEquals("14 (SDK 34)", f["system"])
    }

    /** Do not write it again when the manufacturer name is already included in the model number. */
    @Test
    fun modelNotDoubled() {
        val f = UltronProLinks.issueFields(device.copy(manufacturer = "samsung", model = "SAMSUNG SM-S9180"))
        assertEquals("SAMSUNG SM-S9180", f["model"])
    }

    @Test
    fun issueUrlOpensBugTemplateEncoded() {
        val url = UltronProLinks.issueUrl(device)
        assertTrue(url.startsWith("https://github.com/mod-drift/Ultron-Pro/issues/new?template=bug_report.yml&"))
        val query = url.substringAfter('?')
        assertFalse("no raw spaces or newlines", query.any { it == ' ' || it == '\n' || it == '+' })
        URI(url)
        val params = query.split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals(UltronProLinks.issueFields(device), params - "template")
    }
}
