package com.wangzan101.ultronpro.task.ui

import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.DeviceTaskState
import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.UltronProApp
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.SETTINGS
import com.wangzan101.ultronpro.cap.phone.a11y.DeviceSupport.pollUntil
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.task.ScriptedModel
import com.wangzan101.ultronpro.task.TaskService
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.ultronpro.task.testTasks
import com.wangzan101.ultronpro.task.TaskEnvironment
import com.wangzan101.ultronpro.ui.MainActivity

/**
 * The real machine: Script models run a 3 step mission (open settings, watch screens, deliver results) and click on the result card to "see process" and "see process"
 * There should be 3 lines on the timeline. Click on the line with the image to see the thumbnail at that time. Requires built-in Assistant running and ULTRON-PRO Accessibility Services turned on.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RunTimelineDeviceTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val model = ScriptedModel()
    private val vm get() = (context.applicationContext as UltronProApp).chat

    @Before
    fun setUp() {
        DeviceSupport.shell()
        DeviceSupport.service()
        testTasks.modelFactory = { _, _ -> model }
        testTasks.lightModelFactory = { _, _ -> null }
        testTasks.visionModelFactory = { _, _ -> null }
        compose.runOnUiThread { vm.newConversation() }
    }

    @After
    fun tearDown() {
        TaskService.cancel(context)
        pollUntil(10_000) { DeviceTaskState.state.value.takeIf { it is TaskState.Succeeded || it is TaskState.Failed || it == TaskState.Cancelled || it == TaskState.Idle } }
        testTasks.modelFactory = TaskEnvironment.defaultModelFactory
        testTasks.lightModelFactory = TaskEnvironment.defaultLightModelFactory
        testTasks.visionModelFactory = TaskEnvironment.defaultVisionModelFactory
    }

    @Test
    fun opensFromTaskCard() {
        compose.runOnUiThread { assertTrue(vm.send("Sets what's on the front page", Prerequisites.Check(emptyList()))) }
        model.awaitCall()
        model.feed("phone_launch_app", """{"package":"$SETTINGS"}""", say = "Open the system settings first")
        model.awaitCall()
        model.feed("phone_observe", say = "Look at the setting of the front page")
        model.awaitCall()
        model.answer("Script presentation: Sets the first page with a network, batteries, etc.")
        assertNotNull(pollUntil(15_000) { DeviceTaskState.state.value as? TaskState.Succeeded })
        assertNotNull(pollUntil(15_000) { DeviceTaskState.busy.value.takeIf { !it } })

        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("View Process").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("View Process").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("1 Step").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("3 steps").assertExists()
        for (n in 1..3) compose.onNodeWithText("$n Step").assertExists()
        compose.onNodeWithText("4 Step").assertDoesNotExist()
        compose.onNodeWithText("It's done").assertExists()

        // The scene followed the steps: a little bit of the "Look at the Setup Home" showed, a little bit of the drop
        val shots = hasContentDescription("The image", substring = true)
        compose.onAllNodes(shots).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onNodeWithText("2 Step").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(shots).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("2 Step").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(shots).fetchSemanticsNodes().isEmpty() }
    }
}
