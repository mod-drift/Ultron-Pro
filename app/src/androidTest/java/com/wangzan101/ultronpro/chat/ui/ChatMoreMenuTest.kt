package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatMoreMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun exportEntryOpensExportWhenTheConversationHasMessages() {
        var exports = 0
        compose.setContent {
            UltronProTheme { ChatMoreMenu(null, {}, {}, {}, onExport = { exports++ }, bare = true) }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onNodeWithTag("chat-menu-export").performClick()
        compose.waitForIdle()
        assertEquals(1, exports)
    }

    @Test fun noExportEntryForAnEmptyConversation() {
        compose.setContent {
            UltronProTheme { ChatMoreMenu(null, {}, {}, {}, onExport = null, bare = true) }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onNodeWithTag("chat-menu-call-settings").assertExists()
        compose.onAllNodesWithTag("chat-menu-export").assertCountEquals(0)
    }

    @Test fun autoReadEntryTogglesWhenShownAndHidesWhenDisabled() {
        var toggles = 0
        compose.setContent {
            UltronProTheme {
                ChatMoreMenu(
                    null, {}, {}, {}, bare = true,
                    showAutoRead = true,
                    autoRead = true,
                    onAutoRead = { toggles++ },
                )
            }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onNodeWithTag("chat-menu-auto-read").performClick()
        compose.waitForIdle()
        assertEquals(1, toggles)
    }

    @Test fun autoReadEntryHiddenWhenShowAutoReadIsFalse() {
        compose.setContent {
            UltronProTheme {
                ChatMoreMenu(null, {}, {}, {}, bare = true, showAutoRead = false, onAutoRead = {})
            }
        }
        compose.onNodeWithTag("chat-more").performClick()
        compose.onAllNodesWithTag("chat-menu-auto-read").assertCountEquals(0)
    }

    @Test fun messageMenuReadEntryInvokesOnRead() {
        var reads = 0
        val target = MessageTarget("a0", QuoteMessage.From.UltronPro, "Hello world", Rect(0f, 0f, 200f, 80f)) {}
        compose.setContent {
            UltronProTheme {
                MessageMenu(
                    target = target,
                    progress = { 1f },
                    onCopy = {},
                    onQuote = {},
                    onSelect = {},
                    onDismiss = {},
                    onRead = { reads++ },
                )
            }
        }
        compose.onNodeWithTag("message-menu-read").performClick()
        compose.waitForIdle()
        assertEquals(1, reads)
    }
}

