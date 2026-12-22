package com.wangzan101.ultronpro.voice.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.voice.model.VoiceAccountResolver
import com.wangzan101.ultronpro.voice.model.VoiceAdapterRegistry
import com.wangzan101.ultronpro.voice.model.VoiceCatalogBackend
import com.wangzan101.ultronpro.voice.model.VoiceCatalogStore
import com.wangzan101.ultronpro.voice.model.VoiceCredentialStore
import com.wangzan101.ultronpro.voice.model.VoiceModelEnvironment
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Speech model directory page: system models and ability badges are visible, and adding/editing/deleting your own models is available. */
@RunWith(AndroidJUnit4::class)
class VoiceCatalogScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private fun show(): VoiceModelEnvironment {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = VoiceCatalogStore(
            object : VoiceCatalogBackend {
                override fun read(): String? = null
                override fun write(value: String): Boolean = true
            },
            migrated = true,
        )
        val credentials = VoiceCredentialStore.create(context)
        val environment = VoiceModelEnvironment(
            catalog = catalog,
            accountResolver = VoiceAccountResolver(ProviderStore.get(context), credentials),
            registry = VoiceAdapterRegistry(),
            credentials = credentials,
            credentialStore = credentials,
        )
        compose.setContent { VoiceCatalogScreen(environment, onBack = {}) }
        return environment
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    @Test fun catalogListsSystemModelWithCapabilityBadge() {
        show()
        compose.onNodeWithTag("voice-model-system-stt").assertExists()
        compose.onNodeWithTag("voice-cap-stt-system-stt").assertExists()
    }

    @Test fun missingRequiredFieldsAreFlaggedOnTheirOwnFields() {
        show()
        compose.onNodeWithTag("voice-catalog-add").performClick()

        // Both required fields are empty: report each once below the field and will not repeat at the bottom.
        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-catalog-service-name-error").assertExists()
        compose.onNodeWithTag("voice-catalog-model-id-error").assertExists()

        // Fill in account name: the red word of this one disappears, the other still hints
        compose.onNodeWithTag("voice-catalog-service-name").performTextInput("Local services")
        compose.onNodeWithTag("voice-catalog-service-name-error").assertDoesNotExist()
        compose.onNodeWithTag("voice-catalog-model-id-error").assertExists()

        // And fill in the model. ID, all through
        compose.onNodeWithTag("voice-catalog-model-id").performTextInput("test-model")
        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-catalog-model-id-error").assertDoesNotExist()
        compose.onNodeWithTag("voice-model-test-model").assertExists()
    }

    @Test fun capabilityRowTogglesFromTheWholeLine() {
        show()
        compose.onNodeWithTag("voice-catalog-add").performClick()
        click("voice-catalog-cap-stt")
        compose.onNodeWithTag("voice-catalog-stt-protocol-AudioTranscriptions").assertExists()
        click("voice-catalog-cap-stt")
        compose.onNodeWithTag("voice-catalog-stt-protocol-AudioTranscriptions").assertDoesNotExist()
    }

    @Test fun addEditAndDeleteSelfHostedModel() {
        show()
        val modelId = "test-" + UUID.randomUUID().toString().substring(0, 8)

        // Add
        compose.onNodeWithTag("voice-catalog-add").performClick()
        compose.onNodeWithTag("voice-catalog-service-name").performTextInput("Local services")
        compose.onNodeWithTag("voice-catalog-model-id").performTextInput(modelId)
        compose.onNodeWithTag("voice-catalog-display-name").performTextInput("Test Model")
        click("voice-catalog-cap-stt")
        click("voice-catalog-save-unverified")
        compose.onNodeWithTag("voice-model-$modelId").assertExists()
        compose.onNodeWithTag("voice-cap-stt-$modelId").assertExists()

        // Edit
        click("voice-model-edit-$modelId")
        compose.onNodeWithTag("voice-catalog-display-name").performTextClearance()
        compose.onNodeWithTag("voice-catalog-display-name").performTextInput("Test Model X")
        click("voice-catalog-save-unverified")
        compose.onNodeWithText("Test Model X").assertExists()

        // Delete: Confirm that the copy names the model and states that it cannot be restored
        click("voice-model-delete-$modelId")
        compose.onNodeWithText("The test model X and its full capabilities will be removed from the machine and cannot be restored.").assertExists()
        compose.onNodeWithTag("voice-catalog-delete-confirm").performClick()
        compose.onNodeWithTag("voice-model-$modelId").assertDoesNotExist()
    }
}
