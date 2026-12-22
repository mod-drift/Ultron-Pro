package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Sidebar search: Enter words in the title or text to list the conversation; after clearing, return to the entrance and original list; click on the result to open that conversation.
 * Mission environment that does not require a real machine.
 */
@RunWith(AndroidJUnit4::class)
class ChatSearchTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "chat-search-test-" + UUID.randomUUID()))

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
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

    private fun vm() = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
        io = Dispatchers.Main.immediate,
    )

    private fun show(vm: ChatViewModel) {
        compose.setContent {
            ChatWithDrawer(
                vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                conversations = { store.list() }, conversationChanges = store.changes, conversationTitle = store::title,
                search = store.search,
                onSettings = {}, reopen = true,
            ) { open ->
                ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow(null), MutableStateFlow(false), reduceMotion = true,
                    onOpenDrawer = open, openSettings = {})
            }
        }
        compose.waitForIdle()
    }

    private fun awaitRow(title: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("conversation-row") and hasText(title)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun searchesTitleAndBodyClearsAndOpensTheResult() {
        store.append("a", Turn("Tickets", "The authentication code never passes", "failed"))
        store.append("b", Turn("Check the weather", "Tomorrow is clear", "succeeded"))
        val vm = vm()
        show(vm)

        // Header Hit
        compose.onNodeWithTag("drawer-search").performClick().performTextInput("Tickets")
        awaitRow("Tickets")
        compose.onNodeWithText("Search Results").assertExists()

        // The title is "booking." The answer is the word
        compose.onNodeWithTag("drawer-search").performTextReplacement("Authentication Code")
        awaitRow("Tickets")
        compose.onNode(hasTestTag("conversation-row") and hasText("Tickets"))
            .assert(hasText("Verification Code", substring = true))

        // nothing
        compose.onNodeWithTag("drawer-search").performTextReplacement("There's no word for that")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("No \"no\" found").fetchSemanticsNodes().isNotEmpty()
        }

        // Empty: List returns to normal conversation, clears buttons disappear; still in search (the right is still "Close", new dialogue buttons and so on, exit search back)
        compose.onNodeWithTag("drawer-search-clear").performClick()
        compose.onNodeWithTag("drawer-search-clear").assertDoesNotExist()
        compose.onNodeWithText("Search Results").assertDoesNotExist()
        compose.onNodeWithTag("drawer-search-cancel").assertExists()

        // Search another conversation and open it
        compose.onNodeWithTag("drawer-search").performTextReplacement("Weather")
        awaitRow("Check the weather")
        compose.onNode(hasTestTag("conversation-row") and hasText("Check the weather")).performClick()
        compose.waitUntil(5_000) { vm.ui.value.conversationId == "b" }
    }
}
