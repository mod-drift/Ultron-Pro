package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.device.CredentialKind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class DeviceAccessSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun settings() = DeviceAccessSettings(tmp.root, AesGcmKeyCipher { key })

    @Test fun defaultsOpenAndPersistsEncrypted() {
        val s = settings()
        assertTrue(s.enabled)
        assertTrue(s.localEnabled)
        s.setCredential(CredentialKind.Password, "Test pass!4")
        assertFalse(tmp.root.resolve("device-access.bin").readText(Charsets.ISO_8859_1).contains("Test pass!4"))
        val reloaded = settings()
        assertTrue(reloaded.enabled)
        reloaded.credential()!!.use { assertEquals("Test pass!4", String(it.value)) }
    }

    @Test fun failureAndProcessRestartCannotResetAttemptPermission() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use { assertTrue(s.beginAttempt(it)); assertFalse(s.beginAttempt(it)) }
        val next = settings()
        assertTrue(next.attemptBlocked)
        next.setEnabled(false); next.setEnabled(true)
        assertTrue(next.attemptBlocked)
        next.setCredential(CredentialKind.Pin, "123456")
        assertFalse(next.attemptBlocked)
    }

    @Test fun replacingCredentialInvalidatesAnInFlightCopy() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use { old ->
            s.setCredential(CredentialKind.Pin, "654321")
            assertFalse(s.beginAttempt(old))
        }
    }

    @Test fun completionDoesNotUndoConcurrentDisable() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        s.credential()!!.use {
            assertTrue(s.beginAttempt(it)); s.setEnabled(false); s.completeAttempt(it)
            assertFalse(s.enabled); assertFalse(s.attemptBlocked)
        }
        s.clearCredential()
        assertNull(settings().credential())
    }

    /** A switch manages the local and remote locations; the two occupancies are still inaccessible to each other: the remote occupancy does not block the local occupancy, and the local occupancy is only placed once and survives restarts. */
    @Test fun oneSwitchServesBothSourcesWithSeparateAttemptLatches() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456")
        s.setEnabled(false)
        assertFalse(s.enabled); assertFalse(s.localEnabled); assertFalse(settings().localEnabled)
        s.setEnabled(true)
        val latching = settings()
        assertTrue(latching.localEnabled)
        latching.credential()!!.use { assertTrue(latching.beginAttempt(it)) }
        assertTrue(latching.attemptBlocked)
        assertTrue(latching.beginLocalAttempt())
        assertFalse(latching.beginLocalAttempt())
        val fresh = settings()
        assertTrue(fresh.attemptBlocked)
        assertFalse(fresh.beginLocalAttempt())
        fresh.credential()!!.use { assertFalse(fresh.beginAttempt(it)) }
    }

    /** The old file is a remote switch and a local switch: if either one is turned on or a lock screen password has been saved, it will be turned on, and if both are turned off, the one without a password saved will remain off. */
    @Test fun oldTwoSwitchFilesMigrateToTheOneSwitch() {
        fun old(remote: Boolean, local: Boolean, pin: Boolean): Boolean {
            val o = buildString {
                append("""{"enabled":$remote,"local_enabled":$local,"blocked":false,"local_blocked":false""")
                append(if (pin) ""","revision":"r1","kind":"Pin","credential":"123456"}""" else ""","revision":""}""")
            }
            tmp.root.resolve("device-access.bin").writeBytes(AesGcmKeyCipher { key }.encrypt(o.toByteArray()))
            return settings().enabled
        }
        assertTrue(old(remote = true, local = false, pin = false))
        assertTrue(old(remote = false, local = true, pin = false))
        assertTrue(old(remote = false, local = false, pin = true))
        assertFalse(old(remote = false, local = false, pin = false))
    }

    @Test fun corruptCiphertextAndLostKeyFailClosed() {
        val s = settings(); s.setCredential(CredentialKind.Pin, "123456"); s.setEnabled(true)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertFalse(DeviceAccessSettings(tmp.root, AesGcmKeyCipher { other }).enabled)
        tmp.root.resolve("device-access.bin").writeText("broken")
        assertFalse(settings().enabled)
        assertNull(settings().credential())
    }

    /** The "Close on the virtual screen" is used to live without the "Lightscreen" being activated. */
    @Test fun virtualDisplayWhileLockedPersistsIndependently() {
        val s = settings()
        assertTrue(s.config.value.virtualDisplayWhileLocked)
        s.setVirtualDisplayWhileLocked(false)
        assertFalse(s.config.value.virtualDisplayWhileLocked)
        assertFalse(settings().config.value.virtualDisplayWhileLocked)
        s.setEnabled(false)
        assertFalse(s.config.value.virtualDisplayWhileLocked)
        assertFalse(s.enabled)
    }

    /** The old 0.1.66 file "Default-off false" left by 0.1.66, which is upgraded and then processed by default; the user has to save the switch to the level of the level before moving it. */
    @Test fun virtualDisplayWhileLockedMigratesOldDefaultOffToOn() {
        fun oldWithFalse(): DeviceAccessSettings {
            val o = """{"unlock":true,"virtual_display_while_locked":false,"blocked":false,"local_blocked":false,"revision":""}"""
            tmp.root.resolve("device-access.bin").writeBytes(AesGcmKeyCipher { key }.encrypt(o.toByteArray()))
            return settings()
        }
        assertTrue(oldWithFalse().config.value.virtualDisplayWhileLocked)
        val s = oldWithFalse()
        s.setVirtualDisplayWhileLocked(false)
        assertFalse(settings().config.value.virtualDisplayWhileLocked)
    }
}
