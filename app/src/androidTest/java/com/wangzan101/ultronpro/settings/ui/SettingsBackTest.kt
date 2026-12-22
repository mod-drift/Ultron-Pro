package com.wangzan101.ultronpro.settings.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.KeyCipher
import com.wangzan101.ultronpro.settings.ProviderStore
import com.wangzan101.ultronpro.settings.SystemStatus
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Return to the settings subpage: return to the level you entered, instead of jumping directly back to the settings home page. */
@RunWith(AndroidJUnit4::class)
class SettingsBackTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    private val status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    /** [openPage] opens a subpage directly open from elsewhere, such as the "common task" of the sidebar. */
    private fun settings(openPage: SettingsPage? = null) {
        val store = ProviderStore(tmp.root, TrivialCipher())
        compose.setContent {
            SettingsScreen(store, status, androidRelease = "14", onFix = {}, onBack = {}, onOpenModels = {}, openPage = openPage)
        }
    }

    /** Click a row: The group title with the same name has no click action, skip it. */
    private fun open(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun pluginBackReturnsToAdvanced() {
        settings()
        open("Advanced")
        open("Plugin")
        compose.onNodeWithText("Install Plugins").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("Install Plugins").assertDoesNotExist()
        compose.onNodeWithText("Advanced").assertIsDisplayed()
    }

    @Test
    fun screenOffSettingsLiveInPhoneOpsOnly() {
        // When off and locking (automatic unlocking, battery, precise alarm clock) in mobile phone operation
        settings(openPage = SettingsPage.PhoneOps)
        compose.onNodeWithText("When off and lock").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Lightscreen and clear locks").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Battery usage").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Accurate alarm clock").performScrollTo().assertIsDisplayed()
    }


    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
