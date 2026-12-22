package com.wangzan101.ultronpro.capsule

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.capsule.ui.CapsuleEntriesScreen
import com.wangzan101.ultronpro.settings.FeatureFlags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sets the › suspended capsule › points the entrance after the capsule: four cells are listed in the order in which they were saved, one line in the order of the reading screen is changed, the screen "Stand down" is reordered, the talking switch is pressed and stored on the spot.
 * What is read and written is the real switch on the mobile phone: write it down before the test and put it back after the test.
 */
@RunWith(AndroidJUnit4::class)
class CapsuleEntriesScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val flags = FeatureFlags.get(InstrumentationRegistry.getInstrumentation().targetContext)
    private lateinit var slotsBefore: List<LaunchSlot>
    private var holdBefore = true

    private val mine = listOf(LaunchEntry.Type, LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites).map { LaunchSlot(it) }

    @Before fun remember() {
        slotsBefore = flags.capsuleSlots()
        holdBefore = flags.capsuleHoldToTalk()
        flags.setCapsuleSlots(mine)
        flags.setCapsuleHoldToTalk(true)
    }

    @After fun restore() {
        flags.setCapsuleSlots(slotsBefore)
        flags.setCapsuleHoldToTalk(holdBefore)
    }

    private fun show() {
        compose.setContent { CapsuleEntriesScreen(onBack = {}) }
        compose.waitForIdle()
    }

    private fun rowText(index: Int): String =
        compose.onNodeWithTag("capsule-entry-$index").fetchSemanticsNode().config[SemanticsProperties.Text].first().text

    @Test fun showsFixedFourInSavedOrder() {
        show()
        assertEquals(listOf("Typing", "Ask this screen", "Talk", "Common Tasks"), (0..3).map(::rowText))
    }

    @Test fun deletedSavedTaskSaysWhatTheArcShowsInstead() {
        // The common task of changing the third grid has been deleted: the first default entry (this screen) in the shape is replaced by the first one not in the TNT
        flags.setCapsuleSlots(listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone-for-test"), LaunchSlot(LaunchEntry.Favorites)))
        show()
        assertEquals("Other Organiser", rowText(2))
        compose.onNodeWithText("In the fan, replace \"Question this screen\" for a moment").assertExists()
    }

    @Test fun swappingASlotSavesIt() {
        show()
        compose.onNodeWithTag("capsule-entry-0").performClick()
        // "Assured by the four gres: "No "to speak" in the candidate
        compose.onNodeWithText("New Dialogue").assertExists()
        assertTrue(compose.onAllNodesWithText("Ask this screen").fetchSemanticsNodes().size == 1)
        compose.onNodeWithText("New Dialogue").performClick()
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.NewChat) }
        assertEquals(LaunchSlot(LaunchEntry.NewChat), flags.capsuleSlots()[0])
        assertEquals(mine.drop(1), flags.capsuleSlots().drop(1))
    }

    @Test fun moveDownActionReorders() {
        show()
        val hasActions = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        val first = compose.onNode(hasActions and hasAnyDescendant(hasText("Typing"))).fetchSemanticsNode()
        val actions = first.config[SemanticsActions.CustomActions]
        // First row can only move down, not up
        assertEquals(listOf("Move Down"), actions.map { it.label })
        compose.runOnUiThread { actions.single().action() }
        compose.waitUntil(5_000) { flags.capsuleSlots()[0] == LaunchSlot(LaunchEntry.AskScreen) }
        assertEquals(listOf(mine[1], mine[0], mine[2], mine[3]), flags.capsuleSlots())
        // Last row can only move up
        compose.waitForIdle()
        val last = compose.onNode(hasActions and hasAnyDescendant(hasText("Common Tasks"))).fetchSemanticsNode()
        assertEquals(listOf("Move Up"), last.config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun holdToTalkSwitchSaves() {
        show()
        compose.onNodeWithTag("capsule-hold-to-talk").performClick()
        compose.waitUntil(5_000) { !flags.capsuleHoldToTalk() }
        assertFalse(flags.capsuleHoldToTalk())
    }
}
