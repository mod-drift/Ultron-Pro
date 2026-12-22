package com.wangzan101.ultronpro.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.browser.PageAskMode
import com.wangzan101.ultronpro.browser.UserBrowser
import com.wangzan101.ultronpro.capsule.CapsuleModel
import com.wangzan101.ultronpro.capsule.CapsuleRun
import com.wangzan101.ultronpro.capsule.ChatThread
import com.wangzan101.ultronpro.capsule.ThreadItem
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.task.TaskGate
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.browser.ui.PageAskBar
import com.wangzan101.ultronpro.browser.ui.PageAskCopy
import com.wangzan101.ultronpro.browser.ui.PageAskOverlay
import com.wangzan101.ultronpro.browser.ui.PageChat
import com.wangzan101.ultronpro.chat.ui.ConversationRowContent
import com.wangzan101.ultronpro.chat.ui.DrawerConversation

/**
 * The type of piece "Question ULTRON-PRO" on the browser page: the usual input strips, → the half-screen panel in the working room (light edge, step, stop) → you get a little card after you do it on the page, and then you get a little card, and you get a little card, and you get a little card, and you get a little card, and you get a little card, and you get a little card, and you get a little card, and you get a little card, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it, and you get a little bit of it and you get a little bit of it and you get a little bit of it and you get a little bit of it and you and you can do it and you and you really really really really really really really really really really really really really, you can really really really really really really like, you can
 * Top of the "Go on"; ULTRON-PRO opens the panel when asking you. Do not run the task, give it to the state.
 */
@RunWith(AndroidJUnit4::class)
class PageAskTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var chat: PageChat
    private val model = CapsuleModel()

    private fun card(state: TaskState) = model.cardRunOf(CapsuleRun("run-1", "conv-1", state, goal = "Pick the best one to judge", onScreen = true))
    private val thread = ChatThread(listOf(ThreadItem.User("u0", "Pick the best one to judge"), ThreadItem.Answer("a0", "Okay, let me look at this page.")))

    private fun start() {
        compose.setContent {
            UltronProTheme {
                val scope = rememberCoroutineScope()
                chat = remember { PageChat(ctx, UserBrowser.of(ctx), scope) }
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { PageAskOverlay(chat, site = "shop.example.com", pageTitle = "Noise-mitigator search results") }
                    if (chat.mode == PageAskMode.Bar) PageAskBar(chat)
                }
            }
        }
    }

    @Test
    fun barThenPanelThenPausedCard() {
        start()
        compose.onNodeWithTag("page-ask-bar").assertIsDisplayed()
        compose.onNodeWithText(PageAskCopy.HINT).assertIsDisplayed()

        // User asked: Panel open, ULTRON-PRO working, light around, input to the right is stop button
        compose.runOnIdle {
            chat.show("conv-1", card(TaskState.Running(2, "", reason = "I'm ordering \"Access to the Shopping Car.\"")), thread)
            chat.open = true
        }
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithTag("page-glow").assertExists()
        compose.onNodeWithText(PageAskCopy.FROM_PAGE, substring = true).assertIsDisplayed()
        compose.onNodeWithTag("page-panel-open-chat").assertIsDisplayed()
        compose.onNodeWithText("Okay, let me look at this page.").assertIsDisplayed()
        compose.onNodeWithTag("capsule-stop").assertIsDisplayed()

        // You do it on the page: you harvest a little card, top one, go on, no more light
        compose.runOnIdle { chat.show("conv-1", card(TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE))), thread) }
        compose.onNodeWithTag("page-card").assertIsDisplayed()
        compose.onNodeWithTag("page-paused-banner").assertIsDisplayed()
        compose.onNodeWithTag("page-card-resume").assertIsDisplayed()
        compose.onNodeWithTag("page-glow").assertDoesNotExist()
        compose.onNodeWithTag("page-panel").assertDoesNotExist()
        compose.runOnIdle { assertEquals(PageAskMode.Card, chat.mode) }

        // Cards Expand Back Panel
        compose.onNodeWithTag("page-card").performClick()
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithTag("page-panel-collapse").performClick()
        compose.onNodeWithTag("page-card").assertIsDisplayed()
    }

    @Test
    fun questionOpensThePanelAndEndedRunReturnsToTheBar() {
        start()
        compose.runOnIdle { chat.show("conv-1", card(TaskState.Running(1, "")), thread) }
        compose.onNodeWithTag("page-card").assertIsDisplayed()
        compose.runOnIdle { chat.show("conv-1", card(TaskState.WaitingInput("Which color?", listOf("It's midnight black", "Cloudy"))), thread) }
        compose.onNodeWithTag("page-panel").assertIsDisplayed()
        compose.onNodeWithText("It's midnight black").assertIsDisplayed()
        // It's over. Put it away. Go back to the input strip
        compose.runOnIdle {
            chat.show("conv-1", card(TaskState.Succeeded("I'm done")), thread)
            chat.open = false
        }
        compose.onNodeWithTag("page-ask-bar").assertIsDisplayed()
    }

    /** The sidebar starts with a page dialogue: the small label "Webpage" at the end of the title, followed by a web page; no other dialogue. */
    @Test
    fun drawerRowShowsTheWebTagAndSite() {
        compose.setContent {
            UltronProTheme {
                Column {
                    ConversationRowContent(DrawerConversation("a", "Pick a noise-mitting earphone", "", false, false, true, site = "shop.example.com"))
                    ConversationRowContent(DrawerConversation("b", "The alarm clock in the morning", "", false, false, true))
                }
            }
        }
        compose.onNodeWithTag("conversation-web").assertIsDisplayed()
        compose.onNodeWithText(PageAskCopy.WEB).assertIsDisplayed()
        compose.onNodeWithText("shop.example.com").assertIsDisplayed()
        compose.onNodeWithText("The alarm clock in the morning").assertIsDisplayed()
        compose.onAllNodesWithTag("conversation-web").assertCountEquals(1)
    }
}
