package com.wangzan101.ultronpro.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.R
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import com.wangzan101.ultronpro.settings.ui.models.edit

/** Verify real sidebar entry, page layout, system returns, and chat drafts on an expanded device. */
class SidebarDestinationsDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = listOf("onboarding" to "model_setup_done", "phone_setup" to "guide_seen", "app_language" to "language_prompted")
    private var saved = emptyList<Boolean?>()
    @get:Rule(order = 0) val setup = object : ExternalResource() {
        override fun before() {
            assumeTrue(context.resources.configuration.let { it.screenWidthDp >= 640 && it.screenHeightDp >= 480 })
            saved = preferences.map { (file, key) ->
                context.getSharedPreferences(file, Context.MODE_PRIVATE).let { if (it.contains(key)) it.getBoolean(key, false) else null }
            }
            preferences.forEach { (file, key) -> context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().putBoolean(key, true).commit() }
        }
        override fun after() {
            preferences.forEachIndexed { index, (file, key) ->
                context.getSharedPreferences(file, Context.MODE_PRIVATE).edit().apply {
                    saved[index]?.let { putBoolean(key, it) } ?: remove(key)
                }.commit()
            }
        }
    }
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    private fun open(label: Int) {
        compose.onNode((hasText(context.getString(label)) or hasContentDescription(context.getString(label))) and hasAnyAncestor(hasTestTag("drawer"))).performClick()
        compose.onNodeWithTag("permanent-navigation").assertIsDisplayed()
        val navigation = compose.onNodeWithTag("permanent-navigation").fetchSemanticsNode().boundsInRoot
        val detail = compose.onNodeWithTag("navigation-detail").fetchSemanticsNode().boundsInRoot
        assertTrue("detail must stay beside the sidebar", detail.left >= navigation.right && detail.width > 0)
    }

    @Test fun sidebarPagesStayBesideNavigationAndBackRestoresChatDraft() {
        compose.runOnUiThread { (context.applicationContext as UltronProApp).chat.newConversation() }
        compose.onNodeWithTag("composer-field").performTextReplacement("Keep this folding screen draft")
        open(R.string.drawer_browser)
        compose.onNodeWithTag("browser-search").assertIsDisplayed()
        // Rotate to narrow window and show only the functional pages, restore the sidebar when you return to the wide window and remain in the browser.
        compose.runOnUiThread { compose.activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("permanent-navigation")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("browser-search").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("permanent-navigation")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("browser-search").assertIsDisplayed()
        // The appearance of the front frame does not mean that the new Activity has been restored; the real return key is sent after the system returns to return to resume.
        compose.waitUntil(10_000) { compose.activity.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.onNodeWithTag("composer-field").assertTextEquals("Keep this folding screen draft")
        compose.onNodeWithTag("permanent-navigation").assertIsDisplayed()
        // New conversations at the functional page point must also return to the right to chat, rather than simply changing the hidden ViewModel.
        open(R.string.drawer_browser)
        open(R.string.chat_new)
        compose.onNodeWithTag("composer-field").assertIsDisplayed()
    }
}
