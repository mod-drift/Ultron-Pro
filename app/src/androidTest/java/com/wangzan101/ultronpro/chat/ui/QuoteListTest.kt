package com.wangzan101.ultronpro.chat.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** List of pending citations above the input box: one for each item (citation + comment box + delete), delete callback with subscript. */
@RunWith(AndroidJUnit4::class)
class QuoteListTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun rendersOneItemPerQuoteAndRemovesByIndex() {
        val removed = mutableListOf<Int>()
        val quotes = QuoteMessage.Quotes(
            QuoteMessage.From.UltronPro,
            listOf(
                QuoteMessage.AnnotatedQuote("First paragraph", "Note 1"),
                QuoteMessage.AnnotatedQuote("Second paragraph"),
            ),
        )
        compose.setContent {
            UltronProTheme {
                QuoteList(quotes, onRemove = { removed += it }, onNote = { _, _ -> })
            }
        }
        compose.onNodeWithTag("quote-list").assertExists()
        compose.onNodeWithTag("quote-item-0").assertExists()
        compose.onNodeWithTag("quote-item-1").assertExists()
        compose.onNodeWithTag("quote-note-0").assertExists()
        compose.onNodeWithTag("quote-note-1").assertExists()
        compose.onNodeWithTag("quote-remove-0").performClick()
        assertEquals(listOf(0), removed)
    }
}
