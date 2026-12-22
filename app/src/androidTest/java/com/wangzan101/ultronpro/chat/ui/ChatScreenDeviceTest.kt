package com.wangzan101.ultronpro.chat.ui

import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.DeviceTaskState
import android.app.UiAutomation
import kotlinx.coroutines.runBlocking
import com.wangzan101.ultronpro.cap.sandbox.ShareExporter
import com.wangzan101.ultronpro.cap.sandbox.SandboxState
import com.wangzan101.ultronpro.cap.sandbox.SandboxDirs
import com.wangzan101.ultronpro.cap.sandbox.WorkspaceKey
import com.wangzan101.ultronpro.core.cap.sandbox.SandboxStatus
import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.model.Usage
import com.wangzan101.ultronpro.core.model.usage.UsagePurpose
import com.wangzan101.ultronpro.core.model.usage.UsageSink
import com.wangzan101.ultronpro.core.model.usage.UsageSource
import com.wangzan101.ultronpro.core.model.usage.metered
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.chat.KeptFiles
import androidx.compose.ui.test.onAllNodesWithContentDescription
import android.net.Uri
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import com.wangzan101.ultronpro.ui.viewer.FileViewerActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.sh
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.task.ScriptedModel
import com.wangzan101.ultronpro.task.TaskService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import com.wangzan101.ultronpro.task.testTasks
import com.wangzan101.ultronpro.task.TaskEnvironment
import com.wangzan101.ultronpro.settings.ui.models.use
import com.wangzan101.ultronpro.ui.MainActivity
import com.wangzan101.ultronpro.ui.typeAndSend

