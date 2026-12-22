package com.wangzan101.ultronpro.memory.ui

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.core.learn.memory.MemoryItem
import com.wangzan101.ultronpro.core.learn.memory.MemoryKind
import com.wangzan101.ultronpro.core.learn.memory.MemoryPersistence
import com.wangzan101.ultronpro.core.learn.memory.MemorySource
import com.wangzan101.ultronpro.core.learn.memory.MemoryStatus
import com.wangzan101.ultronpro.core.learn.memory.MemoryStore
import com.wangzan101.ultronpro.skills.PersonalSkillFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.settings.ui.models.use

@RunWith(AndroidJUnit4::class)
class MemoryScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val store = MemoryStore(object : MemoryPersistence {
        override fun load() = emptyList<MemoryItem>()
        override fun save(items: List<MemoryItem>) {}
    }, System::currentTimeMillis, { java.util.UUID.randomUUID().toString() })

    private fun vm(skills: PersonalSkillFiles? = null): MemoryViewModel {
        return MemoryViewModel(store, skills, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    /** Memory page. */
    private fun show() {
        val vm = vm()
        compose.setContent {
            MemoryScreen(vm, onBack = {})
        }
    }

    /** Skill page. */
    private fun showSkills(skills: PersonalSkillFiles? = null, onTeach: (() -> Unit)? = null) {
        val vm = vm(skills)
        compose.setContent {
            SkillsScreen(vm, onBack = {}, onTeach = onTeach)
        }
    }

    @Test fun addEditDeleteRoundTrip() {
        show()
        compose.onNodeWithText("Handwritten").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("User lives in Zhang Jiang")
        compose.onNodeWithTag("memory-save").performClick()
        // Raise the panel by one line, choose "change."
        compose.onNodeWithText("User lives in Zhang Jiang").performClick()
        compose.onNodeWithText("Change it").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("User lives in Zhang Gang Koko")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        assertEquals("User lives in Zhang Gang Koko", store.items.value.single().content)
        compose.onNodeWithText("User lives in Zhang Gang Koko").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitForIdle()
        assertTrue(store.items.value.isEmpty())
    }

    /** When the file cannot be saved, the box is still open, the typed words are still there, and the reason is written in the box; save it and close it after the correct changes are made. */
    @Test fun invalidSaveKeepsDialogOpenWithText() {
        show()
        compose.onNodeWithText("Handwritten").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("Word".repeat(205))
        // You're not even saving it. You're long enough to count the words under the input box
        compose.onNodeWithTag("memory-length").assertTextContains("205 / 200", substring = true)
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        // Do not click on the page: the reason is only once in the box
        compose.onNodeWithTag("memory-problem").assertExists()
        compose.onNodeWithTag("memory-content").assertTextContains("Word".repeat(205))
        assertTrue(store.items.value.isEmpty())
        // Delete to 200 RAM: Store, Box Off
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("User lives in Zhang Jiang")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("User lives in Zhang Jiang", store.items.value.single().content)
    }

    /** The blanks are not available: the boxes are open, the words are not lost, the original contents remain intact; the user maintains a copy of the file in hand, without using sensitive language. */
    @Test fun blankSaveKeepsDialogOpenAndOwnTextSavesAsWritten() {
        store.add(MemoryKind.fact, "User lives in Zhang Jiang", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("User lives in Zhang Jiang").performClick()
        compose.onNodeWithText("Change it").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("   ")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-problem").assertTextContains("A memory to write 1 to 200")
        compose.onNodeWithTag("memory-content").assertTextContains("   ")
        assertEquals("User lives in Zhang Jiang", store.items.value.single().content)
        // The user wrote it himself: "Send the password, and the frame is off."
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("My payment code is 123456")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("My payment code is 123456", store.items.value.single().content)
    }

    /** The practice is requested by the user: it is directly recorded and included in the memory page "Practices " , which does not require approval. */
    @Test fun procedureListedOnMemoryPageWithoutApproval() {
        store.add(MemoryKind.procedure, "We'll have to make a deal", emptyList(), MemorySource("user_said", "We'll have to sell it for the next few days", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("Approach").performScrollTo().assertExists()
        compose.onNodeWithText("We'll have to make a deal").assertExists()
        compose.onAllNodesWithText("Okay").assertCountEquals(0)
    }

    /** The skills page only has my skills and imports; practices, App knowledge, operation routes, etc. are not here for your confirmation. */
    @Test fun skillsPageOnlyListsSkillsAndImport() {
        store.add(MemoryKind.procedure, "We'll have to make a deal", emptyList(), MemorySource("user_said", "We'll have to sell it for the next few days", atMs = 1)).getOrThrow()
        showSkills()
        compose.onNodeWithText("My skills").assertExists()
        compose.onNodeWithTag("skills-import").assertExists()
        listOf("We'll have to make a deal", "Approach", "App Knowledge", "The routing of memory", "Skills market", "Switch").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    /** The teaching of ULTRON-PRO and the "import skills" are both in my skills, and I have ordered the opening of the teaching pages. */
    @Test fun skillsPageOffersTeach() {
        var taught = 0
        showSkills(onTeach = { taught++ })
        compose.onNodeWithTag("skills-teach").performScrollTo().performClick()
        compose.onNodeWithTag("skills-import").assertExists()
        org.junit.Assert.assertEquals(1, taught)
    }

    /** The memory page only has three types of memory and a handwritten one: no switch, clear all, completed tasks, notification portal, website login; a handwritten one without filling in search terms. */
    @Test fun memoryPageHasOnlyMemoriesAndAdd() {
        show()
        listOf("Use memory", "You remember what I said", "Let ULTRON-PRO put it all together", "Remember the mission", "Clear memory", "Tasks performed", "I met him in the notice", "Website Login").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        compose.onNodeWithText("Handwritten").performClick()
        compose.onNodeWithTag("memory-content").assertExists()
        compose.onNodeWithTag("memory-keywords").assertDoesNotExist()
    }
}
