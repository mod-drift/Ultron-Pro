package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.task.QueuedFollowUp
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatFollowUpTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // When you leave the front desk, you can pass the extra on to the front desk
    @Test fun trayShowsMessagesWithoutAGuideArrow() {
        compose.setContent {
            UltronProTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next"), QueuedFollowUp("b", "c", "Next")),
                    active = true, onEdit = {}, onCancel = {}, onStartNow = {},
                )
            }
        }
        compose.onNodeWithText("Next").assertIsDisplayed()
        compose.onNodeWithText("Next").assertIsDisplayed()
        compose.onNodeWithTag("follow-up-tray").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithTag("follow-up-steer").fetchSemanticsNodes().size)
    }

    @Test fun longPressingAMessageOpensItsActions() {
        val actions = mutableListOf<String>()
        compose.setContent {
            UltronProTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next")), active = true,
                    onEdit = {}, onCancel = {}, onStartNow = {}, onActions = { actions += "actions:${it.id}" },
                )
            }
        }
        compose.onNodeWithTag("follow-up-bubble").performTouchInput { longClick() }
        compose.runOnIdle { assertEquals(listOf("actions:a"), actions) }
    }

    @Test fun idleTrayStartsTheFirstQueuedTask() {
        val actions = mutableListOf<String>()
        compose.setContent {
            UltronProTheme {
                FollowUpTray(
                    listOf(QueuedFollowUp("a", "c", "Next"), QueuedFollowUp("b", "c", "Next")),
                    active = false, onEdit = {}, onCancel = {}, onStartNow = { actions += "start" },
                )
            }
        }
        compose.onNodeWithText("Lined up. 2", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Now").performClick()
        compose.runOnIdle { assertEquals(listOf("start"), actions) }
    }
}
