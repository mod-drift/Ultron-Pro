package com.wangzan101.ultronpro.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The value at the end of the line is wide: when the title is short, the value is wide enough (the word "0.1.62" next to "ULTRON-PRO" is not lost);
 * When the title and value are both long and cannot fit in one line, the value will be returned to the upper limit of the ratio, and the title will take the rest.
 */
@RunWith(AndroidJUnit4::class)
class RowTrailingWidthTest {
    @get:Rule val compose = createComposeRule()

    private val value = "0.1.62 updateable"

    private fun row(title: String) {
        compose.setContent {
            UltronProTheme {
                Column(Modifier.width(360.dp)) {
                    ListRow(null, title, modifier = Modifier.testTag("row")) {
                        RowValue(value, modifier = Modifier.testTag("value"))
                        RowChevron()
                    }
                    // Same word is measured at a single time: the value in the line should be as wide as it is when it is fit
                    Text(value, Modifier.testTag("ruler"), style = UltronProType.Value, maxLines = 1)
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.right - it.left).value }

    @Test
    fun shortTitleLeavesTheValueAllTheRoomItNeeds() {
        row("About ULTRON-PRO")
        assertEquals("$value should be a word for nothing", width("ruler"), width("value"), 1f)
    }

    @Test
    fun longTitleAndLongValueEachGiveWay() {
        val title = "It's a long set item heading, long enough to leave it on a line"
        row(title)
        val rowWidth = width("row")
        val titleWidth = compose.onNodeWithText(title).getUnclippedBoundsInRoot().let { (it.right - it.left).value }
        val valueWidth = width("value")
        assertTrue("Value should not be above half line: $valueWidth / $rowWidth", valueWidth <= rowWidth * 0.52f)
        assertTrue("The title should not be squeezed away: $titleWidth / $rowWidth", titleWidth >= rowWidth * 0.4f)
    }
}
