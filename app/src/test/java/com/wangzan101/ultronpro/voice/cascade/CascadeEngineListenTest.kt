package com.wangzan101.ultronpro.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.ultronpro.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.ultronpro.voice.model.SttSelection
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.adapters.testPackEntry
import com.wangzan101.ultronpro.voice.model.voiceTestEnvironment
import com.wangzan101.ultronpro.voice.ondevice.OnDeviceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Test

class CascadeEngineListenTest {
    private val families = mapOf("sense" to "sense_voice", "whisper" to "whisper")

    init { OnDeviceCatalog.familyOf = { families[it] } }

    @After fun restore() { OnDeviceCatalog.familyOf = { null } }

    @Test fun callsNeverListenWithSlowOnDevicePacks() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("whisper"))
        val pack = OnDeviceCatalog.ref("whisper")
        catalog.setSttSelection(SttSelection.Model(pack))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))

        // Word-by-word voicebag calls are not used, and "no audio-writing model" is obtained as if you had only a mobile phone self-identified
        assertNull(engine.listenRef(CallUse.InApp))
        assertNull(engine.listenRef(CallUse.Phone))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.InApp))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.Phone))
    }

    @Test fun callsListenWithWholeSentencePacks() {
        // The voice package (SenseVoice family) that produces a whole sentence at once can be used for calls: select it by voice input, or select it by yourself through AI phone.
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("sense"))
        val pack = OnDeviceCatalog.ref("sense")
        catalog.setSttSelection(SttSelection.Model(pack))
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))
        assertEquals(pack, engine.listenRef(CallUse.InApp))
        assertEquals(pack, engine.listenRef(CallUse.Phone))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        assertEquals(pack, engine.listenRef(CallUse.Phone))
    }
}
