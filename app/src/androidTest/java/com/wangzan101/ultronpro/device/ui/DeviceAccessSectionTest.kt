package com.wangzan101.ultronpro.device.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.AesGcmKeyCipher
import com.wangzan101.ultronpro.settings.DeviceAccessSettings
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File
import javax.crypto.KeyGenerator
import com.wangzan101.ultronpro.settings.ui.models.use

class DeviceAccessSectionTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "device-access-ui-test")
    @After fun cleanup() { dir.deleteRecursively() }

    @Test fun credentialEditorRequiresConfirmationAndNeverShowsSavedValue() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val settings = DeviceAccessSettings(dir, AesGcmKeyCipher { key })
        compose.setContent { UltronProTheme(dark = false, reduceMotion = true) {
            PageScaffold("Cellular Operations", {}) { DeviceAccessSection(settings) }
        } }
        // Default open: the line at point is the lock-down password
        compose.onNodeWithText("Lightscreen and clear locks").performClick()
        // The proof to edit (#937) in the window: save buttons at the bottom of the window, not in the rolling area
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag("device-access-credential").performScrollTo().performTextInput("123456")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithTag("device-access-repeat").performScrollTo().performTextInput("123456")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        compose.waitUntil(5_000) { settings.credentialConfigured }
        compose.onNodeWithText("Saved PIN. Click to replace this").performScrollTo().assertIsDisplayed()
        settings.credential()!!.use { assertEquals("123456", String(it.value)) }
        compose.onNodeWithText("123456").assertDoesNotExist()
    }
}
