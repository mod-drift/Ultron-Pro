package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.core.model.VideoBackends
import com.wangzan101.ultronpro.voice.model.VoiceVendors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorsTest {
    @Test fun tablePointsAtRealPresetsVoiceAndVideo() {
        val labels = ProviderPresets.all.map { it.label }.toSet()
        for (v in Vendors.all) {
            v.presets.forEach { assertTrue("${v.id}: No $it preset", it in labels) }
            v.voice?.let { assertNotNull("${v.id}: No voice service provider $it", VoiceVendors.byId(it)) }
            v.video.forEach { assertNotNull("${v.id}: No video interface $it", VideoBackends.of(it)) }
            assertTrue("${v.id}: Nothing can be done", v.abilities.isNotEmpty())
        }
        assertEquals("id cannot repeat", Vendors.all.size, Vendors.all.map { it.id }.toSet().size)
    }

    @Test fun everyNonCustomPresetBelongsToOneVendor() {
        val local = setOf("Ollama", "LM Studio", ProviderPresets.custom.label)
        ProviderPresets.all.filter { it.label !in local }.forEach { p ->
            assertEquals("${p.label} should be exactly the same as one", 1, Vendors.all.count { p.label in it.presets })
        }
    }

    @Test fun eachVoiceVendorBelongsToOneVendor() {
        VoiceVendors.all.forEach { vv -> assertEquals(vv.id, 1, Vendors.all.count { it.voice == vv.id }) }
    }

    @Test fun abilitiesComeFromTheTableNotTheProtocol() {
        val deepSeek = Vendors.byPreset("DeepSeek")!!
        assertFalse(deepSeek.can(Ability.Image))
        assertTrue(deepSeek.can(Ability.Search))
        val ark = Vendors.byPreset("The volcano ark")!!
        assertTrue(ark.can(Ability.Video))
        // The volcano's voice needs a different account number: chat providers don't work
        assertFalse(ark.sharesKey(Ability.Speak))
        assertTrue(ark.sharesKey(Ability.Video))
    }
}
