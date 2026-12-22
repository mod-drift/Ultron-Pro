package com.wangzan101.ultronpro.proactive

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The read notification page only leaves the switch and status, which apps to read, and the last sentence of the page; the summarized things, detailed instructions, usage, sensitive class inference, upper limit, and diagnosis are not on this page. */
@RunWith(AndroidJUnit4::class)
class ProactiveScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    @Test fun pageKeepsOnlyDecisions() {
        compose.setContent { UltronProTheme { ProactiveScreen(onBack = {}) } }
        compose.onNodeWithTag("proactive-switch").assertIsDisplayed()
        compose.onNodeWithTag("proactive-apps").assertIsDisplayed()
        compose.onNodeWithText("The text will be sent to the model you choose", substring = true).assertExists()
        compose.onAllNodesWithTag("proactive-details").assertCountEquals(0)
        for (gone in listOf("ULTRON-PRO, what do you know?", "Detailed description", "Usage", "You can ask for notice on mission", "Bringing today's news into the mission automatically", "Sensitive type extrapolations", "Daily limit for active capacity Token", "Diagnosis", "Authorized by ULTRON-PRO Assistant")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
    }
}
