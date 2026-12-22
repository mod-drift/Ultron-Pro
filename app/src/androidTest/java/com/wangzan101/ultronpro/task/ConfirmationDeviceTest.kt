package com.wangzan101.ultronpro.task

import org.junit.Rule
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.DeviceTaskState
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.sh
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.shell.IUltronProShell
import com.wangzan101.ultronpro.task.ScriptedModel
import com.wangzan101.ultronpro.task.TaskService
import android.util.Log
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.task.testTasks
import com.wangzan101.ultronpro.task.TaskEnvironment

/**
 * Real machine test: The script model reports a money-spending operation in the settings of the virtual screen (it is just a report, never actually done; it only requires consent to spend money, and the amount is always included in the report),
 * Check the title, text and "consent" button of the high priority circular, as well as the rejection, consent and automatic rejection of the three tracks.
 * Requires built-in assistant running and ULTRON-PRO Accessibility Service turned on.
 */
@RunWith(AndroidJUnit4::class)
class ConfirmationDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var shell: IUltronProShell
    // The task initiated by the interface is to ask another question about intent before the first tool is called (this is the model when it is not accompanied by lightweight model): fixed to ACT, no script
    private val model = ScriptedModel().apply { intent = "ACT" }
    private var appTask = -1

    @Before
    fun setUp() {
        shell = DeviceSupport.shell()
        DeviceSupport.service()
        sh("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
    }

    @After
    fun tearDown() {
        testTasks.evalHooks.reset()
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        pollUntil(10_000) { DeviceTaskState.busy.value.takeIf { !it } }
        if (appTask >= 0 && shell.topTaskId(Display.DEFAULT_DISPLAY) == appTask) sh("am force-stop $SETTINGS")
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    private fun TaskState.running() = this !is TaskState.Succeeded && this !is TaskState.Failed && this !is TaskState.Cancelled

    private fun awaitState(predicate: (TaskState) -> Boolean): TaskState =
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf(predicate) } ?: error("state never matched: ${DeviceTaskState.state.value}")

    private fun attention(): Notification? = context.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.notification.channelId == TaskService.CHANNEL_ATTENTION && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        ?.notification

    private fun lastToolResult(call: ScriptedModel.Call): String =
        call.messages.last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().single().content

    /** Open settings on virtual screens and declare " bottom line " ; the task is awaiting user approval on return. */
    private fun startAndRequest() {
        TaskService.start(context, "Test confirmation level")
        assertEquals(1, model.awaitCall().number)
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(2, model.awaitCall().number)
        appTask = shell.topTaskId(testTasks.agentDisplayId.value)
        model.feed("request_confirmation", """"action": "order": "target": "content": "Buy test \n": "amount": "25", "app": "$SETTINGS"""")
        awaitState { it is TaskState.WaitingConfirmation }
    }

    @Test
    fun notificationHasApproveDecline() {
        startAndRequest()
        val n = pollUntil(5_000) { attention()?.takeIf { it.actions?.size == 2 } } ?: error("no confirmation notification")
        assertEquals("You agree:", n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.startsWith("Yes ") && "Object: Test Item" in text && "Content: Buy test items, line 2" in text && "Amount: ¥25" in text)
        assertEquals(listOf("Agreed", "I disagree"), n.actions.map { it.title.toString() })
        // The channel is built with high priority; the user or system may be lowered (App cannot be changed) and only below default is required and the actual level is recorded
        assertEquals(TaskService.CHANNEL_ATTENTION, n.channelId)
        val importance = context.getSystemService(NotificationManager::class.java).getNotificationChannel(TaskService.CHANNEL_ATTENTION).importance
        Log.i("ConfirmationDeviceTest", "attention channel importance $importance")
        assertTrue("importance $importance", importance >= NotificationManager.IMPORTANCE_DEFAULT)
        // Only action on the lock screen, without object and content
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        // The generic tip is always meant to be "object." It's about the specific object and the content
        val publicText = n.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(publicText, "Test Item" !in publicText && "Second line" !in publicText)
        // The system notification list also sees these two buttons
        val dump = sh("dumpsys notification --noredact")
        assertTrue("buttons not in dumpsys notification", "Agreed" in dump && "I disagree" in dump)

        // The answer to the old notice doesn't count
        context.startService(Intent(context, TaskService::class.java).setAction(TaskService.ACTION_APPROVE)
            .putExtra(ConfirmationNotifier.EXTRA_REQUEST, 12345))
        Thread.sleep(1_000)
        assertTrue(DeviceTaskState.state.value.toString(), DeviceTaskState.state.value is TaskState.WaitingConfirmation)

        TaskService.decline(context, ConfirmationNotifier.requestKey(DeviceTaskState.state.value as TaskState.WaitingConfirmation))
        val result = lastToolResult(model.awaitCall())
        assertTrue(result, "confirmation_declined" in result)
        assertEquals(true, pollUntil(3_000) { if (attention() == null) true else null })
        model.feed("end_not_done", """"message": "The user didn't agree to the order, did not do this"""")
        val end = pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        assertTrue(end.toString(), end is TaskState.Failed && "User did not agree to the order" in end.reason)
    }

    @Test
    fun approveButtonAnswersTheLoop() {
        startAndRequest()
        val n = pollUntil(5_000) { attention()?.takeIf { it.actions?.size == 2 } } ?: error("no confirmation notification")
        // Intent from the consent button on the notice
        n.actions.first { it.title.toString() == "Agreed" }.actionIntent.send()
        val result = lastToolResult(model.awaitCall())
        assertTrue(result, "\"approved\":true" in result)
        assertTrue(DeviceTaskState.state.value.toString(), DeviceTaskState.state.value !is TaskState.WaitingConfirmation)
        // Not really after consent: it's over
        model.feed("end_not_done", """"message": "Turn it over"""")
        pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
    }

    @Test
    fun evalAutoDeclineSkipsTheUser() {
        testTasks.evalHooks.autoDecideConfirmation = { false }
        TaskService.start(context, "Test confirmation level")
        assertEquals(1, model.awaitCall().number)
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""")
        assertEquals(2, model.awaitCall().number)
        appTask = shell.topTaskId(testTasks.agentDisplayId.value)
        model.feed("request_confirmation", """"action": "send", "target": "Type", "Tashk3KT": "Tash": "Tick4KT": "25", "app": "$SETTINGS"""")
        val result = lastToolResult(model.awaitCall())
        assertTrue(result, "confirmation_declined" in result)
        model.feed("end_not_done", """"message": "No consent"""")
        val end = pollUntil(15_000) { DeviceTaskState.state.value.takeIf { !it.running() } }
        assertTrue(end.toString(), end is TaskState.Failed)
    }

    /** After the second declaration, the first notification of his "consent" button does not count. */
    @Test
    fun firstNotificationCannotApproveSecondRequest() {
        startAndRequest()
        val first = pollUntil(5_000) { attention()?.takeIf { it.actions?.size == 2 } } ?: error("no confirmation notification")
        val firstApprove = first.actions.first { it.title.toString() == "Agreed" }.actionIntent
        TaskService.decline(context, ConfirmationNotifier.requestKey(DeviceTaskState.state.value as TaskState.WaitingConfirmation))
        assertTrue(lastToolResult(model.awaitCall()).contains("confirmation_declined"))
        // A new type of action is declared again
        model.feed("request_confirmation", """♪ "action": "submit": "target": "content": "Turn test": "amount": "amount": "25", "app": "$SETTINGS"""")
        awaitState { it is TaskState.WaitingConfirmation && it.request.action.name == "submit" }
        pollUntil(5_000) { attention()?.takeIf { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() == "You agree: submit" } }
        runCatching { firstApprove.send() } // The old buttons may have been disabled, and they're also counted as being disabled
        Thread.sleep(1_500)
        assertTrue(DeviceTaskState.state.value.toString(), DeviceTaskState.state.value is TaskState.WaitingConfirmation)
    }
}

