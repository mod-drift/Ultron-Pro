package com.wangzan101.ultronpro.chat.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.ModelChoice
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Enter the small label of the model and the change of the model panel next to the + in the box. */
@RunWith(AndroidJUnit4::class)
class MainModelChipTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val model = ModelChoice.Model("cfg-1")
    private val group = ModelChoice.Group("group-1")

    @Test fun chipOnlyShowsWhenThisChatHasItsOwnModel() {
        val ui = mutableStateOf(MainModelUi(available = true, label = "DeepSeek V3"))
        var clicked = 0
        var reset = 0
        compose.setContent { UltronProTheme { Row { MainModelChip(ui.value, onClick = { clicked++ }, onReset = { reset++ }) } } }
        compose.onNodeWithTag("main-model-chip").assertDoesNotExist()
        compose.runOnIdle { ui.value = MainModelUi(available = true, override = model, label = "Claude") }
        compose.onNodeWithText("Claude").assertIsDisplayed().performClick()
        compose.onNodeWithTag("main-model-chip-reset").performClick()
        compose.runOnIdle {
            assertEquals(1, clicked)
            assertEquals(1, reset)
        }
    }

    @Test fun sheetPicksDefaultAndCloses() {
        var picked: ModelChoice? = model
        var closed = false
        compose.setContent {
            UltronProTheme {
                MainModelSheet(MainModelUi(available = true, override = model, label = "DeepSeek V3", globalLabel = "DeepSeek V3"),
                    onPick = { picked = it }, onMore = {}, onDismiss = { closed = true })
            }
        }
        compose.onNodeWithText("Default").performClick()
        compose.runOnIdle {
            assertNull(picked)
            assertTrue(closed)
        }
    }

    @Test fun sheetPicksAGroup() {
        var picked: ModelChoice? = null
        compose.setContent {
            UltronProTheme {
                MainModelSheet(MainModelUi(available = true,
                    options = listOf(MainModelOption(group, "Main thrust", group = true, memberCount = 2))),
                    onPick = { picked = it }, onMore = {}, onDismiss = {})
            }
        }
        compose.onNodeWithText("Main thrust").performClick()
        compose.runOnIdle { assertEquals(group, picked) }
    }
}
