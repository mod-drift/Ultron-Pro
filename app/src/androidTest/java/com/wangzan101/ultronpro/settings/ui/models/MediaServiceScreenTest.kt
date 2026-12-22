package com.wangzan101.ultronpro.settings.ui.models

import android.content.Context
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.Ability
import com.wangzan101.ultronpro.settings.AesGcmKeyCipher
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ImageModelSettings
import com.wangzan101.ultronpro.settings.ImageProtocol
import com.wangzan101.ultronpro.settings.ImageService
import com.wangzan101.ultronpro.settings.ProviderConfig
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.VideoSettings
import com.wangzan101.ultronpro.settings.connect
import com.wangzan101.ultronpro.core.model.ListedModel
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import javax.crypto.KeyGenerator

/**
 * Pictures, video model pages:The model of the provider is selected directly on a stand-alone basis,The selected line on the right is "Try the painting." / "Try to create.";
 * The timebar for one of the things that can be done is "can be done, not answered"; the services that were previously added separately are in a set, can be deleted; and the video page contains its own Key page.
 * After testing, restore the settings on both pages.
 */
@RunWith(AndroidJUnit4::class)
class MediaServiceScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE)
    private val saved = mutableMapOf<String, String?>()
    private val keys = listOf("image_settings", "image_service_keys", "video_settings", "video_service_keys")

    @Before fun clear() {
        keys.forEach { saved[it] = prefs.getString(it, null) }
        prefs.edit().apply { keys.forEach(::remove) }.commit()
    }

    @After fun restore() {
        prefs.edit().apply { keys.forEach { k -> saved[k]?.let { putString(k, it) } ?: remove(k) } }.commit()
    }

    private fun store(): ProviderStore {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return ProviderStore(tmp.root, AesGcmKeyCipher { key })
    }

    @Test fun withNoImageProviderItListsVendorsAndAddProviderOpensTheFilteredDirectory() {
        val asked = mutableListOf<VendorDirectoryRequest.Ask>()
        compose.setContent { UltronProTheme { ImageModelScreen(store(), onBack = {}, onAsk = { asked += it }) } }
        compose.onNodeWithTag("image-none").assertIsSelected()
        compose.onNodeWithTag("unconnected-zhipu").performScrollTo()
        compose.onNodeWithTag("media-add-provider").performScrollTo().performClick()
        assertEquals(listOf(VendorDirectoryRequest.Ask(Ability.Image)), asked)
    }

    @Test fun aConnectedProvidersImageModelsArePickedDirectly() {
        val s = store()
        s.connect("Thinking", ProviderConfig.Kind.OpenAiCompat, "https://open.bigmodel.cn/api/paas/v4", "key", emptyList<ListedModel>())
        compose.setContent { UltronProTheme { ImageModelScreen(s, onBack = {}) } }
        compose.onNodeWithTag("unconnected-bailian").assertDoesNotExist()
        compose.onNodeWithTag("media-try").assertDoesNotExist()
        compose.onNodeWithTag("media-model-cogview-4-250304").performScrollTo().performClick()
        val choice = ImageModelSettings.get(context).state.value.choice!!
        assertEquals("cogview-4-250304", choice.model)
        assertEquals(ImageProtocol.Zhipu, choice.protocol)
        compose.onNodeWithTag("media-try").assertExists()
        compose.onNodeWithText("Test").assertExists()
    }

    @Test fun anOldImageServiceIsAGroupThatTakesATypedModelAndCanBeDeleted() {
        val service = ImageService("image-service-1", "relay.example.com", "https://relay.example.com/v1", ImageProtocol.OpenAiImages)
        prefs.edit().putString("image_settings",
            """{"services":[{"id":"${service.id}","name":"${service.name}","baseUrl":"${service.baseUrl}","protocol":"${service.protocol.wire}"}]}""",
        ).commit()
        compose.setContent { UltronProTheme { ImageModelScreen(store(), onBack = {}) } }
        compose.onNodeWithText("relay.example.com").assertExists()
        compose.onNodeWithTag("media-manual-${service.id}").performScrollTo().performTextInput("flux")
        compose.onNodeWithTag("media-manual-use-${service.id}").performClick()
        assertEquals("flux", ImageModelSettings.get(context).state.value.choice!!.model)
        compose.onNodeWithTag("media-model-flux").assertIsSelected()

        compose.onNodeWithText("Delete this picture service").performScrollTo().performClick()
        compose.onNodeWithTag("image-none").assertIsSelected()
        assertNull(ImageModelSettings.get(context).state.value.choice)
    }

    @Test fun klingHasItsOwnKeyPageAndItsFirstModelIsSelected() {
        compose.setContent { UltronProTheme { VideoModelScreen(store(), onBack = {}) } }
        compose.onNodeWithTag("video-none").assertIsSelected()
        compose.onNodeWithTag("unconnected-kling").performScrollTo().performClick()
        compose.onNodeWithTag("video-vendor-key").performTextInput("kling-key")
        compose.onNodeWithTag("video-vendor-save").performClick()

        val settings = VideoSettings.get(context)
        val choice = settings.state.value.choice!!
        assertEquals("kling-4.0", choice.model)
        assertEquals("kling", choice.backendId)
        assertEquals("kling-key", settings.serviceKey(choice.providerId))
        compose.onNodeWithTag("media-model-kling-4.0").assertIsSelected()
        compose.onNodeWithText("Test Generation").assertExists()
        compose.onNodeWithTag("unconnected-kling").assertDoesNotExist()
    }
}
