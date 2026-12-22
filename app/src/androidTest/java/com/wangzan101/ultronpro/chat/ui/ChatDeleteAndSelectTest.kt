package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.DeleteImpact
import com.wangzan101.ultronpro.core.agent.QuoteMessage
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Long press a conversation in the sidebar to pop up the menu in place (pin to top, rename, delete, click outside to close): to delete, confirm first, delete, and the list is updated on the spot; after renaming, the list is replaced with a new name; after pinning, it is rowed to the top with a pushpin.
 * There is also a dialogue page where long text popup to copy / by answering the user's words, and a text by /: The text is selected, the reference is sent with the next sentence. The task environment is not real.
 */
@RunWith(AndroidJUnit4::class)
class ChatDeleteAndSelectTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "chat-delete-test-" + UUID.randomUUID()))
    private val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID())).also {
        it.ensureLoaded { emptyList() }
    }
    private val removed = mutableListOf<String>()
    private val started = mutableListOf<String>()

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { started += goal }
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private fun vm(impact: DeleteImpact = DeleteImpact(runningTask = false, schedules = 0), attachments: Boolean = false) = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
        deletionImpact = { impact },
        removeConversation = { removed += it; store.delete(it) },
        branchTitle = { it + " • Branches" },
        sandboxReady = MutableStateFlow(attachments),
        io = Dispatchers.Main.immediate,
    )

    private fun show(vm: ChatViewModel, drawerOpen: Boolean) {
        compose.setContent {
            ChatWithDrawer(
                vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                conversations = { store.list() }, conversationChanges = store.changes, conversationTitle = store::title,
                onSettings = {}, reopen = drawerOpen,
            ) { open ->
                ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false), reduceMotion = true,
                    onOpenDrawer = open, openSettings = {}, recommendations = recommendations)
            }
        }
        compose.waitForIdle()
    }

    @Test fun pendingReminderShowsOnlyItsReceiptUntilDeliveryIsConfirmed() {
        val id = "reminder:plan:100"
        store.append("a", Turn("Synchronising folder", "Timed mission results are pending confirmation of \n water", "unverified", runId = id))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("a") }
        show(vm, drawerOpen = false)
        compose.onNodeWithText("Timed mission results to be confirmed", substring = true).assertExists()
        compose.onAllNodesWithText("It's done", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("It's done", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("View Process", substring = true).assertCountEquals(0)

        store.updateTurn("a", id) { it.copy(status = "succeeded", outcome = "Drink") }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Timed mission results to be confirmed", substring = true).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Drink").assertExists()
    }

    @Test fun typingNewDraftKeepsFocusAndBothDraftsCanBeReopenedFromTheDrawer() {
        val vm = vm()
        show(vm, drawerOpen = false)
        compose.onNodeWithTag("composer-field").performClick().performTextInput("First draft")
        compose.onNodeWithTag("composer-field").assertIsFocused()
        compose.onNode(hasContentDescription("New Dialogue") and hasAnyAncestor(hasTestTag("drawer")).not()).performClick()
        compose.onNodeWithTag("composer-field").assert(hasText(""))
        compose.onNodeWithTag("composer-field").performTextReplacement("Second draft")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("First draft")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("First draft")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Second draft")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("Second draft")
        assertTrue(started.isEmpty())
    }

    @Test fun conversationSwitchRestoresTextAttachmentAndQuoteTogether() {
        store.append("a", Turn("Weather", "Clear", "succeeded"))
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        val vm = vm(attachments = true)
        compose.runOnUiThread { vm.openConversation("a") }
        show(vm, drawerOpen = false)
        compose.onNodeWithTag("composer-field").performTextReplacement("Next week's schedule")
        compose.runOnUiThread {
            vm.quote(QuoteMessage.From.UltronPro, "Clear")
            vm.attach(listOf("content://test/plan.pdf"))
        }
        compose.waitForIdle()
        compose.onNodeWithText("plan.pdf").assertExists()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("drawer"))).performScrollToNode(hasText("Tickets"))
        compose.onNode(hasTestTag("conversation-row") and hasText("Tickets")).performClick()
        compose.onNodeWithTag("composer-field").assert(hasText(""))
        compose.onNodeWithText("plan.pdf").assertDoesNotExist()
        compose.onNodeWithTag("composer-field").performTextReplacement("Tickets for the weekend")
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.onNodeWithTag("composer-field").assertTextContains("Next week's schedule")
        compose.onNodeWithText("plan.pdf").assertExists()
        compose.onNodeWithContentDescription("Remove the quote").assertExists()
        compose.onNodeWithContentDescription(AttachCopy.ADD).assertExists()
        assertTrue(started.isEmpty())
    }

    @Test fun savedStateRestoresConversationTextsIntoARecreatedModel() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        var current: ChatViewModel? = null
        restoration.setContent {
            val model = androidx.compose.runtime.remember { vm() }
            current = model
            ChatScreen(model, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = recommendations)
        }
        compose.runOnIdle { current!!.openConversation("a") }
        compose.onNodeWithTag("composer-field").performTextReplacement("A preserved")
        compose.runOnIdle { current!!.openConversation("b") }
        compose.onNodeWithTag("composer-field").performTextReplacement("B preserved")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("composer-field").assertTextContains("B preserved")
        compose.runOnIdle { current!!.openConversation("a") }
        compose.onNodeWithTag("composer-field").assertTextContains("A preserved")
    }

    @Test fun longPressARowAsksThenDeletes() {
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle("a", "Weather")
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        val vm = vm(DeleteImpact(runningTask = true, schedules = 2))
        show(vm, drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-delete").performClick()
        compose.onNodeWithText("Delete this conversation?").assertExists()
        val body = compose.onNodeWithTag("delete-conversation-body").fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "Weather" in body && "Stop" in body && "2" in body && "Reservations" in body)

        // Cancel: Nothing is deleted
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertTrue(removed.isEmpty())

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-delete").performClick()
        compose.onNodeWithTag("confirm-delete-conversation").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { removed.isNotEmpty() }
        assertEquals(listOf("a"), removed)
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        compose.onNodeWithText("Tickets").assertExists()
    }

    /** Multiple batch deletions: top "multi-select" enters, ticking / all, with several selected entries written at the bottom; confirmation that bullet windows are written to delete several tasks and stop several; and only those that are not selected at the scene are deleted. */
    @Test fun selectModeDeletesSeveralChatsAtOnce() {
        listOf("a" to "Weather", "b" to "Tickets", "c" to "Weekly").forEach { (id, title) ->
            store.append(id, Turn("Tell me, $title", "Okay", "succeeded"))
            store.setTitle(id, title)
        }
        val vm = vm(DeleteImpact(runningTask = true, schedules = 2))
        show(vm, drawerOpen = true)

        // The upstream has moved the multi-selection entry to the long-press menu of the session, and the session is selected by default.
        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-select").performClick()
        compose.onNodeWithText("Selected 1").assertExists()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.waitForIdle()
        // Check box on left of each line; one line is tick, not open
        compose.onAllNodesWithTag("conversation-check", useUnmergedTree = true).assertCountEquals(3)
        compose.onNodeWithText("Selected 0").assertExists()
        compose.onNodeWithTag("drawer-delete-selected").assertIsNotEnabled()

        //Select all/Deselect all
        compose.onNodeWithTag("drawer-select-all").performClick()
        compose.onNodeWithText("Selected 3").assertExists()
        compose.onNodeWithTag("drawer-select-all").performClick()
        compose.onNodeWithText("Selected 0").assertExists()

        // Two
        compose.onNode(hasTestTag("conversation-row") and hasText("Weather")).performClick()
        compose.onNode(hasTestTag("conversation-row") and hasText("Weekly")).performClick()
        compose.onNodeWithText("Selected 2").assertExists()

        compose.onNodeWithTag("drawer-delete-selected").performClick()
        compose.onNodeWithText("Delete Selected Dialogue?").assertExists()
        val body = compose.onNodeWithTag("delete-many-conversation-body").fetchSemanticsNode().config
            .getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        assertTrue(body, "2" in body && "Stop" in body && "4" in body && "Reservations" in body)

        // Cancel: Nothing is deleted, but it's still in the middle of the selection
        compose.onNodeWithTag("dismiss-delete-many-conversation").performClick()
        compose.waitForIdle()
        assertTrue(removed.isEmpty())
        compose.onNodeWithText("Selected 2").assertExists()

        compose.onNodeWithTag("drawer-delete-selected").performClick()
        compose.onNodeWithTag("confirm-delete-many-conversation").performClick()
        compose.waitUntil(5_000) { removed.size == 2 }
        assertEquals(setOf("a", "c"), removed.toSet())
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Weekly").fetchSemanticsNodes().size)
        compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("drawer"))).performScrollToNode(hasText("Tickets"))
        compose.onNodeWithText("Tickets").assertExists()
        // Auto-exit Multiple Selection after Delete
        compose.onNodeWithTag("drawer-select-bar").assertDoesNotExist()
        compose.onNodeWithTag("drawer-select-cancel").assertDoesNotExist()
        compose.onNode(hasTestTag("conversation-row") and hasText("Tickets")).performClick()
        compose.waitUntil(5_000) { vm.ui.value.conversationId == "b" }
    }

    /** Long press to pop up the menu in place: the raised row (still the same title) and three items: pin, rename, delete; just open the menu and nothing will be changed. */
    @Test fun longPressShowsTheThreeActions() {
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu").assertExists()
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Top"))
        compose.onNodeWithTag("drawer-menu-rename").assert(hasText("Change of name"))
        compose.onNodeWithTag("drawer-menu-delete").assert(hasText("Delete"))
        compose.onNodeWithText("Untop").assertDoesNotExist()
        // The menu is open, the rest is not accessible, only the line that's up
        assertEquals(1, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals("Weather", store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    /** Click outside the menu to close the menu, and nothing will be changed; the row in the side column is still there. */
    @Test fun tappingOutsideClosesTheMenu() {
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assertExists()
        // Bottom right: the menu is left below the line, not touching
        compose.onNodeWithTag("drawer-menu").performTouchInput { click(percentOffset(0.95f, 0.95f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-menu").assertDoesNotExist()
        compose.onNodeWithTag("drawer-menu-pin").assertDoesNotExist()
        compose.onNodeWithText("Weather").assertExists()
        assertTrue(removed.isEmpty())
        assertEquals("Weather", store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    /** Rename: The current title in the input box is replaced with a new one and saved; the list is renamed on the spot, and the saved one is also new. */
    @Test fun renameUpdatesTheRow() {
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle("a", "Weather")
        show(vm(), drawerOpen = true)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-rename").performClick()
        compose.onNodeWithTag("rename-conversation-field").assert(hasText("Weather"))
        compose.onNodeWithTag("rename-conversation-field").performTextReplacement("   ")
        compose.onNodeWithTag("confirm-rename-conversation").assertIsNotEnabled()
        compose.onNodeWithTag("rename-conversation-field").performTextReplacement("Shanghai travel")
        compose.onNodeWithTag("confirm-rename-conversation").performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Shanghai travel").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodesWithText("Weather").fetchSemanticsNodes().size)
        assertEquals("Shanghai travel", store.title("a"))
        // The title that comes later will not be overwritten.
        assertTrue(!store.setTitle("a", "Weather"))
    }

    /** Top: Line to top of the "top" section with nails; then cancel the top back to "recent". */
    @Test fun pinMovesTheRowToTheTop() {
        store.append("a", Turn("Check the weather", "Clear", "succeeded"))
        store.setTitle("a", "Weather")
        store.append("b", Turn("Tickets", "Okay", "succeeded"))
        show(vm(), drawerOpen = true)
        compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).assertCountEquals(0)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Top")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Top").assertExists()
        compose.onAllNodesWithTag("conversation-row")[0].assert(hasText("Weather"))
        assertTrue(store.pinnedAt("a") != null)

        compose.onNodeWithText("Weather").performTouchInput { longClick() }
        compose.onNodeWithTag("drawer-menu-pin").assert(hasText("Untop")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("conversation-pin", useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Top").assertDoesNotExist()
        assertEquals(null, store.pinnedAt("a"))
    }

    @Test fun fixedReminderHasNoTimelineButARealRunStillDoes() {
        store.append("reminder", Turn("Midday Reminder", "Drink", "succeeded", runId = "reminder:plan:100"))
        store.append("task", Turn("Check the weather", "Clear", "succeeded", runId = "run-1"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("reminder") }
        show(vm, drawerOpen = false)
        compose.onNodeWithText("Drink", substring = true).assertExists()
        compose.onAllNodesWithText("View Process", substring = true).assertCountEquals(0)

        compose.runOnIdle { vm.openConversation("task") }
        compose.onNodeWithText("View Process", substring = true).assertExists()
    }

    // Popup Menu Long by Message; select the long button that will replace the system after selecting "Select Text " , and the sidebar will not be opened with the message
    @Test fun answerAndUserTextAreSelectableFromTheMenu() {
        store.append("s", Turn("How's the weather today?", "Shanghai today is ** clear to **, as detailed in [Weather](https://example.com)", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNode(hasText("Shanghai today", substring = true) and hasAnyAncestor(hasTestTag("selectable-answer"))).assertDoesNotExist()
        compose.onNodeWithText("Shanghai today", substring = true).performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-select").assert(hasText("Select Text")).performClick()
        compose.waitForIdle()
        val answer = compose.onNode(hasText("Shanghai today", substring = true) and hasAnyAncestor(hasTestTag("selectable-answer")))
        answer.assertExists()
        answer.performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("message-menu").assertDoesNotExist()
        compose.onNodeWithTag("drawer").assertIsNotDisplayed()

        compose.onNodeWithText("How's the weather today?").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-select").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("How's the weather today?") and hasAnyAncestor(hasTestTag("selectable-user"))).assertExists()
    }

    // Long answer "Quote": A reference entry appears above the input box, a quote is sent, a reference is given to the task, and the entry disappears; the one that appears above the bubble
    @Test fun longPressQuoteThenSend() {
        store.append("q", Turn("How's the weather today?", "Shanghai today is ** clear to **", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("q") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("Shanghai is clear today").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-copy").assert(hasText("Copy"))
        compose.onNodeWithTag("message-menu-quote").assert(hasText("References")).performClick()
        compose.waitForIdle()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("quote-item-0").assertExists()

        compose.onNodeWithTag("composer-field").performTextReplacement("What about tomorrow?")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Shanghai is clear today, and tomorrow, what about \n\n?"), started)
        compose.onNodeWithTag("quote-item-0").assertDoesNotExist()
        compose.onNodeWithTag("sent-quote").assertExists()

        // × remove reference
        compose.runOnUiThread { vm.quote(QuoteMessage.From.You, "How's the weather today?") }
        compose.onNodeWithContentDescription("Remove the quote").performClick()
        compose.onNodeWithTag("quote-item-0").assertDoesNotExist()
    }

    // Long-term answer "from here" by one: copy to this round (inclusive), cut to new conversation, title suffixed, original conversation unchanged
    @Test fun branchFromAnAnswerOpensTheCopiedChat() {
        store.append("s", Turn("How's the weather today?", "Shanghai is clear today", "succeeded"))
        store.append("s", Turn("What about tomorrow?", "Tomorrow's cloudy", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("Tomorrow's cloudy").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-branch").assert(hasText("From here")).performClick()
        compose.waitUntil(10_000) { vm.ui.value.conversationId != "s" }
        val branch = vm.ui.value.conversationId
        assertNotNull(branch)
        assertEquals(listOf("How's the weather today?", "What about tomorrow?"), store.turns(branch!!).map { it.userText })
        assertEquals("How's the weather today?", store.title(branch))
        assertEquals(store.branchOrigin(branch)?.parentId, "s")
        assertEquals(listOf("How's the weather today?", "What about tomorrow?"), vm.ui.value.exchanges.map { it.goal })
        // The conversation was two rounds
        assertEquals(2, store.turns("s").size)
    }

    // Long as you say, "Re-examine from here": Before copying this round, enter a box to pre-fill the original text, not send it automatically
    @Test fun retryFromAUserMessagePrefillsTheNewChat() {
        store.append("s", Turn("How's the weather today?", "Shanghai is clear today", "succeeded"))
        store.append("s", Turn("What about tomorrow?", "Tomorrow's cloudy", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("s") }
        show(vm, drawerOpen = false)

        compose.onNodeWithText("What about tomorrow?").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-branch-retry").assert(hasText("Ask again from here")).performClick()
        compose.waitUntil(10_000) { vm.ui.value.conversationId != "s" }
        val branch = vm.ui.value.conversationId
        assertNotNull(branch)
        assertEquals(listOf("How's the weather today?"), store.turns(branch!!).map { it.userText })
        assertEquals(false, store.branchOrigin(branch)?.afterTurn)
        compose.onNodeWithTag("composer-field").assertTextContains("What about tomorrow?")
    }
}
