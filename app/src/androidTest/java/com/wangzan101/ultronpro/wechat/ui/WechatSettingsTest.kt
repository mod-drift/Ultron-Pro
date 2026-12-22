package com.wangzan101.ultronpro.wechat.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.cap.wechat.WechatAccount
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.wechat.WechatRuntime
import com.wangzan101.ultronpro.wechat.WechatStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID
import com.wangzan101.ultronpro.ui.clickInDialog

class WechatSettingsTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "wechat-settings-ui-${UUID.randomUUID()}")
    private val cipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(data: ByteArray): ByteArray = data
    }
    private val store = WechatStore(dir, cipher)
    private val account = WechatAccount("test-token", "https://example.test", "bot", "owner")
    private var runtime: WechatRuntime? = null

    @After fun cleanup() {
        runtime?.stop()
        dir.deleteRecursively()
    }

    private fun page() {
        val value = WechatRuntime(context, store).also { runtime = it }
        compose.setContent { UltronProTheme(dark = false, reduceMotion = true) {
            WechatSettingsScreen(value, {})
        } }
    }

    @Test fun pageHasNoPerChannelUnlockSwitch() {
        store.saveAccount(account)
        page()
        // The lock unlocks only in a single line for mobile phone operations, and the micro-mail page is no longer a separate switch
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("wechat-allow-unlock").assertDoesNotExist()
    }

    @Test fun capabilitiesAndPrivacyNoteStayBehindDetails() {
        store.saveAccount(account)
        page()
        val footer = com.wangzan101.ultronpro.i18n.tr(com.wangzan101.ultronpro.R.string.wechat_footer)
        compose.onNodeWithText(footer, substring = true).assertDoesNotExist()
        compose.onNodeWithText("Details").performScrollTo().performClick()
        compose.onNodeWithText(footer, substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun unbindingRemovesTheConnectionControls() {
        store.saveAccount(account)
        page()
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Untie").performScrollTo().performClick()
        compose.clickInDialog("Untie")
        compose.waitUntil(5_000) { store.account() == null }
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).assertDoesNotExist()
        assertNull(WechatStore(dir, cipher).account())
    }

    @Test fun failedSaveShowsAnErrorAndKeepsTheSavedState() {
        store.saveAccount(account)
        val before = store.enabled()
        page()
        // The simulation status file failed to write and the check page did not show the unsaved switch status.
        assertTrue(File(dir, "state.json.tmp").mkdir())
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Settings could not be saved, please try again.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Settings could not be saved, please try again.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("wechat-enabled", useUnmergedTree = true).performScrollTo().assertIsEnabled()
        assertEquals(before, store.enabled())
        assertEquals(before, WechatStore(dir, cipher).enabled())
    }
}
