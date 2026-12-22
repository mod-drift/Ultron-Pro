package com.wangzan101.ultronpro.capsule

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.ChineseUi
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.voice.HoldToTalk
import com.wangzan101.ultronpro.voice.SpeechEngineSpec
import com.wangzan101.ultronpro.voice.SpeechEvent
import com.wangzan101.ultronpro.voice.SpeechSession
import com.wangzan101.ultronpro.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [CapsuleVoicePanel]: The fan "talk" is not pressed by his finger, and there's a "cancelled" on the panel, which is a point, and it's dropped and not haired
 * The word "cancelled" when you press your voice is a no-go point. Use a false voice source, without microphones, without authorization.
 */
@RunWith(AndroidJUnit4::class)
class CapsuleVoicePanelTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private class FakeSession : SpeechSession {
        val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override val events: Flow<SpeechEvent> = out.receiveAsFlow()
        override val live = true
        @Volatile var released = 0
        @Volatile var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++; out.close() }
    }

    private val sessions = mutableListOf<FakeSession>()
    private val voice = object : VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?): SpeechSession = FakeSession().also { sessions += it }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val results = mutableListOf<Pair<CapsuleVoice.Drop, HoldToTalk.State>>()
    private lateinit var talk: CapsuleTalk

    @After fun tearDown() {
        compose.runOnUiThread { talk.abort() }
        scope.cancel()
    }

    /** Start with a conversation ([byTouch] is a fan "talk") drawing panels; [onCancel] is a little "cancelled" tune on the panel. */
    private fun show(byTouch: Boolean, onCancel: (() -> Unit)?) {
        compose.runOnUiThread {
            talk = CapsuleTalk(compose.activity, { voice }, scope, onResult = { d, s -> results += d to s }, micGranted = { true })
            assertEquals(CapsuleTalk.Begin.Started, talk.begin("I'm listening", byTouch))
        }
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleVoicePanel(talk, 900, 1000, 0, 0, tapSends = onCancel != null, onCancel = onCancel)
            }
        }
        compose.waitForIdle()
    }

    @Test fun arcTalkHasATappableCancelThatDropsTheTake() {
        var cancels = 0
        show(byTouch = false) {
            cancels++
            talk.finish(CapsuleVoice.Drop.Cancel)
        }
        compose.onNodeWithTag("capsule-voice-cancel", useUnmergedTree = true).assertIsDisplayed()
        // No fingers to drag. No "change."
        compose.onNodeWithText("Change it").assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertHasClickAction().performClick()
        compose.waitForIdle()
        assertEquals(1, cancels)
        assertFalse("Unlock the back panel", talk.active)
        assertTrue("Cancel Not Send: $results", results.isEmpty())
        assertEquals(1, sessions.single().cancelled)
        assertEquals(0, sessions.single().released)
        compose.onNodeWithTag("capsule-voice").assertDoesNotExist()
    }

    @Test fun holdToTalkTargetsAreDropSpotsNotButtons() {
        show(byTouch = true, onCancel = null)
        compose.onNodeWithText("Change it").assertExists()
        compose.onNodeWithText("Cancel").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }
}
