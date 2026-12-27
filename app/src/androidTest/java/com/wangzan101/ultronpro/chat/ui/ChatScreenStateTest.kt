package com.wangzan101.ultronpro.chat.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.ultronpro.chat.ConversationStore
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.core.agent.Turn
import com.wangzan101.ultronpro.settings.Prerequisites
import com.wangzan101.ultronpro.takeover.Takeover
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.VoicePlayback
import com.wangzan101.ultronpro.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatScreenStateTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After fun tearDown() {
        scope.cancel()
    }

    private fun testActions() = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun steer(conversationId: String, messageId: String, text: String) {}
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) = false
        override fun cancelFollowUp(conversationId: String, messageId: String) = false
        override fun drainFollowUps(conversationId: String) {}
        override fun withdrawSteer(conversationId: String, messageId: String) = false
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun show(conversationId: String) {}
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private fun makeVm(
        store: ConversationStore = ConversationStore(tmp.newFolder()),
        voiceReady: MutableStateFlow<Boolean> = MutableStateFlow(true),
        voicePlayback: MutableStateFlow<VoicePlayback> = MutableStateFlow(VoicePlayback.Idle),
        stopVoice: () -> Unit = {},
    ) = ChatViewModel(
        scope = scope,
        taskState = MutableStateFlow<TaskState>(TaskState.Idle),
        takeoverStage = MutableStateFlow(Takeover.Stage.None),
        actions = testActions(),
        store = store,
        voiceReady = voiceReady,
        voicePlayback = voicePlayback,
        stopVoice = stopVoice,
        shownTask = MutableStateFlow(null),
        activeConversations = MutableStateFlow(emptyList()),
    )

    @Test fun openingChatScreenWhenVoiceSpecThrowsDoesNotCrash() {
        val vm = makeVm()
        val throwingVoice = object : VoiceSource {
            override fun spec(): SpeechEngineSpec = throw IllegalStateException("voice init boom")
            override fun start(language: String?): SpeechSession = throw IllegalStateException("start boom")
        }
        compose.setContent {
            UltronProTheme {
                ChatScreen(
                    vm = vm,
                    check = Prerequisites.Check(emptyList()),
                    frames = MutableStateFlow(null),
                    webOpen = MutableStateFlow(false),
                    reduceMotion = true,
                    onOpenDrawer = {},
                    openSettings = {},
                    voice = throwingVoice,
                    onAutoRead = {},
                )
            }
        }
        compose.onNodeWithTag("chat-list").assertExists()
    }

    @Test fun stopReadingBarAppearsWhileReadingAndStopsPlayback() {
        val playback = MutableStateFlow<VoicePlayback>(VoicePlayback.Idle)
        var stops = 0
        val vm = makeVm(
            voicePlayback = playback,
            stopVoice = {
                stops++
                playback.value = VoicePlayback.Idle
            },
        )
        compose.setContent {
            UltronProTheme {
                ChatScreen(
                    vm = vm,
                    check = Prerequisites.Check(emptyList()),
                    frames = MutableStateFlow(null),
                    webOpen = MutableStateFlow(false),
                    reduceMotion = true,
                    onOpenDrawer = {},
                    openSettings = {},
                    onAutoRead = {},
                )
            }
        }
        compose.onAllNodesWithTag("chat-stop-reading").assertCountEquals(0)

        compose.runOnUiThread { playback.value = VoicePlayback.Playing }
        compose.waitForIdle()
        compose.onNodeWithTag("chat-stop-reading").assertExists().performClick()
        compose.waitForIdle()
        assertEquals(1, stops)
        compose.onAllNodesWithTag("chat-stop-reading").assertCountEquals(0)
    }

    @Test fun switchingConversationClearsOpenMessageMenu() {
        val store = ConversationStore(tmp.newFolder())
        val first = store.newConversation()
        store.append(first, Turn("Hello from first", "Reply in first", "succeeded"))
        val second = store.newConversation()
        store.append(second, Turn("Hello from second", "Reply in second", "succeeded"))

        val vm = makeVm(store = store)
        compose.runOnUiThread { vm.openConversation(first) }

        compose.setContent {
            UltronProTheme {
                ChatScreen(
                    vm = vm,
                    check = Prerequisites.Check(emptyList()),
                    frames = MutableStateFlow(null),
                    webOpen = MutableStateFlow(false),
                    reduceMotion = true,
                    onOpenDrawer = {},
                    openSettings = {},
                    onAutoRead = {},
                )
            }
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-a0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("message-a0").performTouchInput { longClick() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("message-menu").fetchSemanticsNodes().isNotEmpty() }

        compose.runOnUiThread { vm.openConversation(second) }
        compose.waitForIdle()
        compose.onAllNodesWithTag("message-menu").assertCountEquals(0)
    }
}
