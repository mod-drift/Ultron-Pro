package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * The dialogue page slides out of the end and floats the "back to the bottom" round button above the input bar
 * After clicking, smoothly scroll back to the end (including the last item that exceeds one screen) and hide the button; avoid it if there is a small window in the lower right corner.
 */
@RunWith(AndroidJUnit4::class)
class ChatScrollToBottomTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = ConversationStore(File(context.cacheDir, "chat-scroll-test-" + UUID.randomUUID()))
    private val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID())).also {
        it.ensureLoaded { emptyList() }
    }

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

    private fun vm(
        shownTask: MutableStateFlow<Pair<String, TaskState>?> = MutableStateFlow(null),
        activeConversations: MutableStateFlow<List<String>> = MutableStateFlow(emptyList()),
        screenOpen: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ) = ChatViewModel(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MutableStateFlow(TaskState.Idle),
        MutableStateFlow(Takeover.Stage.None),
        actions,
        store,
        screenOpen = screenOpen,
        shownTask = shownTask,
        activeConversations = activeConversations,
        io = Dispatchers.Main.immediate,
    )

    private fun show(vm: ChatViewModel, reduceMotion: Boolean = false) {
        compose.setContent {
            UltronProTheme {
                ChatScreen(
                    vm,
                    Prerequisites.Check(emptyList()),
                    MutableStateFlow(null),
                    MutableStateFlow(false),
                    reduceMotion = reduceMotion,
                    onOpenDrawer = {},
                    openSettings = {},
                    recommendations = recommendations,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun waitButtonVisible() {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("scroll-to-bottom").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitButtonGone() {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("scroll-to-bottom").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun shortConversationDoesNotShowScrollToBottomButton() {
        store.append("short", Turn("Hello", "Hello. Can I help you?", "succeeded"))
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("short") }
        show(vm)

        compose.onNodeWithText("Hello. Can I help you?").assertIsDisplayed()
        compose.onNodeWithTag("scroll-to-bottom").assertDoesNotExist()
    }

    @Test
    fun scrollingUpShowsButtonAndTappingReturnsToLatestMessage() {
        for (i in 1..20) {
            store.append("long", Turn("$i Round Questions", "This is the answer of the $i round, which is used to sustain a long dialogue history list.", "succeeded"))
        }
        val vm = vm()
        compose.runOnUiThread { vm.openConversation("long") }
        show(vm)

        compose.onNodeWithText("Answers from 20", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("scroll-to-bottom").assertDoesNotExist()

        repeat(3) {
            compose.onNodeWithTag("chat-list").performTouchInput { swipeDown() }
        }
        waitButtonVisible()
        compose.onNodeWithContentDescription("Back to the bottom").assertIsDisplayed().performClick()

        waitButtonGone()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Answers from 20", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Answers from 20", substring = true).assertIsDisplayed()
    }

    @Test
    fun veryLongFinalAnswerScrollsAllTheWayToItsEnd() {
        for (i in 1..5) {
            store.append("tall", Turn("Pre-problem $i", "Front Answer $i", "succeeded"))
        }
        val lines = (1..45).joinToString("\n\n") { "$it long text: Add enough row text to allow the last answer to exceed the height of the entire screen." }
        val finalAnswer = "$lines\n\n End-line Tag - TAIL_END"
        store.append("tall", Turn("Expand long answer", finalAnswer, "succeeded"))

        val vm = vm()
        compose.runOnUiThread { vm.openConversation("tall") }
        show(vm)

        repeat(4) {
            compose.onNodeWithTag("chat-list").performTouchInput { swipeDown() }
        }
        waitButtonVisible()
        compose.onNodeWithTag("scroll-to-bottom").performClick()

        waitButtonGone()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("TAIL_END", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("TAIL_END", substring = true).assertIsDisplayed()
    }

    @Test
    fun activePipShiftsButtonAwayFromBottomEndCorner() {
        for (i in 1..15) {
            store.append("pip", Turn("Historical step $i", "Historical results $i", "succeeded"))
        }
        val shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
        val active = MutableStateFlow<List<String>>(emptyList())
        val screenOpen = MutableStateFlow(false)
        val vm = vm(shownTask, active, screenOpen)
        compose.runOnUiThread {
            vm.openConversation("pip")
            vm.send("Ongoing tasks", Prerequisites.Check(emptyList()))
        }
        // Same service: Tasks are registered in the list of tasks, with the status of the dialogue in which they are being held
        compose.runOnUiThread {
            active.value = listOf("pip")
            shownTask.value = "pip" to TaskState.Running(step = 1, note = "Operating cell phone")
        }
        screenOpen.value = true
        show(vm, reduceMotion = true)

        repeat(3) {
            compose.onNodeWithTag("chat-list").performTouchInput { swipeDown() }
        }
        waitButtonVisible()

        val buttonBounds = compose.onNodeWithTag("scroll-to-bottom").getBoundsInRoot()
        val pipNodes = compose.onAllNodesWithTag("pip-window").fetchSemanticsNodes()
        assertTrue("expected pip-window to be displayed", pipNodes.isNotEmpty())
        val pipBounds = compose.onNodeWithTag("pip-window").getBoundsInRoot()
        assertTrue(
            "expected scroll-to-bottom ($buttonBounds) to stay left of bottom-end pip ($pipBounds)",
            buttonBounds.right <= pipBounds.left || buttonBounds.bottom <= pipBounds.top,
        )
    }
}
