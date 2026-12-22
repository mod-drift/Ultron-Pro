package com.wangzan101.ultronpro.capsule

import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.settings.RecommendedTask
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ceil

/**
 * Fan-shaped appearance: When reading the screen, press to read each entry from top to bottom, click on the blank space to close it, and the status entry to read the full text. Just draw [ArcContent] without touching the controller.
 * A small list of cards ([SavedCard]) after a "common task" is ordered: what happens when each line is clearly marked, and when there is no time to give the entry that is added to ULTRON-PRO.
 */
@RunWith(AndroidJUnit4::class)
class CapsuleArcTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val picked = mutableListOf<ArcItem>()
    private var closed = 0
    private lateinit var frame: ArcFrame
    private var arcView: android.view.View? = null
    private var accent = Color.Unspecified

    /** Stop the capsule on the right and in the middle of the screen. Press [ArcLayout.spots] to arrange the fan shape and then draw it; when [rtl] is used, the entire interface is in the language from right to left, and [backdrop] is the color under the fan shape. */
    private fun show(items: List<ArcItem>, rtl: Boolean = false, backdrop: Color = Color.Transparent) {
        compose.setContent {
            val density = LocalDensity.current.density
            val width = (LocalConfiguration.current.screenWidthDp * density).toInt()
            val px = { dp: Int -> (dp * density).toInt() }
            val cx = width - px(12 + 28)
            val cy = px(360)
            val spots = ArcLayout.spots(items.size, DockSide.Right, cx, cy, top = px(40), bottom = px(700), density = density)
            val ball = px(CapsuleController.BALL_DP) / 2
            val keep = IntRect(cx - ball, cy - ball, cx + ball, cy + ball)
            frame = ArcFrame.of(spots, DockSide.Right, cx, cy, width, inner = px(12), half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt(), pad = px(8), keep = keep)!!
            arcView = LocalView.current
            UltronProTheme(dark = false, reduceMotion = true) {
                accent = UltronProTheme.colors.accent
                // UltronProTheme determines the direction according to the system language. To change from right to left, you need to change it within it.
                val direction = if (rtl) LayoutDirection.Rtl else LocalLayoutDirection.current
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.background(backdrop)) {
                        ArcContent(items, frame, onItem = { picked += it }, onClose = { closed++ })
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun idleItems() = CapsuleLauncher.items(CapsuleView.Shown(CapsuleKind.Idle, ""), null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)

    @Test fun idleShowsFiveButtonsInOrder() {
        show(idleItems())
        val buttons = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        assertEquals(
            listOf("Ask this screen", "Talk", "Typing", "Common Tasks", "Hide"),
            buttons.map { it.config[SemanticsProperties.ContentDescription].single() },
        )
        compose.onNodeWithContentDescription("Typing").performClick()
        assertEquals(LaunchEntry.Type, (picked.single() as ArcItem.Slot).slot.entry)
        assertEquals(0, closed)
    }

    /**
     * The fan shape does not follow the mirroring in right-to-left languages (Arabic, Persian): each button is still in the calculated position, and the label is still on the side of the screen close to the button.
     * Buttons are round, higher than labels: colouring in the 3/4 radius of the button centre, which is the bottom colour of the button (the "Question Screen" is the theme colour) rather than the colour below;
     * The label line is shorter than the button. If it is mirrored, only the background color will be left. The inner side of the button separated by the word spacing and further inward is the bottom of the label.
     */
    @Test fun rtlKeepsEachButtonOnItsSpotWithTheLabelInside() {
        val backdrop = Color(0xFFFF00FF)
        val items = idleItems()
        show(items, rtl = true, backdrop = backdrop)
        val shot = compose.onNodeWithTag("capsule-arc").captureToImage().asAndroidBitmap()
        val density = compose.density.density
        val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
        fun at(x: Int, y: Int) = Color(shot.getPixel(x, y))
        fun near(a: Color, b: Color) = abs(a.red - b.red) < 0.12f && abs(a.green - b.green) < 0.12f && abs(a.blue - b.blue) < 0.12f
        items.forEachIndexed { i, item ->
            val spot = frame.spots[i]
            // The capsule is parked on the right: the cross-coordinates in the sector are counted from the right side of the screen (see ArcContent set)
            val cx = shot.width - spot.x
            for (dy in listOf(-1, 1)) {
                val c = at(cx, spot.y + dy * (half * 3 / 4))
                assertTrue("$i button is not on it (taken the bottom colour): $item", !near(c, backdrop))
                if (item is ArcItem.Slot && item.slot.entry == LaunchEntry.AskScreen) assertTrue("The \"Question this Screen\" button should be the theme colour: $c", near(c, accent))
            }
            val label = at(cx - half - (8 + 6) * density.toInt(), spot.y)
            assertTrue("The tag for the $i entrance is not on the side of the button:", !near(label, backdrop))
        }
        // The order of screen reading also remains unchanged: top to bottom
        val buttons = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        assertEquals(listOf("Ask this screen", "Talk", "Typing", "Common Tasks", "Hide"), buttons.map { it.config[SemanticsProperties.ContentDescription].single() })
    }

    /** The entry point where the screen is expanded with the fan on it: the first reading sequence is the top "Question this screen." (This step cannot be measured by moving the screen. See focusFirstArcEntry) */
    @Test fun firstEntryForScreenReaderFocusIsTheTopOne() {
        show(idleItems())
        val first = compose.runOnIdle { firstArcEntry(arcView!!) }
        assertEquals(listOf("Ask this screen"), first?.config?.get(SemanticsProperties.ContentDescription))
    }

    @Test fun firstEntryForScreenReaderFocusIsTheStatusEntryWhenThereIsOne() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "I'm working on it", count = 1, runKey = "r1")
        show(CapsuleLauncher.items(view, "Booking for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true))
        assertEquals(listOf("- Watch the progress. - Book the tickets on Saturday"), compose.runOnIdle { firstArcEntry(arcView!!) }?.config?.get(SemanticsProperties.ContentDescription))
    }

    @Test fun tappingBlankSpaceCloses() {
        show(idleItems())
        // The upper and lower buttons, on the other side of the capsule: the empty space in the arc
        val first = frame.spots.first()
        val last = frame.spots.last()
        compose.onNodeWithTag("capsule-arc").performTouchInput {
            click(Offset(width - (first.x + last.x) / 2f, (first.y + last.y) / 2f))
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        assertTrue("No buttons are pressed to: $picked", picked.isEmpty())
    }

    @Test fun tappingWhereTheCapsuleWasCloses() {
        show(idleItems())
        // The capsule is half the outside of the block after it's out: the window has to be covered here, and it's closed
        val half = (CapsuleController.BALL_DP * compose.density.density / 2).toInt()
        compose.onNodeWithTag("capsule-arc").performTouchInput {
            click(Offset(width - frame.from.x + half * 0.6f, frame.from.y.toFloat()))
        }
        compose.waitForIdle()
        assertEquals(1, closed)
        assertTrue("No buttons are pressed to: $picked", picked.isEmpty())
    }

    @Test fun closingIgnoresButtonsAndReportsWhenDone() {
        var closing by mutableStateOf(false)
        var done = 0
        compose.setContent {
            val density = LocalDensity.current.density
            val width = (LocalConfiguration.current.screenWidthDp * density).toInt()
            val px = { dp: Int -> (dp * density).toInt() }
            val cx = width - px(12 + 28)
            val cy = px(360)
            val items = idleItems()
            val spots = ArcLayout.spots(items.size, DockSide.Right, cx, cy, top = px(40), bottom = px(700), density = density)
            val ball = px(CapsuleController.BALL_DP) / 2
            val f = ArcFrame.of(spots, DockSide.Right, cx, cy, width, inner = px(12), half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt(), pad = px(8),
                keep = IntRect(cx - ball, cy - ball, cx + ball, cy + ball))!!
            // It's on
            UltronProTheme(dark = false, reduceMotion = false) {
                ArcContent(items, f, onItem = { picked += it }, onClose = { closed++ }, closing = closing, onClosed = { done++ })
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        closing = true
        compose.mainClock.advanceTimeByFrame()
        // Closing: no point button
        compose.onNodeWithContentDescription("Typing").performClick()
        assertTrue("Zero-point count: $picked", picked.isEmpty())
        assertEquals(0, done)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, done)
    }

    @Test fun statusLabelIsReadInFull() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "I'm working on it", count = 1, runKey = "r1")
        show(CapsuleLauncher.items(view, "Booking for Saturday", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true))
        compose.onAllNodesWithContentDescription("- Watch the progress. - Book the tickets on Saturday").assertCountEquals(1)
        compose.onNodeWithContentDescription("- Watch the progress. - Book the tickets on Saturday").performClick()
        assertEquals(ArcItem.Status(CapsuleKind.Running, "Booking for Saturday"), picked.single())
    }

    @Test fun savedListSaysWhatEachRowDoes() {
        val tasks = listOf(RecommendedTask("a", "Remember this screen", "Remember this screen"), RecommendedTask("b", "Check the delivery", "Check for delivery", fillIn = true))
        val chosen = mutableListOf<RecommendedTask>()
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { SavedCard(tasks, onPick = { chosen += it }, onManage = {}, onClose = { closed++ }) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Directly").assertExists()
        // A line of words is combined into a button: clicking on the sentence on the right also clicks on this line
        compose.onNodeWithText("Fill it up and then send it").performClick()
        assertEquals("b", chosen.single().id)
        compose.onNodeWithContentDescription("Put it away").performClick()
        assertEquals(1, closed)
    }

    @Test fun fillCardSendsOnlyOnceEveryBlankIsFilled() {
        var fill by mutableStateOf(SavedFill(RecommendedTask("b", "Sending things", "Send {{items} to {address}}", fillIn = true)))
        val sent = mutableListOf<String>()
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                FillCard(
                    fill, focusable = false, onValue = { i, text -> fill = fill.with(i, text) }, onFocus = {},
                    onSend = { fill.text?.let { sent += it } }, onClose = { closed++ },
                )
            }
        }
        compose.waitForIdle()
        // One name frame for each item to be filled; key points cannot be sent if not completed
        compose.onNodeWithText("Items").assertExists()
        compose.onNodeWithText("Address").assertExists()
        compose.onNodeWithTag("capsule-fill-send").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertIsNotEnabled()
        compose.onNodeWithTag("capsule-fill-0").performTextInput("Books")
        compose.onNodeWithTag("capsule-fill-send").assertIsNotEnabled()
        compose.onNodeWithTag("capsule-fill-1").performTextInput("Beijing")
        compose.onNodeWithTag("capsule-fill-send").assertIsEnabled().performClick()
        assertEquals(listOf("Send the book to Beijing"), sent)
        compose.onNodeWithContentDescription("Put it away").performClick()
        assertEquals(1, closed)
    }

    @Test fun emptySavedListLinksToUltronPro() {
        var managed = 0
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { SavedCard(emptyList(), onPick = {}, onManage = { managed++ }, onClose = {}) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("No common task yet").assertExists()
        compose.onNodeWithText("Add to ULTRON-PRO").performClick()
        assertEquals(1, managed)
    }
}
