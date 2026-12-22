package com.wangzan101.ultronpro.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.ui.components.UltronProNoticeDialog
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UltronProDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    @Test
    fun noticeRendersMarkdownAndKeepsDismissAction() {
        var dismissed by mutableStateOf(false)
        compose.setContent {
            UltronProTheme {
                if (!dismissed) UltronProNoticeDialog("** sorting **\n\n - 1st \n - 2nd", onDismiss = { dismissed = true })
            }
        }
        compose.onNodeWithText("Completed").assertIsDisplayed()
        compose.onNodeWithText("First").assertIsDisplayed()
        compose.onNodeWithText("Second").assertIsDisplayed()
        compose.onNodeWithText("** has finished organizing **").assertDoesNotExist()
        compose.onNodeWithText("Okay").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
        compose.onNodeWithText("Completed").assertDoesNotExist()
    }
}
