package com.wangzan101.ultronpro.voice.ui

import com.wangzan101.ultronpro.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.ultronpro.voice.model.VoiceAccount
import com.wangzan101.ultronpro.voice.model.VoiceAccountManager
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.VoiceCredentialStore
import com.wangzan101.ultronpro.voice.model.VoiceCredentials
import com.wangzan101.ultronpro.voice.model.testCredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "New Voice-Put-in Account": account number is visible, often in Chinese, with spaces; only `[A-Za-z0-9._:-]` is received by a certificate number.
 * In the past, the account name was directly used as the number. Once the Key was filled in and saved, an IllegalArgumentException (crash) was thrown when clicking.
 */
class OwnedVoiceAccountSaveTest {
    private val names = listOf("Bean bag, live voice", "Ali Token Plan", "my voice/v1", "Voice", "x".repeat(300), "volc-live")

    @Test fun `any account name saves its key and app id and reads them back`() {
        val store = testCredentialStore()
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        val manager = VoiceAccountManager(catalog, store)
        names.forEach { name ->
            val service = ownedVoiceService(name)
            manager.saveVoiceAccount(service, VoiceCredentials(apiKey = "k-$name", appId = "123456789"))
            val secretId = (service.account as VoiceAccount.VoiceOwned).secretId
            assertTrue(secretId, VoiceCredentialStore.validSecretId(secretId))
            assertEquals(name.trim(), catalog.state.value.services.single { it.id == service.id }.name)
            val read = store.read(secretId)!!
            assertEquals("k-$name", read.apiKey)
            assertEquals("123456789", read.appId)
        }
    }

    @Test fun `names that were already valid keep their credential id, others never collide`() {
        // The English names that could be saved before still use the original numbers, and the saved Keys can still be found.
        assertEquals("volc-live", (ownedVoiceService(" volc-live ").account as VoiceAccount.VoiceOwned).secretId)
        val ids = (names + listOf("Bean bag, live voice 2", "my voice_v1", "my_voice/v1")).map {
            (ownedVoiceService(it).account as VoiceAccount.VoiceOwned).secretId
        }
        assertEquals(ids.size, ids.toSet().size)
    }
}
