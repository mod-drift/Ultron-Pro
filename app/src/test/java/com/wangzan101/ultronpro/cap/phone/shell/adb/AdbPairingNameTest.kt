package com.wangzan101.ultronpro.cap.phone.shell.adb

import org.junit.Assert.assertEquals
import org.junit.Test

class AdbPairingNameTest {
    private val appId = "com.wangzan101.ultronpro"

    @Test
    fun defaultPackageKeepsOriginalName() {
        assertEquals("ultronpro@Pixel 8", adbPairingName(appId, "Pixel 8"))
        assertEquals("ultronpro@", adbPairingName(appId, ""))
    }

    @Test
    fun sideBySideInstallsIncludeThePackageSuffix() {
        assertEquals("ultronpro-dev@Pixel 8", adbPairingName("$appId.dev", "Pixel 8"))
        assertEquals("ultronpro-logs@Pixel 8", adbPairingName("$appId.logs", "Pixel 8"))
        assertEquals("ultronpro-qa.beta@Pixel 8", adbPairingName("$appId.qa.beta", "Pixel 8"))
        assertEquals("ultronpro-dev@", adbPairingName("$appId.dev", ""))
    }
}
