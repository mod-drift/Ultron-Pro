package com.wangzan101.ultronpro.voice.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VoiceSettings
import com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.model.TtsSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Read the answer page "No" at the top, "this phone" is a system speech synthesis, and "listen" on the right, and "show" and "speech" below, in the line selected
 * The "no" option, "no" or "when" or "when" to turn it back, and "add service providers" to open a list of sifted voice-sifted entries.
 */
@RunWith(AndroidJUnit4::class)
class ReadAloudPageTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val voiceModels = VoiceModelEnvironment.get(context)
    private val settings = VoiceSettings.get(context)
    private var wasEnabled = true
    private var wasSelected = voiceModels.tts.current()

    @Before fun pickSystemVoice() {
        wasEnabled = settings.state.value.enabled
        wasSelected = voiceModels.tts.current()
        settings.setEnabled(true)
        voiceModels.tts.select(TtsSelectionController.SYSTEM_TTS_REF)
    }

    @After fun restore() {
        settings.setEnabled(wasEnabled)
        voiceModels.tts.select(wasSelected)
    }

    @Test fun offTurnsReadingOffAndPickingTheSystemVoiceTurnsItBackOn() {
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent {
            UltronProTheme { ReadAloudPage(voiceModels, settings, ProviderStore.get(context), onBack = {}, onAsk = { asked += it }) }
        }
        val system = "voice-choice-${TtsSelectionController.SYSTEM_TTS_REF.serviceId}-${TtsSelectionController.SYSTEM_TTS_REF.modelId}"
        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithTag(system).assertIsSelected()
        compose.onNodeWithTag("read-aloud-try").assertExists()
        compose.onNodeWithTag("tts-voice").assertExists()
        compose.onNodeWithText("When do you read it?").assertExists()

        compose.onNodeWithTag("read-aloud-off").performClick()
        compose.waitForIdle()
        assertFalse(settings.state.value.enabled)
        compose.onNodeWithTag("read-aloud-off").assertIsSelected()
        compose.onNodeWithText("When do you read it?").assertDoesNotExist()
        compose.onNodeWithTag("read-aloud-try").assertDoesNotExist()

        compose.onNodeWithTag(system).performClick()
        compose.waitForIdle()
        assertTrue(settings.state.value.enabled)
        compose.onNodeWithTag(system).assertIsSelected()

        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Speak)), asked)
    }
}
