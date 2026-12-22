package com.wangzan101.ultronpro.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.cap.phone.OperatingPace
import com.wangzan101.ultronpro.settings.FeatureFlags
import com.wangzan101.ultronpro.settings.ui.AppPaceScreen
import com.wangzan101.ultronpro.ui.components.PlainListTheme
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AppPaceScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val createdPrefs = mutableListOf<String>()
    private val globalPicked = mutableListOf<OperatingPace>()

    private fun testFlags(initial: Map<String, OperatingPace> = emptyMap()): FeatureFlags {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "app_pace_ui_test_${UUID.randomUUID()}"
        createdPrefs.add(name)
        return FeatureFlags(context.getSharedPreferences(name, Context.MODE_PRIVATE)).also {
            it.setAppPaceOverrides(initial)
        }
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        createdPrefs.forEach { context.deleteSharedPreferences(it) }
        createdPrefs.clear()
    }

    private fun show(flags: FeatureFlags, loadApps: suspend () -> List<Pair<String, String>>) {
        compose.setContent {
            UltronProTheme { PlainListTheme { AppPaceScreen(OperatingPace.FAST, onGlobal = { globalPicked += it }, flags, onBack = {}, loadApps = loadApps) } }
        }
    }

    /** The top of the page is the global three files of all apps, and the new value is called back when clicked; the following is the settings by application. */
    @Test
    fun globalPaceIsOneChoiceOfThreeOnTop() {
        show(testFlags()) { emptyList() }
        compose.onNodeWithText("All App").assertIsDisplayed()
        compose.onNodeWithTag("pace-global-human").performClick()
        compose.onNodeWithTag("pace-global-fast").performClick()
        assertEquals(listOf(OperatingPace.HUMAN, OperatingPace.FAST), globalPicked)
    }

    /** Read "Reading" before reading; read all App on the back phone, not all (in the form). */
    @Test
    fun listsInstalledAppsOnly() {
        val flags = testFlags(mapOf("com.example.alpha" to OperatingPace.HUMAN, "com.example.gone" to OperatingPace.HUMAN))
        val gate = CompletableDeferred<List<Pair<String, String>>>()
        show(flags) { gate.await() }
        compose.onNodeWithTag("app-pace-loading").assertIsDisplayed()

        gate.complete(listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp"))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Separate settings. 1").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
        compose.onNodeWithText("Other App. Follow Global (Quick)").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.gone").assertDoesNotExist()
    }

    /** One in one line and four: you save the slot; you remove the "follow the whole world" from the table. */
    @Test
    fun pickingAPaceSavesAndFollowGlobalRemoves() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.alpha").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-human").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides() == mapOf("com.example.alpha" to OperatingPace.HUMAN) }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-global").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides().isEmpty() }
    }

    /** Search filter by name. */
    @Test
    fun searchFiltersByName() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("app-pace-search").performTextInput("Alpha")
        compose.waitForIdle()
        compose.onNodeWithTag("app-pace-row-com.example.zeta").assertDoesNotExist()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
    }
}
