package com.wangzan101.ultronpro.chat.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Light-colored quotation block above the bubble: a single line without annotation remains the same, and multiple lines with annotation are rendered one by one. */
@RunWith(AndroidJUnit4::class)
class SentQuoteTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun singleUnannotatedQuoteShowsItsText() {
        compose.setContent {
            UltronProTheme {
                SentQuote(QuoteMessage.Quotes(QuoteMessage.From.UltronPro, listOf(QuoteMessage.AnnotatedQuote("Shanghai is clear today"))), 240.dp)
            }
        }
        compose.onNodeWithTag("sent-quote").assertExists()
        compose.onNodeWithText("Shanghai is clear today").assertExists()
    }

    @Test fun multipleQuotesWithNotesRenderEachBlock() {
        compose.setContent {
            UltronProTheme {
                SentQuote(
                    QuoteMessage.Quotes(
                        QuoteMessage.From.UltronPro,
                        listOf(QuoteMessage.AnnotatedQuote("First paragraph", "Note 1"), QuoteMessage.AnnotatedQuote("Second paragraph")),
                    ),
                    240.dp,
                )
            }
        }
        compose.onNodeWithTag("sent-quote").assertExists()
        compose.onNodeWithText("First paragraph").assertExists()
        compose.onNodeWithText("Note 1").assertExists()
        compose.onNodeWithText("Second paragraph").assertExists()
    }
}
