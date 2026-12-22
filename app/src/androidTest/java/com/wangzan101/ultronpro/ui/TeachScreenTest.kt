package com.wangzan101.ultronpro.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.teach.TeachNotice
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.teach.ui.Summarizing
import com.wangzan101.ultronpro.teach.ui.TeachDonePage
import com.wangzan101.ultronpro.teach.ui.TeachIntroPage
import com.wangzan101.ultronpro.teach.ui.TeachSummaryPage
import com.wangzan101.ultronpro.teach.ui.TeachSummaryView

@RunWith(AndroidJUnit4::class)
class TeachScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun str(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun view(
        folded: List<String> = listOf("Cut to Desktop", "I ordered Little Red Book"),
        basic: Boolean = false,
    ) = TeachSummaryView(
        display = "Little Red Book Search and Renovation and Collection",
        description = "When you say \"help me find the renovation case and collect the first one,\"",
        body = """
            ## Entrance
            Start the little red book directly.
            ## Steps
            1. Start Little Red Book
            ## Where to go wrong
            Collection in the lower right corner of the notes.
            ## How to calculate it (verify evidence)
            At the bottom, there is a collection.
            ## When to stop and hand it over to the user
            Stop when entering the login page.
        """.trimIndent(),
        folded = folded,
        basic = basic,
    )

    @Test fun summaryShowsTheSkillSectionsAndFoldedNote() {
        compose.setContent { UltronProTheme { TeachSummaryPage(view(), {}, {}, {}) } }
        compose.onNodeWithText("The entrance").assertIsDisplayed()
        compose.onNodeWithText("How do you get it done?", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(str(R.string.teach_folded_n, 2)).assertIsDisplayed()
        compose.onNodeWithTag("teach-accept").assertHasClickAction()
    }

    @Test fun summaryWithoutFoldedStepsHidesTheNote() {
        compose.setContent { UltronProTheme { TeachSummaryPage(view(folded = emptyList()), {}, {}, {}) } }
        compose.onNodeWithTag("teach-folded").assertDoesNotExist()
    }

    @Test fun summaryWithoutModelExplainsTheLocalSummary() {
        compose.setContent { UltronProTheme { TeachSummaryPage(view(basic = true), {}, {}, {}) } }
        compose.onNodeWithText(str(R.string.teach_basic_note)).assertIsDisplayed()
    }

    @Test fun acceptButtonCallsBack() {
        var accepted = 0
        compose.setContent { UltronProTheme { TeachSummaryPage(view(), { accepted++ }, {}, {}) } }
        compose.onNodeWithTag("teach-accept").performClick()
        assertEquals(1, accepted)
    }

    @Test fun introStartCallsBack() {
        val started = mutableListOf<String>()
        compose.setContent { UltronProTheme { TeachIntroPage("", { started += it }) } }
        // No target: no start, just say it under the box
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(0, started.size)
        compose.onNodeWithText("First, write a message about the goal.").assertExists()
        // Write the target and start again
        compose.onNodeWithTag("teach-goal").performTextInput("Every morning I play cards")
        compose.onNodeWithTag("teach-start").performClick()
        assertEquals(listOf("Every morning I play cards"), started)
    }

    @Test fun donePageOffersChatAndTeachAgain() {
        compose.setContent {
            UltronProTheme { TeachDonePage("Little Red Book Search and Renovation and Collection", "I'll help you find a case in Little Red and collect the first one", {}, {}) }
        }
        compose.onNodeWithTag("teach-done").assertIsDisplayed()
        compose.onNodeWithTag("teach-back-chat").assertHasClickAction()
        compose.onNodeWithTag("teach-again").assertHasClickAction()
    }

    /** No summary page was seen: state what failed and leave the two paths of "recognizing" and "renouncing". */
    @Test fun failedSummaryExplainsItselfAndOffersRetryAndDiscard() {
        var retried = 0
        var discarded = 0
        compose.setContent {
            UltronProTheme {
                Summarizing(failed = true, notice = TeachNotice.NoSteps, onRetry = { retried++ }, onDiscard = { discarded++ })
            }
        }
        compose.onNodeWithText(str(R.string.teach_no_steps_again)).assertIsDisplayed()
        compose.onNodeWithTag("teach-retry").assertHasClickAction().performClick()
        compose.onNodeWithTag("teach-discard").assertHasClickAction().performClick()
        assertEquals(1, retried)
        assertEquals(1, discarded)
    }
}
