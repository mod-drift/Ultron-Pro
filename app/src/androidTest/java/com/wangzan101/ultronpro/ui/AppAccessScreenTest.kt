package com.wangzan101.ultronpro.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.cap.phone.a11y.launchableApps
import com.wangzan101.ultronpro.settings.AppAccessStore
import com.wangzan101.ultronpro.settings.ui.AppAccessScreen
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppAccessScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun tempStore(corrupt: Boolean = false): AppAccessStore {
        val file = File(temp.root, "access.json")
        if (corrupt) file.writeText("{bad")
        return AppAccessStore(file)
    }

    /** Only description, search and list: refresh, recommended disabled, all allowed are gone. */
    @Test fun pageHasOnlySearchAndList() {
        compose.setContent { UltronProTheme { AppAccessScreen(onBack = {}, store = tempStore()) } }
        compose.onNodeWithText("Apply Access").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-search").assertIsDisplayed()
        for (gone in listOf("Refresh Application List", "Recommended Disable", "Allow All")) compose.onAllNodesWithText(gone).assertCountEquals(0)
    }

    @Test fun searchZeroMatchesShowsEmptyStateAndClears() {
        val store = tempStore()
        compose.setContent { UltronProTheme { AppAccessScreen(onBack = {}, store = store) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("appaccess-loading").fetchSemanticsNodes().isEmpty() }

        compose.onNodeWithTag("appaccess-search").performScrollTo().performTextInput("__no_match_xyz__")
        compose.onNodeWithTag("appaccess-empty-search").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("No matching application").assertIsDisplayed()

        compose.onNodeWithTag("appaccess-empty-clear-search").performScrollTo().performClick()
        compose.onNodeWithTag("appaccess-empty-search").assertDoesNotExist()
    }

    @Test fun unavailableStoreResetsImmediately() {
        val store = tempStore(corrupt = true)
        assertFalse(store.current().available)
        compose.setContent { UltronProTheme { AppAccessScreen(onBack = {}, store = store) } }

        compose.onNodeWithTag("appaccess-unavailable").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-reset").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(store.current().available)
    }

    /** Disabled App group to the top "disabled" group; dot-to-line switching, and the group disappears when it comes back. */
    @Test fun blockedAppsSitOnTopAndRowTogglesBack() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as UltronProApp
        val (pkg, _) = launchableApps(app.packageManager, app.packageName).firstOrNull() ?: return
        val store = tempStore()
        store.setBlocked(pkg, true)
        compose.setContent { UltronProTheme { AppAccessScreen(onBack = {}, store = store) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("appaccess-loading").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Disabled. 1").assertIsDisplayed()
        compose.onNodeWithTag("appaccess-row-$pkg").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(pkg in store.current().blocked)
        compose.onAllNodesWithText("Disabled. 1").assertCountEquals(0)
    }
}
