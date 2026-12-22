package com.wangzan101.ultronpro.calls

import com.wangzan101.ultronpro.voice.model.VoiceModelError
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Where to get the credentials for the voice assignment task: after moving to the directory, the file number is the directory model number, which cannot be found in the old archives. */
class CallVoiceBriefingCredentialsTest {
    private val credentials = VolcRealtimeCredentials(apiKey = "sk-test")
    private val catalogProfile = CallVoiceProfile(id = "doubao-realtime-voice", name = "Bean buns", model = "doubao-realtime-voice")

    @Test fun afterMigrationReadsTheCatalogEvenThoughTheLegacyStoreHasNoSuchProfile() {
        val got = briefingCredentials(migrated = true, profile = catalogProfile, legacy = { null }, catalog = { credentials })

        assertSame(credentials, got)
    }

    @Test fun beforeMigrationReadsTheLegacyStoreByProfileId() {
        val legacy = { id: String -> if (id == "default") credentials else null }

        assertSame(credentials, briefingCredentials(migrated = false, profile = catalogProfile.copy(id = "default"), legacy = legacy,
            catalog = { throw AssertionError("the catalog is not read before migration") }))
        assertNull(briefingCredentials(migrated = false, profile = catalogProfile, legacy = legacy, catalog = { credentials }))
    }

    @Test fun noRealtimeModelSelectedMeansNotConfigured() {
        assertNull(briefingCredentials(migrated = true, profile = catalogProfile, legacy = { credentials },
            catalog = { throw VoiceModelError.IncompleteConfig("nothing selected") }))
    }
}
