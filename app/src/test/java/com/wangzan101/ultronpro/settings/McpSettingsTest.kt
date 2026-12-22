package com.wangzan101.ultronpro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class McpSettingsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun settings() = McpSettings(tmp.root, AesGcmKeyCipher { key })

    @Test fun offByDefaultAndTheSwitchSurvivesARestart() {
        assertFalse(settings().enabled.value)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
        settings().setEnabled(true)
        assertTrue(settings().enabled.value)
        settings().setEnabled(false)
        assertFalse(settings().enabled.value)
    }

    @Test fun unreadableFileMeansOff() {
        tmp.root.resolve("mcp.json").writeText("{oops")
        assertFalse(settings().enabled.value)
    }

    @Test fun tokenIsRandomStableAndStoredEncrypted() {
        val token = settings().token()
        assertTrue(token.length >= 40)
        assertEquals(token, settings().token())
        // It's a secret. It's not read in the original
        val raw = tmp.root.resolve("mcp-token.bin").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains(token))
        // One key, like the key library, is gone, and one is not read, and another is created
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNotEquals(token, McpSettings(tmp.root, AesGcmKeyCipher { other }).token())
    }

    @Test fun startupHandsTheLegacyTokenDigestOverForMigration() {
        val token = settings().token()
        val migrated = mutableListOf<String>()
        McpSettings(tmp.root, AesGcmKeyCipher { key }, migrateTaskOwner = { migrated += it })
        assertEquals(listOf(com.wangzan101.ultronpro.core.remote.RemoteOwnership.of(token)), migrated)
        // Do not generate and move token files without them
        val empty = tmp.newFolder()
        McpSettings(empty, AesGcmKeyCipher { key }, migrateTaskOwner = { migrated += it })
        assertFalse(empty.resolve("mcp-token.bin").exists())
    }

    @Test fun regenerateReplacesTheToken() {
        val s = settings()
        val old = s.token()
        val fresh = s.regenerate()
        assertNotEquals(old, fresh)
        assertEquals(fresh, s.token())
        assertEquals(fresh, settings().token())
    }

    @Test fun portChangePersistsAndReloads() {
        val s = settings()
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        s.setPort(9123)
        assertEquals(9123, s.port)
        // Reread (extended start) the same, switch etc. are not affected
        s.setEnabled(true)
        val reloaded = settings()
        assertEquals(9123, reloaded.port)
        assertTrue(reloaded.enabled.value)
    }

    @Test fun portOutsideRangeIsRejected() {
        val s = settings()
        for (bad in listOf(1023, 65536, 0, -1)) {
            try {
                s.setPort(bad); fail("port $bad should be rejected")
            } catch (_: IllegalArgumentException) {}
        }
        assertEquals(McpSettings.DEFAULT_PORT, s.port)
        assertEquals(McpSettings.DEFAULT_PORT, settings().port)
    }

    @Test fun handEditedPortInFileStillRead() {
        // Only port from mcp.json can be edited manually before change; this stock configuration continues to read it
        tmp.root.resolve("mcp.json").writeText("""{"enabled":false,"port":9123,"historyEnabled":false}""")
        assertEquals(9123, settings().port)
    }
}