/**
 * Walk through the dialogue page on a real machine: open the settings of the script model on the virtual screen, check the steps, small windows (fold, expand, drag, automatically expand when needed) and result cards,
 * A chart is taken at each stage to the external file directory of App (and manually viewed by the developer adbKK3KT).
 * Requires built-in assistant running and ULTRON-PRO Accessibility Service turned on.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    // Tasks initiated from the interface are asked for additional intent before the first action; a fixed answer is "to operate" and each question in the script is a step in the cycle itself
    private val model = ScriptedModel().apply { intent = "ACT" }
    private val vm get() = (context.applicationContext as UltronProApp).chat
    private val anyway = Prerequisites.Check(emptyList())

    @Before
    fun setUp() {
        DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
        File(context.getExternalFilesDir(null), "shots").mkdirs()
        // The interface status is shared throughout the process: when the last test is finished, the new dialogue is replaced, before it ends
        DeviceTaskState.runs.value.forEach { it.cancel() }
        pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } }
        // The dialogue page also hangs on the end state of the last conversation, and newConversation will be treated as "kick" not executed: when it returns to its free time and confirms that it really is empty
        assertNotNull("composer never went idle", pollUntil(20_000) { true.takeIf { !vm.busy() } })
        compose.runOnUiThread { vm.newConversation() }
        compose.waitForIdle()
        assertTrue("not a fresh conversation: ${vm.ui.value.exchanges}", vm.ui.value.exchanges.isEmpty())
    }

    @After
    fun tearDown() {
        DeviceTaskState.runs.value.forEach { it.cancel() }
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { !it.active() } }
        pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } }
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun TaskState.active() = this !is TaskState.Succeeded && this !is TaskState.Failed && this !is TaskState.Cancelled && this != TaskState.Idle

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(400)
        compose.waitForIdle()
        // Default UiAutomation will suppress other barrier-free services, and ULTRON-PRO services will be disconnected
        val bmp = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot()
        File(context.getExternalFilesDir(null), "shots/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The line of the activity in dumpsys that is in the foreground at the moment. */
    private fun topResumed(dump: String): String? =
        dump.lineSequence().firstOrNull { it.contains("topResumedActivity") || it.contains("mResumedActivity") }

    /** The one at the front desk. Activity Is it Ben? App It's... [cls](dumpsys It says "The name of the package."/.Relative class name)。 */
    private fun onTop(cls: Class<*>): Boolean {
        val line = topResumed(sh("dumpsys activity activities")) ?: return false
        val short = "${context.packageName}/" + cls.name.removePrefix(context.packageName)
        return line.contains("$short ") || line.contains("${context.packageName}/${cls.name} ")
    }

    /**
     * Open a sub-dialogue opened by the front desk to dispatch jobs and cut through it: after chatting to the front desk, the words typed in the top-level dialogue are first handed to the front desk (real model) before dispatching;
     * What is tested here is how to draw the task itself in the dialogue page (steps, small windows, results, usage, parallelism). You need to type in the sub-dialogue, and the words are directly handed over to the task and returned by the script model.
     * The sub-dialogue mark is written in another store: its foreground dialogue has never been saved, and the sub-dialogue is entered into the dialogue list as usual (the same as the foreground dialogue is not saved after restarting).
     */
    private fun openTaskConversation(): String {
        val id = ConversationStore.shared(context).newConversation()
        ConversationStore(context).setDeskParent(id, "desk-test-parent-$id")
        compose.runOnUiThread { vm.openConversation(id) }
        compose.waitUntil(5_000) { vm.ui.value.conversationId == id }
        compose.waitForIdle()
        return id
    }

    private fun awaitState(predicate: (TaskState) -> Boolean): TaskState =
        pollUntil(15_000) { DeviceTaskState.state.value.takeIf(predicate) } ?: error("state never matched: ${DeviceTaskState.state.value}")

    @Test
    fun titleShowsLiveAndCompletedConversationUsage() {
        val counted = object : ChatModel by model {
            override val name = "fixture"
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                if (tools.isEmpty()) return ModelReply(listOf(Part.Text("OK")), StopReason.EndTurn, Usage(0, 0))
                return model.complete(system, messages, tools).copy(usage = Usage(1_000, 120, 800))
            }
        }.metered(UsageSource("fixture", "Fixture", "fixture", UsagePurpose.Main), UsageSink { _, _ -> })
        testTasks.modelFactory = { _, _ -> counted }

        fun open() = compose.onNodeWithTag("chat-usage-title").performClick()
        fun waitFor(text: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        fun close() = compose.onNodeWithTag("close-conversation-usage").performClick()
        // The user's configured start page can be Personal or onboarding. Open this chat via its normal entry point.
        // The mission was measured: sent in the sub-dialogue sent from the front desk, and the word was given directly to the mission (see openTaskConversation)
        val id = ConversationStore.shared(context).newConversation()
        ConversationStore(context).setDeskParent(id, "desk-test-parent-$id")
        compose.runOnUiThread {
            val intent = android.content.Intent(compose.activity.intent).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, id)
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(compose.activity, intent)
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("chat-usage-title").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { assertTrue(vm.send("Hello", anyway)) }
        model.awaitCall()
        open()
        waitFor("Last Master Model Request")
        compose.onNodeWithText("System Hints and Tool Definitions").assertExists()
        model.answer("Hello.")
        waitFor("This conversation is all about 1.1K Token")
        compose.onNodeWithText("80%").assertExists()
        close()
        compose.waitUntil(15_000) { !vm.busy() }
        compose.onNodeWithText("80%").assertDoesNotExist()
        compose.runOnUiThread { assertTrue(vm.send("Ask again", anyway)) }
        model.awaitCall()
        model.answer("Okay.")
        compose.waitUntil(15_000) { !vm.busy() }
        open()
        waitFor("This conversation is all about 2.2K Token")
        compose.onNodeWithText("80%").assertExists()
        close()
        compose.runOnUiThread { vm.newConversation() }
        open()
        waitFor("This Dialogue is 0 Token")
        compose.onNodeWithText("The composition of the request is not yet recorded.").assertExists()
    }

    @Test
    fun runsTaskWithStepsPipAndResult() {
        shot("01-idle")

        openTaskConversation()
        compose.typeAndSend("Open settings to see batteries")
        if (vm.ui.value.blocked != null) {
            // This phone is not a model, so we'll cut a hint off and run through the script model
            shot("02-blocked")
            // The word interface in the input box will not be removed from the check directly to the interface state; the entry box is not editable after the start of the task, so clear first
            compose.onNode(hasSetTextAction()).performTextClearance()
            compose.runOnUiThread { vm.dismissBlocked(); assertTrue(vm.send("Open settings to see batteries", anyway)) }
        }

        assertEquals(1, model.awaitCall().number)
        model.feed("phone_launch_app", """♪ "package": "$SETTINGS", "reason": "Set the system set first" ♪""")
        assertEquals(2, model.awaitCall().number)
        model.feed("phone_observe", """♪ "reason": "Look what's set on the front page" ♪""")
        assertEquals(3, model.awaitCall().number)
        assertNotNull(pollUntil(5_000) { DeviceTaskState.frames.value })
        // While running, it was a mission card (the same as the one sent by the front desk): this step is in the second line, and it goes on to list what has been done and to read and write where it has been
        compose.waitUntil(5_000) { compose.onAllNodesWithText("I saw the settings").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("s0").assertExists()
        // The column that can hold the talking machine down shows the voice as grey, otherwise it's typed; both mean "we can add it at this time."
        compose.onNode(hasText(ChatCopy.placeholder(ComposerMode.Busy, hasHistory = true)) or
            hasText(ChatCopy.voicePlaceholder(ComposerMode.Busy), substring = true)).assertExists()
        assertTrue(vm.ui.value.pip.visible)
        shot("03-running-collapsed")

        compose.onNodeWithContentDescription("Virtual screen for ULTRON-PRO").performClick()
        compose.waitForIdle()
        assertTrue(vm.ui.value.pip.expanded)
        shot("04-running-expanded")
        compose.onNodeWithContentDescription("Put it away").performClick()
        compose.waitForIdle()

        // Small windows are normally at the bottom right corner (up the input bar): to the left top, to the top left corner should be sucked
        val d = context.resources.displayMetrics.density
        val pip = compose.onNodeWithContentDescription("Virtual screen for ULTRON-PRO").fetchSemanticsNode().boundsInWindow
        val x = pip.center.x
        val y = pip.center.y
        sh("input swipe ${x.toInt()} ${y.toInt()} ${(x - 250 * d).toInt()} ${(y - 300 * d).toInt()} 120")
        compose.waitForIdle()
        val moved = compose.onNodeWithContentDescription("Virtual screen for ULTRON-PRO").fetchSemanticsNode().boundsInWindow
        assertTrue("pip did not move up-left: $pip -> $moved", moved.center.x < x && moved.center.y < y)
        shot("05-dragged")

        model.feed("hand_to_user", """"reason": "captcha"; "message": "Setprint" in the settings, which you have to handle."""")
        awaitState { it is TaskState.WaitingTakeover }
        compose.waitForIdle()
        assertTrue(vm.ui.value.pip.expanded)
        // The thing you're supposed to deal with is in the card: taking over the name of the piece with it
        compose.onNodeWithText("You're taking over", substring = true).assertExists()
        shot("06-takeover")

        // The small windows and masks that were spread covered the conversation card: close the buttons and click the buttons on the card
        compose.onNodeWithContentDescription("Put it away").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cancel Task").performClick()
        awaitState { it == TaskState.Cancelled }
        // The card was stopped and the line "name canceled" was replaced by a line in the gray piece below
        compose.onNodeWithText("Canceled", substring = true).assertExists()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("I've stopped. I've done these before", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("06b-stopped-summary")

        // Next thing you know, the service might be closing up and the interface would have to wait until it was finished
        compose.runOnUiThread { assertTrue(vm.send("What's the battery in the settings?", anyway)) }
        model.awaitCall() // The call number of the script model goes to the previous task and goes down
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""", say = "Open Settings")
        model.awaitCall()
        model.answer("Script presentation: Battery information is in Setup Cell.")
        awaitState { it is TaskState.Succeeded }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithContentDescription("Source", substring = true).fetchSemanticsNodes().isNotEmpty())
        // The cancelled item and the completed item are in one line, each with a "see process"
        assertEquals(2, compose.onAllNodesWithText("View Process", substring = true).fetchSemanticsNodes().size)
        shot("07-done")

        // Sidebar: Open dot "menu" (return to system when the sidebar closes and is no longer considered open); sidebars are left with only main lines: search, project, recent conversation, settings
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer").assertIsDisplayed()
        compose.onNodeWithTag("drawer-search").assertIsDisplayed()
        compose.onNodeWithText("Item").assertIsDisplayed()
        compose.onNodeWithText("Most recently").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertIsDisplayed()
        shot("08-drawer")
    }

    @Test
    fun sentTurnIsVisibleAtTheTailOfALongConversation() {
        val store = ConversationStore(context)
        val id = store.newConversation()
        repeat(30) { i ->
            store.append(id, Turn("Old problem $i", "Old answer $i\n" + "This is a historical content that is used to sustain the long conversation.\n".repeat(8), "succeeded"), emptyList())
        }
        compose.runOnUiThread { vm.openConversation(id) }
        compose.waitUntil(5_000) { vm.ui.value.conversationId == id && vm.ui.value.exchanges.size == 30 }
        compose.waitForIdle()

        val message = "The new round just sent must be displayed directly"
        compose.runOnUiThread { assertTrue(vm.send(message, anyway)) }
        compose.waitUntil(5_000) { vm.ui.value.exchanges.size == 31 }
        // It is only new lines that can't return to assertExists: that are already in existence and left behind by old layout lines.
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    /** Attachment buttons only appear when the sandbox is not " not supported by this device " (uninstalled, in-progress, broken, capable of being installed and repaired). */
    @Test
    fun attachButtonHiddenOnlyWhenSandboxUnsupported() {
        val unsupported = SandboxState.get(context).status.value is SandboxStatus.Unsupported
        compose.waitForIdle()
        val nodes = compose.onAllNodesWithContentDescription("Add Attachment").fetchSemanticsNodes()
        assertEquals("sandbox unsupported=$unsupported", !unsupported, nodes.isNotEmpty())
    }

    /** The file card displays the name and size; click on the text file to enter the view page in the App (no longer leaving it to the system to select the App), you can see the file content and return to the dialog. */
    @Test
    fun fileCardOpens() {
        val ws = SandboxDirs(context).workspace(WorkspaceKey.Conversation("card-device-test")).apply { mkdirs() }
        val f = File(ws, "card.txt").apply { writeText("hello") }
        val name = "ultronpro-card-${System.currentTimeMillis()}.txt"
        val card = runBlocking { com.wangzan101.ultronpro.cap.sandbox.AndroidFdSys.gate.openRead(ws, f.name).use { ShareExporter(context).export(it, name) } }
        val store = ConversationStore(context)
        val id = store.newConversation()
        store.append(id, Turn("Export", "Okay", "succeeded"), listOf(card))
        try {
            compose.runOnUiThread { vm.openConversation(id) }
            compose.onNodeWithText(card.name).assertExists()
            compose.onNodeWithText(card.name).performClick()
            val shown = pollUntil(5_000) { true.takeIf { onTop(FileViewerActivity::class.java) } }
            assertNotNull("file viewer did not open: ${topResumed(sh("dumpsys activity activities"))}", shown)
            // The view page is another Activity, but the dialogue page is in the same process, and its interface is also found here: the name is on the top column and the content is as it is
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer.text").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("hello", substring = true, useUnmergedTree = true).assertIsDisplayed()
            shot("file-viewer")
            sh("input keyevent KEYCODE_BACK")
            val back = pollUntil(5_000) { true.takeIf { onTop(MainActivity::class.java) } }
            assertNotNull("back did not return to the chat page", back)
        } finally {
            context.contentResolver.delete(Uri.parse(card.uri), null, null)
            ws.deleteRecursively()
        }
    }

    @Test
    fun branchFileCardOpensAfterDeletingTheOriginalChat() {
        val app = context.applicationContext as UltronProApp
        val store = app.conversations
        val source = store.newConversation()
        val workspace = SandboxDirs(context).workspace(WorkspaceKey.Conversation(source)).apply { mkdirs() }
        val text = "Document body in branch"
        val file = File(workspace, "report.txt").apply { writeText(text) }
        var branch: String? = null
        try {
            val card = runBlocking {
                com.wangzan101.ultronpro.cap.sandbox.AndroidFdSys.gate.openRead(workspace, file.name).use {
                    KeptFiles.keep(context, source, it, file.name)
                }
            }
            store.append(source, Turn("Generate Report", "Generated report", "succeeded"), listOf(card))
            store.setTitle(source, "Dialogue on the original report")
            compose.runOnUiThread { vm.openConversation(source) }
            compose.onNodeWithText("Generated report").performTouchInput { longClick() }
            compose.onNodeWithTag("message-menu-branch").performClick()
            compose.waitUntil(10_000) { vm.ui.value.conversationId?.let { it != source } == true }
            branch = requireNotNull(vm.ui.value.conversationId)

            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNode(hasTestTag("conversation-row") and hasText("Dialogue on the original report")).performTouchInput { longClick() }
            compose.onNodeWithTag("drawer-menu-delete").performClick()
            compose.onNodeWithTag("confirm-delete-conversation").performClick()
            compose.waitUntil(10_000) { !store.exists(source) }
            compose.onNode(hasTestTag("conversation-row") and hasText("Dialogue on the original report")).performClick()
            compose.onNodeWithText(card.name).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithTag("viewer.text").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(text, substring = true, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            if (onTop(FileViewerActivity::class.java)) sh("input keyevent KEYCODE_BACK")
            runBlocking {
                if (store.exists(source)) app.conversationDeleter.delete(source)
                branch?.let { app.conversationDeleter.delete(it) }
            }
        }
    }

    /** Two conversations run one task each, with a small dot on the menu and another in the sidebar "in progress " to cut through. */
    @Test
    fun otherTaskChipSwitches() {
        val models = listOf(ScriptedModel().apply { intent = "ACT" }, ScriptedModel().apply { intent = "ACT" })
        // The model factory is not only operational: the new dialogue starts with a different title, which is not always available
        // Change to the first task, you really asked the first one before you asked the first one, and then you gave the second one
        val firstStarted = AtomicBoolean(false)
        testTasks.modelFactory = { _, _ -> if (firstStarted.get()) models[1] else models[0] }
        try {
            val first = openTaskConversation()
            compose.runOnUiThread { assertTrue(vm.send("First assignment", anyway)) }
            assertEquals(1, models[0].awaitCall().number)
            firstStarted.set(true)
            val second = openTaskConversation()
            compose.runOnUiThread { assertTrue(vm.send("Second assignment", anyway)) }
            assertEquals(1, models[1].awaitCall().number)
            assertTrue(first != second)

            compose.onNodeWithContentDescription("Menu").performClick()
            compose.waitForIdle()
            // "In progress" is both the sub-heading and the sub-word below the line of the dialogue: separate by location - the heading is above and the following line (the title and the sub-word is combined in a single point that allows a point to be used)
            val inDrawer = hasAnyAncestor(hasTestTag("drawer"))
            val other = compose.onNode(hasText("First assignment") and hasText("Ongoing") and inDrawer)
            other.assertIsDisplayed()
            val header = compose.onNode(hasText("Ongoing") and !hasText("First assignment") and inDrawer)
            header.assertIsDisplayed()
            val headerTop = header.fetchSemanticsNode().boundsInWindow.top
            val otherTop = other.fetchSemanticsNode().boundsInWindow.top
            assertTrue("running entry not under the Ongoing header: $headerTop vs $otherTop", otherTop > headerTop)
            other.performClick()
            compose.waitForIdle()
            assertEquals(first, vm.ui.value.conversationId)
            assertEquals("First assignment", vm.ui.value.exchanges.last().goal)
            shot("parallel-drawer")

            models.forEach { it.answer("done") }
            assertNotNull(pollUntil(20_000) { DeviceTaskState.busy.value.takeIf { !it } })
        } finally {
            DeviceTaskState.runs.value.forEach { it.cancel() }
            pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } }
        }
    }
}
