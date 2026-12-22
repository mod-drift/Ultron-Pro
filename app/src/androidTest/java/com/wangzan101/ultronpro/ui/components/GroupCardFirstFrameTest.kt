package com.wangzan101.ultronpro.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.theme.UltronProIcons
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Simple list of grouped cards: The results of the entire card are determined by the things (icons, descriptions) handed in by each row in the same group. The first frame is the final look.
 * The clock does not run automatically, and the assertion sees the layout of the first frame: the reorganization triggered after each row is handed in has not yet run.
 */
@RunWith(AndroidJUnit4::class)
class GroupCardFirstFrameTest {
    @get:Rule val compose = createComposeRule()

    private fun firstFrame(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { UltronProTheme { PlainListTheme { Column { content() } } } }
    }

    /** How far the title is from the left side of the card: 60dp with icon, 16dp without. */
    private fun textStart(card: String, title: String): Dp {
        val cardLeft = compose.onNodeWithTag(card).getUnclippedBoundsInRoot().left
        val titleLeft = compose.onNodeWithText(title).getUnclippedBoundsInRoot().left
        return titleLeft - cardLeft
    }

    @Test
    fun iconsTheRuleDropsAreNeverLaidOutOnFirstFrame() {
        firstFrame {
            // Some lines have icons, others don't
            GroupCard(Modifier.testTag("mixed")) {
                ListRow(UltronProIcons.Info, "mixed-a", first = true)
                ListRow(null, "mixed-b")
            }
            // Three times the same icon appears
            GroupCard(Modifier.testTag("repeated")) {
                ListRow(UltronProIcons.Info, "rep-a", first = true)
                ListRow(UltronProIcons.Info, "rep-b")
                ListRow(UltronProIcons.Info, "rep-c")
            }
        }
        listOf("mixed" to "mixed-a", "mixed" to "mixed-b", "repeated" to "rep-a", "repeated" to "rep-c").forEach { (card, title) ->
            assertEquals("$title should not leave an icon slot on the first frame", 16f, textStart(card, title).value, 1f)
        }
    }

    @Test
    fun iconsThatHelpAreShownOnFirstFrame() {
        firstFrame {
            GroupCard(Modifier.testTag("distinct")) {
                ListRow(UltronProIcons.Info, "dist-a", first = true)
                ListRow(UltronProIcons.Check, "dist-b")
                ListRow(UltronProIcons.Info, "dist-c")
            }
        }
        listOf("dist-a", "dist-b", "dist-c").forEach { title ->
            assertEquals("$title should have an icon", 60f, textStart("distinct", title).value, 1f)
        }
    }

    @Test
    fun rowNotesBecomeTheCardFootnoteOnFirstFrame() {
        firstFrame {
            GroupCard {
                ListRow(null, "row", first = true, note = "row-note")
            }
            GroupCard {
                RadioRow("one", selected = false, onClick = {}, first = true, note = "one-note")
                RadioRow("two", selected = true, onClick = {}, note = "two-note")
            }
        }
        compose.onNodeWithText("row-note").assertIsDisplayed()
        compose.onNodeWithText("two-note").assertIsDisplayed()
        compose.onNodeWithText("one-note").assertDoesNotExist()
    }
}
