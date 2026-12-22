package com.wangzan101.ultronpro.settings.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.device.shell.BuiltinShellStatus
import com.wangzan101.ultronpro.settings.AccessibilityState
import com.wangzan101.ultronpro.settings.SystemStatus
import com.wangzan101.ultronpro.ui.components.FocusTargetHost
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.LocalFocusTarget
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.focusHighlightTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Set the search on the homepage: search by the title of the interface language (here is Simplified Chinese), click on the result to go to the corresponding page, and the entry that does not have the ability will not appear. */
@RunWith(AndroidJUnit4::class)
class SettingsSearchScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val opened = mutableListOf<SettingsDestination>()
    private var query by mutableStateOf("")

    private fun home(available: Set<SettingsRequirement> = emptySet()) {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                searchQuery = query, onSearchQuery = { query = it },
                searchAvailable = available, onOpenSearchResult = { opened += it },
            )
        }
    }

    @Test
    fun typingShowsLocalizedMatchesWithWhereTheyAre() {
        home(setOf(SettingsRequirement.Sandbox))
        compose.onNodeWithTag("settings-search-input").performTextInput("Calculate Environment")
        compose.onNodeWithTag("settings-search-sandbox").assertIsDisplayed()
        // Gather the groups on the front page during the search
        compose.onNodeWithText("Languages and Appearances").assertDoesNotExist()
        compose.onNodeWithTag("settings-search-sandbox").performClick()
        assertEquals(listOf<SettingsDestination>(SettingsDestination.Page(SettingsPage.Sandbox)), opened)
    }

    @Test
    fun entriesOutsideSettingsGoToTheirOwnPages() {
        home()
        compose.onNodeWithTag("settings-search-input").performTextInput("Time")
        compose.onNodeWithTag("settings-search-plans").performClick()
        assertEquals(listOf<SettingsDestination>(SettingsDestination.Plans), opened)
    }

    @Test
    fun hiddenCapabilitiesStayHidden() {
        home()
        compose.onNodeWithTag("settings-search-input").performTextInput("Developer")
        compose.onNodeWithTag("settings-search-developer").assertDoesNotExist()
        compose.onNodeWithTag("settings-search-empty").assertIsDisplayed()
    }

    @Test
    fun englishKeysDoNotMatchInAChineseUi() {
        home()
        compose.onNodeWithTag("settings-search-input").performTextInput("Scheduled")
        compose.onNodeWithTag("settings-search-empty").assertIsDisplayed()
        compose.onNodeWithText("No matching settings").assertIsDisplayed()
    }

    @Test
    fun clearAndBackReturnToTheHomePage() {
        home()
        compose.onNodeWithTag("settings-search-input").performTextInput("Announcements")
        compose.onNodeWithTag("settings-search-perm_notifications").assertIsDisplayed()
        compose.onNodeWithTag("settings-search-clear").performClick()
        compose.onNodeWithText("Languages and Appearances").assertExists()
        assertEquals("", query)

        compose.onNodeWithTag("settings-search-input").performTextInput("Announcements")
        compose.waitForIdle()
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        compose.onNodeWithText("Languages and Appearances").assertExists()
        assertEquals("", query)
    }

    @Test
    fun directDialogsInPageItemsAndAliasesOpenExpectedDestinations() {
        home()
        compose.onNodeWithTag("settings-search-input").performTextInput("Network agent")
        compose.onNodeWithTag("settings-search-proxy").performClick()
        assertEquals(listOf<SettingsDestination>(SettingsDestination.Proxy), opened)

        query = ""
        compose.waitForIdle()
        compose.onNodeWithTag("settings-search-input").performTextInput("Dark")
        compose.onNodeWithTag("settings-search-${SettingsFocusKey.APPEARANCE}").performClick()
        assertEquals(
            listOf(
                SettingsDestination.Proxy,
                SettingsDestination.Page(SettingsPage.Language, SettingsFocusKey.APPEARANCE),
            ),
            opened,
        )
    }

    @Test
    fun focusTargetScrollsOffscreenRowIntoViewAndConsumesRequest() {
        val host = FocusTargetHost()
        val scrollState = ScrollState(0)
        host.request("target_bottom")
        compose.setContent {
            CompositionLocalProvider(LocalFocusTarget provides host) {
                Box(Modifier.height(240.dp)) {
                    PageScaffold("Test", onBack = {}, scrollState = scrollState) {
                        GroupCard {
                            repeat(20) { i ->
                                ListRow(null, "Entry $i", first = i == 0)
                            }
                            ListRow(
                                null, "Destination Settings",
                                modifier = Modifier.testTag("focus-target-row").focusHighlightTarget("target_bottom"),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Target rows should automatically roll into view", scrollState.value > 0)
        compose.onNodeWithTag("focus-target-row").assertIsDisplayed()
        assertNull(host.current)
    }
}
