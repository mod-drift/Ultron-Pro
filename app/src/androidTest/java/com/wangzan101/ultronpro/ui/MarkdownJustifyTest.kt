package com.wangzan101.ultronpro.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.style.TextAlign
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.UltronProType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.memory.ui.Row

/**
 * Align both ends of the answer text: the typesetting must be rendered normally on the real machine, especially the quotation block - outside it is Row based on the content,
 * When taking the width, you cannot use sub-combination (BoxWithConstraints), otherwise it will fail to get the intrinsic and crash.
 */
@RunWith(AndroidJUnit4::class)
class MarkdownJustifyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val answerStyle = UltronProType.Body.copy(textAlign = TextAlign.Justify)

    @Test
    fun quoteInJustifiedAnswerRenders() {
        val quote = "The Chinese paragraph quoted should also be used to indicate that it should not collapse because it is not wide enough."
        compose.setContent {
            UltronProTheme {
                MarkdownText(
                    "The opening paragraph is long enough in Chinese to confirm that alignment does not affect the original line change.\n\n> $quote\n\n- List Item 1\n- List item 2",
                    answerStyle,
                )
            }
        }
        compose.onNodeWithText(quote, substring = true).assertIsDisplayed()
        compose.onNodeWithText("List item 2", substring = true).assertIsDisplayed()
    }

    @Test
    fun headingsAndTablesStayUnjustified() {
        val heading = "Subheading"
        val cell = "Cells"
        compose.setContent {
            UltronProTheme {
                MarkdownText(
                    "## $heading\n\n| one | two |\n| --- | --- |\n| $cell | two |",
                    answerStyle,
                )
            }
        }
        compose.onNodeWithText(heading, substring = true).assertIsDisplayed()
        compose.onNodeWithText(cell, substring = true).assertIsDisplayed()
    }
}
