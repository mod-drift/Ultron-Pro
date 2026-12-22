package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithContentDescription
import android.graphics.Bitmap
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.settings.RecommendedTaskStore
import com.wangzan101.ultronpro.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** The empty input box can be filled with recommended tasks directly; when there is a draft, it will only ask if it is accidentally touched, and it will be replaced after clear confirmation. */
@RunWith(AndroidJUnit4::class)
class ChatRecommendationTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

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

    private fun show(runtime: Boolean = true) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ConversationStore(File(context.cacheDir, "chat-recommendation-test-" + UUID.randomUUID()))
        val recommendations = RecommendedTaskStore(File(context.cacheDir, "recommendations-" + UUID.randomUUID()))
        recommendations.ensureLoaded { ChatCopy.recommendationSeeds() }
        val vm = ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            // Same as in applications: enter a column with "+" when the device supports attachments and recommends tasks to be placed in its panel
            sandboxReady = MutableStateFlow(runtime),
        )
        compose.setContent {
            ChatScreen(
                vm, Prerequisites.Check(emptyList()), MutableStateFlow<Bitmap?>(null), MutableStateFlow(false),
                reduceMotion = true, onOpenDrawer = {}, openSettings = {}, recommendations = recommendations,
            )
        }
        compose.waitForIdle()
    }

    /** Suggested tasks to be placed on the " Frequent Job " page of the input bar "+ " panel (a random App idea rotated on a blank page, not measured): Enter the one. */
    private fun pickFirstRecommendation(recommendation: ChatCopy.Example) {
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(recommendation.title).performScrollTo().performClick()
    }

    /** Cell phones that do not support the operating environment also have +: cannot attach pictures and files, and write a message why; common tasks are used. */
    @Test fun plusWithoutRuntimeKeepsEverythingButAttachments() {
        show(runtime = false)
        compose.onNodeWithContentDescription(AttachCopy.ADD).performClick()
        listOf("plus-camera", "plus-album", "plus-files").forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
        compose.onNodeWithTag("plus-clipboard").assertExists()
        compose.onNodeWithTag("plus-no-attach").assertExists()
        val recommendation = ChatCopy.examples.first()
        compose.onNodeWithTag("plus-reuse").performScrollTo().performClick()
        compose.onNodeWithText(recommendation.title).performScrollTo().performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
    }

    @Test fun emptyDraftIsPrefilledDirectly() {
        show()
        val recommendation = ChatCopy.examples.first()
        pickFirstRecommendation(recommendation)
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
        compose.onNodeWithText("Replace the current draft?").assertDoesNotExist()
    }

    @Test fun nonemptyDraftIsReplacedOnlyAfterConfirmation() {
        show()
        val original = "Long drafts that have been written and not sent"
        val recommendation = ChatCopy.examples.first()
        compose.onNodeWithTag("composer-field").performTextInput(original)

        pickFirstRecommendation(recommendation)
        compose.onNodeWithText("Replace the current draft?").assertExists()
        compose.onNodeWithTag("composer-field").assertTextEquals(original)
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(original)

        pickFirstRecommendation(recommendation)
        compose.onNodeWithTag("confirm-replace-draft").performClick()
        compose.onNodeWithTag("composer-field").assertTextEquals(recommendation.prompt)
    }
}
