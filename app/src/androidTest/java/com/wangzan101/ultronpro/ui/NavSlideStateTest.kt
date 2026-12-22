package com.wangzan101.ultronpro.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Interface status when changing pages: Return to the page still in the stack and restore it as it is. After popping out of the stack, reentering will be a new page. */
@RunWith(AndroidJUnit4::class)
class NavSlideStateTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun backRestoresAndReentryStartsFresh() {
        var stack by mutableStateOf(listOf("root", "list"))
        compose.setContent {
            UltronProTheme {
                val states = rememberPageStates()
                NavSlide(stack, depth = { it.size }, states = states, pageKey = { it.last() }) { s ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    Column {
                        Text("${s.last()}:$taps")
                        Button(onClick = { taps++ }) { Text("tap-${s.last()}") }
                    }
                }
            }
        }
        repeat(2) { compose.onNodeWithText("tap-list").performClick() }
        compose.onNodeWithText("list:2").assertIsDisplayed()

        // Return to the next level: the same as the previous level
        compose.runOnIdle { stack = listOf("root", "list", "detail") }
        compose.onNodeWithText("tap-detail").performClick()
        compose.onNodeWithText("detail:1").assertIsDisplayed()
        compose.runOnIdle { stack = listOf("root", "list") }
        compose.onNodeWithText("list:2").assertIsDisplayed()

        // The floor out of the inn comes in: start from the beginning
        compose.runOnIdle { stack = listOf("root", "list", "detail") }
        compose.onNodeWithText("detail:0").assertIsDisplayed()

        // Back to root, then back through the entrance
        compose.runOnIdle { stack = listOf("root") }
        compose.onNodeWithText("root:0").assertIsDisplayed()
        compose.runOnIdle { stack = listOf("root", "list") }
        compose.onNodeWithText("list:0").assertIsDisplayed()
    }

    @Test
    fun sameTopWithDifferentStackKeepsThePage() {
        //The lower pages are removed, and the top page remains unchanged: no page change is repeated, and two pages with the same name do not appear.
        var stack by mutableStateOf(listOf("root", "call", "settings"))
        compose.setContent {
            UltronProTheme {
                val states = rememberPageStates()
                NavSlide(stack, depth = { it.size }, states = states, pageKey = { it.last() }) { s ->
                    var taps by rememberSaveable { mutableIntStateOf(0) }
                    Column {
                        Text("${s.last()}:$taps")
                        Button(onClick = { taps++ }) { Text("tap-${s.last()}") }
                    }
                }
            }
        }
        compose.onNodeWithText("tap-settings").performClick()
        compose.runOnIdle { stack = listOf("root", "settings") }
        compose.onNodeWithText("settings:1").assertIsDisplayed()
    }
}
