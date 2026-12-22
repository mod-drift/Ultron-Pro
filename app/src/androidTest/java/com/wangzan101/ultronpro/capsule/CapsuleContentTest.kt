package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleContentTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val clicks = mutableListOf<String>()

    private fun show(view: CapsuleView.Shown) {
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleContent(view, onTap = { clicks += "open" }, onStop = { clicks += "stop" }, onHandBack = { clicks += "back" })
            }
        }
    }

    @Test fun runningIsABallWithRingThatSaysWhatItDoesAndOpensOnTap() {
        show(CapsuleView.Shown(CapsuleKind.Running, "Looking for toothpaste", count = 1, runKey = "a", conversationId = "c"))
        compose.onNodeWithContentDescription("ULTRON-PRO's working: looking for toothpaste, show me the details").assertIsDisplayed()
        compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertIsDisplayed()
        // Don’t write that sentence on one
        compose.onNodeWithText("Looking for toothpaste").assertDoesNotExist()
        compose.onNodeWithTag("capsule-ball").performClick()
        assertEquals(listOf("open"), clicks)
    }

    /** The screen says "open the portal" and says "see this" as you have done. */
    @Test fun tapSaysItOpensShortcuts() {
        var view by mutableStateOf(CapsuleView.Shown(CapsuleKind.Idle, ""))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleContent(view, {}, {}, {}) }
        }
        fun labels() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            .map { it.config[SemanticsActions.OnClick].label }
        assertEquals(listOf("Expand the entrance"), labels())
        view = CapsuleView.Shown(CapsuleKind.Running, "Looking for toothpaste", count = 1, runKey = "a", conversationId = "c")
        compose.waitForIdle()
        assertEquals(listOf("Expand the entrance"), labels())
        view = CapsuleView.Shown(CapsuleKind.NeedConfirm, "I want your permission", count = 1, runKey = "a", conversationId = "c", pill = true)
        compose.waitForIdle()
        assertEquals(listOf("Let's see this thing out"), labels())
    }

    @Test fun eachBallStateShowsItsMarks() {
        var view by mutableStateOf(CapsuleView.Shown(CapsuleKind.Running, "Searching", count = 3))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleContent(view, {}, {}, {}) }
        }
        // Several: Number of boxes written on the corner
        compose.onNodeWithTag("capsule-count", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("3", useUnmergedTree = true).assertIsDisplayed()
        // Conditions: Grey Circle, no number
        view = CapsuleView.Shown(CapsuleKind.Held, "Wait a minute. Wait a minute", count = 1)
        compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("capsule-count", useUnmergedTree = true).assertDoesNotExist()
        // I've seen it before. It's still an orange ring
        view = CapsuleView.Shown(CapsuleKind.NeedConfirm, "You agree: Send", count = 1, needCount = 1)
        compose.onNodeWithContentDescription("You agree: Send it, do it").assertIsDisplayed()
        compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertIsDisplayed()
        // Done, not done, stopped: horn mark, no circle
        for (kind in listOf(CapsuleKind.Done, CapsuleKind.Failed, CapsuleKind.Cancelled)) {
            view = CapsuleView.Shown(kind, "Result")
            compose.onNodeWithTag("capsule-badge", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertDoesNotExist()
        }
        // Free: Icons only
        view = CapsuleView.Shown(CapsuleKind.Idle, "")
        compose.onNodeWithContentDescription(CapsuleCopy.IDLE).assertIsDisplayed()
        compose.onNodeWithTag("capsule-badge", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun pillShowsItsLineAndOpensOnTap() {
        var view by mutableStateOf(CapsuleView.Shown(CapsuleKind.NeedTakeover, "Need you: Pay", pill = true))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleContent(view, { clicks += "open" }, {}, {}) }
        }
        for (v in listOf(
            CapsuleView.Shown(CapsuleKind.NeedTakeover, "Need you: Pay", pill = true),
            CapsuleView.Shown(CapsuleKind.NeedConfirm, "You agree: Send", pill = true),
            CapsuleView.Shown(CapsuleKind.NeedAnswer, "ULTRON-PRO asks you: Which one?", pill = true),
            CapsuleView.Shown(CapsuleKind.Done, "It's done", pill = true),
            CapsuleView.Shown(CapsuleKind.Failed, "- It's not working. - Just ask why", pill = true),
            CapsuleView.Shown(CapsuleKind.Cancelled, "Stopped", pill = true),
            CapsuleView.Shown(CapsuleKind.NeedAnswer, "1 is your business", count = 2, needCount = 1, pill = true),
        )) {
            view = v
            compose.onNodeWithText(v.text).assertIsDisplayed()
            compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertDoesNotExist()
        }
        compose.onNodeWithTag("capsule").performClick()
        assertEquals(listOf("open"), clicks)
    }

    /** Expand and retract: change the width of the same piece, and it will be as wide as a star after retracting. */
    @Test fun pillShrinksBackToBall() {
        var view by mutableStateOf(CapsuleView.Shown(CapsuleKind.Done, "It's done", pill = true))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleContent(view, {}, {}, {}, side = DockSide.Left) }
        }
        val wide = compose.onNodeWithTag("capsule").getBoundsInRoot().width
        view = view.copy(pill = false)
        compose.waitForIdle()
        val ball = compose.onNodeWithTag("capsule-ball").getBoundsInRoot()
        assertTrue("ball should be narrower: ${ball.width} vs $wide", ball.width < wide)
        assertEquals(ball.height.value, ball.width.value, 1f)
        compose.onNodeWithTag("capsule-badge", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun handedOverBarHasStopAndHandBack() {
        show(CapsuleView.Shown(CapsuleKind.HandedOver, CapsuleModel.HANDED_OVER, detail = "Pay up. Make it back to the right", runKey = "a"))
        compose.onNodeWithTag("capsule-bar").assertIsDisplayed()
        compose.onNodeWithText("Pay up. Make it back to the right").assertIsDisplayed()
        compose.onNodeWithText(CapsuleCopy.STOP).performClick()
        compose.onNodeWithText("It's done").performClick()
        assertEquals(listOf("stop", "back"), clicks)
    }

    /** If the same paragraph ([CapsuleView.Shown.widthEpoch] remains unchanged) is changed to a short sentence, the capsule will not be narrowed; the width will be re-set after changing a paragraph. */
    @Test fun widthOnlyGrowsWithinEpoch() {
        var view by mutableStateOf(CapsuleView.Shown(CapsuleKind.NeedAnswer, "ULTRON-PRO, ask you: which one of the three stores?", pill = true, widthEpoch = 1))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleContent(view, {}, {}, {}) }
        }
        val wide = compose.onNodeWithTag("capsule").getBoundsInRoot().width
        view = view.copy(text = "Short")
        compose.onNodeWithTag("capsule").assertWidthIsAtLeast(wide)
        view = view.copy(widthEpoch = 2)
        compose.waitForIdle()
        val narrow = compose.onNodeWithTag("capsule").getBoundsInRoot().width
        assertTrue("new epoch should re-fit: $narrow vs $wide", narrow < wide)
    }

    /** The outer circle and the corner sign are visible when one is down; the screen is read "to the other side of the screen". */
    @Test fun fadedBallKeepsMarksAndOffersSwapSide() {
        var swapped = 0
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleContent(
                    CapsuleView.Shown(CapsuleKind.Running, "Searching", count = 2), {}, {}, {},
                    alpha = CapsuleFade.BALL, onSwapSide = { swapped++ },
                )
            }
        }
        compose.onNodeWithTag("capsule-ring", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("capsule-count", useUnmergedTree = true).assertIsDisplayed()
        val actions = compose.onNodeWithTag("capsule-ball").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == CapsuleCopy.SWAP_SIDE }.action() }
        assertEquals(1, swapped)
    }

    /** One more "talk" instead of a long button while reading screens; long clicks on the blue edge of the capsule. */
    @Test fun talkActionAndHoldingRing() {
        var talked = 0
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleContent(
                    CapsuleView.Shown(CapsuleKind.Idle, ""), {}, {}, {},
                    holding = true, onTalk = { talked++ }, talkLabel = "Talk",
                )
            }
        }
        compose.onNodeWithTag("capsule-holding", useUnmergedTree = true).assertIsDisplayed()
        val actions = compose.onNodeWithTag("capsule-ball").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.first { it.label == "Talk" }.action() }
        assertEquals(1, talked)
    }
}
