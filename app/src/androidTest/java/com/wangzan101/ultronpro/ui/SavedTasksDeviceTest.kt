package com.wangzan101.ultronpro.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import com.wangzan101.ultronpro.chat.ui.ChatScreen
import com.wangzan101.ultronpro.chat.ui.ChatViewModel
import com.wangzan101.ultronpro.chat.ui.TaskActions
import com.wangzan101.ultronpro.chat.ui.draft
import com.wangzan101.ultronpro.settings.ui.models.use
import com.wangzan101.ultronpro.chat.ui.AttachCopy
import com.wangzan101.ultronpro.task.ui.RecommendedTasksScreen

@RunWith(AndroidJUnit4::class)
class SavedTasksDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "saved-tasks-test-${UUID.randomUUID()}").apply { mkdirs() }
    private val taskFile = File(directory, "tasks.json")
    private val tasks = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
    private val conversations = ConversationStore(File(directory, "chats"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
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

    @After fun cleanUp() { scope.cancel(); directory.deleteRecursively() }

    /** Switching back and forth between the chat screen and the common task page in the same use case: Compose test rules only allow setContent once, so only one host is hung and page changing depends on the state. */
    private var page by mutableStateOf<(@Composable () -> Unit)?>(null)
    private var hosted = false

    private fun host(content: @Composable () -> Unit) {
        compose.runOnUiThread { page = content }
        if (!hosted) {
            hosted = true
            compose.setContent { page?.invoke() }
        }
        compose.waitForIdle()
    }

    /** Common tasks in the dialogue: Enter the entry column + to use the "common tasks" (an empty dialogue page rotates an idea for App, not a common task). */
    private fun pickInChat(title: String) {
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(title).performScrollTo().performClick()
    }

    private fun show(): ChatViewModel {
        val vm = ChatViewModel(scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None),
            // Same as in applications: enter a column with "+" when the device supports attachments, and the usual tasks are in its panel
            actions, conversations, sandboxReady = MutableStateFlow(true),
            io = Dispatchers.Main.immediate)
        compose.runOnUiThread { vm.openConversation("history") }
        host {
            ChatScreen(vm, Prerequisites.Check(emptyList()), MutableStateFlow<Bitmap?>(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = tasks)
        }
        return vm
    }

    /** On the common task page, click a prompt word to give it to open a new conversation; management use cases directly combine this screen. */
    private val used = mutableListOf<String>()
    private fun showSavedTasks() = host { RecommendedTasksScreen(tasks, onBack = {}, onUse = { used += it }) }

    @Test fun saveHistoryEditAndReuseWithoutSendingOrLosingDraft() {
        val prompt = "Opens the browser, searchs the Japanese-language 50-sound learning materials, and organizes three practice methods for beginners."
        val original = Turn("> [Quoting your earlier reply]\n> Learn 50 sounds and practice words.\n\n$prompt", "Learning materials have been assembled.", "succeeded")
        conversations.append("history", original)
        val historyBefore = conversations.turns("history")
        show()
        compose.onNodeWithText("Learning materials have been assembled.").performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").assertDoesNotExist()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(prompt).performTouchInput { longClick() }
        compose.onNodeWithTag("message-menu-save-task").performClick()
        compose.onNodeWithTag("saved-task-prompt").assert(hasText(prompt))
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Introduction to Japanese")
        snapshot("save")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertEquals(historyBefore, conversations.turns("history"))

        showSavedTasks()
        snapshot("list")
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("Introduction to Japanese").performClick()
        val edited = "$prompt\n attaches a link to the source."
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement(edited)
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.single().prompt == edited }
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertTrue(started.isEmpty())
    }

    /** Normally, when you click on one, you will hand over its prompt word (for opening a new conversation). If there are any blanks that need to be filled in, please fill them in before handing them over; do not send it, and do not change this task. */
    @Test fun tappingTaskHandsPromptToNewChat() {
        tasks.add("Collapse Downloaded Files", "View the download directory and sort a list by type of document.")
        tasks.add("- The price", "I'll compare the price of the treasure hunt with the price of the }commodity}", fillIn = true)
        showSavedTasks()
        compose.onNodeWithText("Collapse Downloaded Files").performClick()
        assertEquals(listOf("View the download directory and sort a list by type of document."), used)
        compose.onNodeWithText("- The price").performClick()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("Headphones")
        compose.onNodeWithTag("task-fill-apply").performClick()
        assertEquals("I'll compare the price of the headphones with the price of the treasure hunt and the King's", used.last())
        assertTrue(started.isEmpty())
    }

    /** Only names and arrows are used in settings; minus sign is displayed by click "editor" and deleted by click. */
    @Test fun settingsListDeletesOnlyInEditMode() {
        tasks.add("Collapse Downloaded Files", "View the download directory and sort a list by type of document.")
        host { RecommendedTasksScreen(tasks, onBack = {}) }
        compose.onNodeWithText("Collapse Downloaded Files").assertExists()
        compose.onNodeWithTag("recommendations-minus").assertDoesNotExist()
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithTag("recommendations-edit-mode").assertDoesNotExist()
        assertTrue(started.isEmpty())
    }

    @Test fun manuallyCreateValidateCancelAndDelete() {
        showSavedTasks()
        compose.onNodeWithText("Add common task").performClick()
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Please fill in the title").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Please fill in the title").assertExists()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Collapse Downloaded Files")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("View the download directory and sort a list by type of document.")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        compose.onNodeWithTag("recommendations-edit-mode").performClick()
        compose.onNodeWithText("Collapse Downloaded Files").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Canceled Changes")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Collapse Downloaded Files").assertExists()
        compose.onNodeWithTag("recommendations-minus").performClick()
        compose.onNodeWithTag("recommendations-delete").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.isEmpty() }
        compose.onNodeWithText("No common task yet").assertExists()
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { listOf("Don't recover" to "Default content") } }
        assertTrue(reopened.tasks.value.isEmpty())
        assertTrue(started.isEmpty())
    }


    @OptIn(ExperimentalTestApi::class)
    @Test fun insertFieldsAndReuseForPurchasingLearningAndRepairs() {
        showSavedTasks()
        compose.onNodeWithText("Add common task").performClick()
        compose.onNodeWithTag("saved-task-title").performTextReplacement("Collating Communications Needs")
        compose.onNodeWithTag("saved-task-prompt").performTextReplacement("View Test Contacts")
        compose.onNodeWithTag("saved-task-prompt").performTextInputSelection(androidx.compose.ui.text.TextRange(2, 7))
        for ((name, suffix) in listOf("Other Organiser" to "Yes", "Time frame" to "Messages, sort them out", "Concerns" to "。")) {
            compose.onNodeWithTag("task-field-add").performScrollTo().performClick()
            compose.onNodeWithTag("task-field-insert").assertIsNotEnabled()
            compose.onNodeWithTag("task-field-name").performTextReplacement(name)
            compose.onNodeWithTag("task-field-insert").performClick()
            compose.onNodeWithTag("saved-task-prompt").performTextInput(suffix)
        }
        val template = "Check for information on {{contact}}in {time frame} and sort out {concerns}."
        // Filling in the edit box to show only names without brackets; still the template with brackets (check below) is saved
        compose.onNodeWithTag("saved-task-prompt").assert(hasText("Check the contact's time-frame and organize the attention."))
        snapshot("template-editor")
        compose.onNodeWithTag("recommendations-save").performClick()
        compose.waitUntil(5_000) { tasks.tasks.value.size == 1 }
        assertTrue(tasks.tasks.value.single().fillIn)
        show()
        pickInChat("Collating Communications Needs")
        compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("")

        var previous = ""
        val scenarios = listOf(
            listOf("Test procurement", "For three days", "Size, quantity and delivery period"),
            listOf("Japanese-language study group", "Today", "50-sound memory method"),
            listOf("Master maintenance", "This week", "Fault, address and doortime"),
        )
        for ((index, values) in scenarios.withIndex()) {
            pickInChat("Collating Communications Needs")
            compose.onNodeWithTag("task-fill-0").assert(hasText(""))
            compose.onNodeWithTag("task-fill-apply").assertIsNotEnabled()
            values.forEachIndexed { i, value -> compose.onNodeWithTag("task-fill-$i").performTextReplacement(value) }
            if (index == 0) snapshot("template-form")
            compose.onNodeWithTag("task-fill-apply").performClick()
            if (previous.isNotEmpty()) {
                compose.onNodeWithTag("composer-field").assertTextEquals(previous)
                compose.onNodeWithTag("confirm-replace-draft").performClick()
            }
            previous = "Check for ${values[0]} in ${values[1]} and sort out ${values[2]}."
            compose.onNodeWithTag("composer-field").assertTextEquals(previous)
            if (index == 0) snapshot("template-filled")
        }
        assertEquals(template, tasks.tasks.value.single().prompt)
        val reopened = RecommendedTaskStore(taskFile).also { it.ensureLoaded { emptyList() } }
        assertEquals(tasks.tasks.value, reopened.tasks.value)
        assertFalse(taskFile.readText().contains("Test procurement"))
        assertTrue(started.isEmpty())
    }

    @Test fun homeTemplatesProtectDraftAndLegacyBracesStayLiteral() {
        tasks.add("Normal Text", "Keep { content} as it is")
        tasks.add("Learning methods", "Search {the subject}, sort out the practice method for {the theme}.", fillIn = true)
        show()
        pickInChat("Normal Text")
        compose.onNodeWithTag("composer-field").assertTextEquals("Keep { content} as it is")
        compose.onNodeWithTag("task-fill-apply").assertDoesNotExist()
        pickInChat("Learning methods")
        compose.onNodeWithTag("task-fill-1").assertDoesNotExist()
        compose.onNodeWithTag("task-fill-0").performTextReplacement("Japanese 50")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("Keep { content} as it is")
        pickInChat("Learning methods")
        compose.onNodeWithTag("task-fill-0").performTextReplacement("Japanese 50")
        compose.onNodeWithTag("task-fill-apply").performClick()
        compose.onNodeWithTag("confirm-replace-draft").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals("Search for Japanese-50 and organize the practice of Japanese-50.")
        assertTrue(started.isEmpty())
    }

    private fun snapshot(name: String) {
        compose.waitForIdle()
        // Window-manager dialog animations are outside Compose idling. Capture the settled window.
        android.os.SystemClock.sleep(800)
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(context.getExternalFilesDir(null), "saved-task-$name-${bitmap.width}.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
