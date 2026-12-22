package com.wangzan101.ultronpro.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.cap.web.KeptPage
import com.wangzan101.ultronpro.capsule.CapsuleCard
import com.wangzan101.ultronpro.capsule.CapsuleContent
import com.wangzan101.ultronpro.capsule.CapsuleKind
import com.wangzan101.ultronpro.capsule.CapsuleView
import com.wangzan101.ultronpro.capsule.CardActions
import com.wangzan101.ultronpro.capsule.CardView
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.chat.ui.KeptLine
import com.wangzan101.ultronpro.chat.ui.draft

/** The page left running in the background is on the interface: the line in the dialogue, the capsule, the expanded card (live screen, remaining time, source dialogue, two buttons). */
@RunWith(AndroidJUnit4::class)
class KeptPageUiTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val page = KeptPage(1, "c1", "r1", "Turn this class on. Start with the 3 festival. Hang on", "course.example.com", null, "Section 3",
        System.currentTimeMillis(), System.currentTimeMillis() + 2 * 3_600_000L - 30_000)
    private val calls = mutableListOf<String>()
    private val actions = object : CardActions {
        override fun collapse() { calls += "collapse" }
        override fun stop(runKey: String) {}
        override fun takeOver(runKey: String) {}
        override fun resume(runKey: String) {}
        override fun answer(runKey: String, text: String) {}
        override fun approve(runKey: String, requestKey: Int) {}
        override fun decline(runKey: String, requestKey: Int) {}
        override fun openUltronPro(conversationId: String) { calls += "open $conversationId" }
        override fun zoom(on: Boolean) { calls += "zoom $on" }
        override fun openInput() {}
        override fun draft(text: String) {}
        override fun send() {}
        override fun freshChat(fresh: Boolean) {}
        override fun loadEarlier() {}
        override fun captureScreen() {}
        override fun dropScreen() {}
        override fun closeKeptPage() { calls += "closeKept" }
    }

    @Test fun chatRowShowsHostTimeAndCloses() {
        var closed = 0
        compose.setContent { UltronProTheme(dark = false, reduceMotion = true) { KeptLine(page) { closed++ } } }
        compose.onNodeWithText("Keep this page running in the backstage").assertIsDisplayed()
        compose.onNodeWithText("course.example.com . 2 will be turned off in hours").assertIsDisplayed()
        compose.onNodeWithTag("kept-close").performClick()
        assertEquals(1, closed)
    }

    @Test fun capsuleSaysBackgroundPageRunning() {
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleContent(CapsuleView.Shown(CapsuleKind.KeptPage, "Backstage webpage running", conversationId = "c1", pill = true), onTap = {}, onStop = {}, onHandBack = {})
            }
        }
        compose.onNodeWithText("Backstage webpage running").assertIsDisplayed()
        compose.onNodeWithTag("capsule-live-dot", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun cardShowsLiveViewTimeSourceAndButtons() {
        val frame = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleCard(CardView.Kept(page), frame, zoomed = false, actions = actions, elapsed = { null }, height = 520.dp)
            }
        }
        compose.onNodeWithText("Backstage page").assertIsDisplayed()
        compose.onNodeWithText("2 hours left").assertIsDisplayed()
        compose.onNodeWithTag("kept-live").assertIsDisplayed()
        compose.onNodeWithText("course.example.com").assertIsDisplayed()
        compose.onNodeWithText("From the conversation, \"Let's start this lesson.\"", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Real time images", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open Query").performClick()
        compose.onNodeWithTag("kept-close").performClick()
        assertEquals(listOf("open c1", "closeKept"), calls)
    }
}
