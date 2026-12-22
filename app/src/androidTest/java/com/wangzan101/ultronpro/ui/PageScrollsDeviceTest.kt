package com.wangzan101.ultronpro.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.components.GroupCard
import com.wangzan101.ultronpro.ui.components.ListRow
import com.wangzan101.ultronpro.ui.components.PageScaffold
import com.wangzan101.ultronpro.ui.components.PageScrolls
import com.wangzan101.ultronpro.ui.components.PlainListTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The page displayed when the page is cut at one place returns from the sub-page and stops at the original position: it has the same structure as the setting page. The side of the page cut holds [PageScrolls], and each page takes its own from it.
 * Each line on the list page has a description: In the simple list, the description is received as a footnote under the card. It comes out one frame later. The first frame of the page is too short, and the position with it will be truncated when it stops near the bottom.
 */
@RunWith(AndroidJUnit4::class)
class PageScrollsDeviceTest {
    @get:Rule val compose = createComposeRule()

    private enum class Page { List, Child }

    private var page by mutableStateOf(Page.List)

    @Before fun startOnTheList() {
        page = Page.List
    }

    private fun show(scrolls: @Composable () -> PageScrolls) {
        compose.setContent { Screens(scrolls()) }
    }

    @Composable private fun Screens(scrolls: PageScrolls) {
        PlainListTheme {
            when (page) {
                Page.List -> PageScaffold("List", onBack = {}, scrollState = scrolls.of(Page.List)) {
                    GroupCard {
                        repeat(ROWS) { i ->
                            key(i) { ListRow(null, "Line $i", note = "Description of line $i", onClick = { page = Page.Child }) }
                        }
                    }
                    Text("List end", Modifier.testTag("end"))
                }
                Page.Child -> PageScaffold("Subpage", onBack = { page = Page.List }) {
                    TextButton(onClick = { page = Page.List }) { Text("Return List") }
                }
            }
        }
    }

    /** The screen ordinate of this row. The coordinate of the line that scrolls out of the screen is 0 after being cropped, so first make sure it is really on the screen, so as not to leave 0 empty on both sides. */
    private fun topOf(row: String): Float =
        compose.awaitOne(row).fetchSemanticsNode().boundsInRoot.top.also { assertTrue("$row, on the screen", it > 0f) }

    private fun roundTrip(row: String) {
        val before = topOf(row)
        compose.awaitOne(row).performClick()
        compose.awaitOne("Return List").assertIsDisplayed()
        compose.awaitOne("Return List").performClick()
        compose.waitForIdle()
        assertEquals(before, topOf(row), 1f)
    }

    // Stop at the bottom: The footer of the returned first frame card has not yet come out, and the position it is carrying is truncated by the small upper limit. You have to wait for the upper limit to grow back before putting it back.
    @Test fun aPageScrolledToTheBottomComesBackWhereItWas() {
        show { PageScrolls() }
        compose.onNodeWithTag("end").performScrollTo()
        compose.waitForIdle()
        roundTrip("Line ${ROWS - 1}")
    }

    @Test fun aPageScrolledToTheMiddleComesBackWhereItWas() {
        show { PageScrolls() }
        compose.awaitOne("Line ${ROWS / 2}").performScrollTo()
        compose.waitForIdle()
        roundTrip("Line ${ROWS / 2}")
    }

    // Change interface language, re-create the page after the process is retrieved: the position is stored through PageScrolls.Saver, re-established and re-established. The initial frame of reconstruction is also cut short at the bottom
    @Test fun positionsComeBackAfterThePageIsRebuilt() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Screens(rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }) }
        compose.onNodeWithTag("end").performScrollTo()
        compose.waitForIdle()
        val row = "Line ${ROWS - 1}"
        val before = topOf(row)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals(before, topOf(row), 1f)
    }

    private companion object {
        /** Long enough, it will take several screens to scroll on the vertical screen of the mobile phone. */
        const val ROWS = 30
    }
}
