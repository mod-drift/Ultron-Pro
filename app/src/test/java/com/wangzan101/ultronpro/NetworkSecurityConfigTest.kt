package com.wangzan101.ultronpro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guarding of network security configuration: Self-built services on the enterprise intranet are directly connected by these two statements (plain text http + CA installed by the user),
 * The deletion of any of these items will be degraded to the "encrypted endpoint of the system-only certificate" and the #361 scene is not reconnected.
 */
class NetworkSecurityConfigTest {

    private fun baseConfig(): Element {
        val file = File("src/main/res/xml/network_security_config.xml")
        assertTrue("network security config not found from ${File(".").absolutePath}", file.exists())
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val configs = doc.getElementsByTagName("base-config")
        assertEquals("expected exactly one base-config", 1, configs.length)
        return configs.item(0) as Element
    }

    /** Most of the model services that users run on their local machine or local area network only have http. If this is deleted, they will not be able to connect at all. */
    @Test
    fun cleartextStaysPermitted() {
        assertEquals("true", baseConfig().getAttribute("cleartextTrafficPermitted"))
    }

    /**
     * The self-built endpoint (GPUStack/vLLM class) issued by CA within the company is dependent on the user CA: a default for the visible declaration of the post-Operator system
     * User certificates are no longer accepted. Ordinary users without root cannot install into the system trust zone. Installing CA requires the user to actively operate in the system settings.
     */
    @Test
    fun trustAnchorsIncludeUserInstalledCertificates() {
        val anchors = baseConfig().getElementsByTagName("certificates")
        val sources = (0 until anchors.length).map { (anchors.item(it) as Element).getAttribute("src") }
        assertEquals(setOf("system", "user"), sources.toSet())
    }
}
