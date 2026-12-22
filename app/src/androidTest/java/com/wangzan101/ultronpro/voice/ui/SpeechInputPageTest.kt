package com.wangzan101.ultronpro.voice.ui

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.Provider
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderPresets
import com.wangzan101.ultronpro.settings.ui.models.AddForm
import com.wangzan101.ultronpro.settings.ui.models.ModelSetupUi
import com.wangzan101.ultronpro.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.SpeechChoice
import com.wangzan101.ultronpro.voice.SystemCapability
import com.wangzan101.ultronpro.voice.model.SttBinding
import com.wangzan101.ultronpro.voice.model.SttProtocol
import com.wangzan101.ultronpro.voice.model.SttSelection
import com.wangzan101.ultronpro.voice.model.SttSelectionController
import com.wangzan101.ultronpro.voice.model.VoiceAccount
import com.wangzan101.ultronpro.voice.model.VoiceSelections
import com.wangzan101.ultronpro.voice.model.VoiceCatalogSnapshot
import com.wangzan101.ultronpro.voice.model.VoiceModel
import com.wangzan101.ultronpro.voice.model.VoiceModelRef
import com.wangzan101.ultronpro.voice.model.VoiceService
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The voice input page, "No" on the top, "This phone" is a system recognition, and the service provider's model is a group of people who are using a model to get a phone
 * The selected row "Say a word" on the right and "Add service provider" at the bottom opens the list of sifts.
 */
@RunWith(AndroidJUnit4::class)
class SpeechInputPageTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val openai = Provider("p1", "My OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1")

    private fun ui(stt: SttSelection) = ModelSetupUi(
        AddForm.of(ProviderPresets.all.first()), providers = listOf(openai),
        systemSpeech = SystemCapability(available = true, onDevice = false),
        sttCatalog = VoiceCatalogSnapshot(
            services = listOf(
                SttSelectionController.SYSTEM_STT_SERVICE,
                VoiceService("provider:p1", "p1", VoiceAccount.ExistingProvider("p1")),
                VoiceService("stt-doubao", "Bean bag voice", VoiceAccount.VoiceOwned("s")),
            ),
            models = listOf(
                SttSelectionController.SYSTEM_STT_MODEL,
                VoiceModel("provider:p1", "gpt-transcribe", "gpt-transcribe", stt = SttBinding(SttProtocol.AudioTranscriptions)),
                VoiceModel("stt-doubao", "doubao", "Doubao Streaming", stt = SttBinding(SttProtocol.DoubaoStreaming)),
            ),
            selections = VoiceSelections(stt = stt),
        ),
    )

    @Test fun providersAreGroupedAndAddProviderOpensTheVoiceDirectory() {
        val picked = mutableListOf<Any>()
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent {
            UltronProTheme {
                SpeechInputPage(
                    ui(SttSelection.Model(SttSelectionController.SYSTEM_STT_REF)),
                    SpeechPickActions(pick = { picked += it }, pickRef = { picked += it }),
                    onBack = {}, onOpenVoicePacks = null, onAsk = { asked += it },
                )
            }
        }
        compose.onNodeWithTag("speech-system").assertIsSelected()
        compose.onNodeWithTag("speech-try").assertExists()
        compose.onNodeWithText("This phone").assertExists()
        compose.onNodeWithText("My OpenAI").performScrollTo()
        compose.onNodeWithText("Bean bag voice").performScrollTo()
        compose.onNodeWithText("- I'll write after I've finished. - I'll charge you by usage").assertExists()

        compose.onNodeWithTag("voice-choice-stt-doubao-doubao").performScrollTo().performClick()
        assertEquals(listOf<Any>(VoiceModelRef("stt-doubao", "doubao", com.wangzan101.ultronpro.voice.model.VoiceCapability.STT)), picked)

        compose.onNodeWithTag("speech-off").performClick()
        assertEquals(SpeechChoice.Off, picked.last())

        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Listen)), asked)
    }
}
