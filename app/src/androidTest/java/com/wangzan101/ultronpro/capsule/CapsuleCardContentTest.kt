package com.wangzan101.ultronpro.capsule

import com.wangzan101.ultronpro.ChineseUi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.performTouchInput
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.ultronpro.task.ConfirmationCopy
import com.wangzan101.ultronpro.core.agent.TaskState
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapsuleCardContentTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = object : CardActions {
        override fun collapse() { calls += "collapse" }
        override fun stop(runKey: String) { calls += "stop $runKey" }
        override fun takeOver(runKey: String) { calls += "takeOver $runKey" }
        override fun resume(runKey: String) { calls += "resume $runKey" }
        override fun answer(runKey: String, text: String) { calls += "answer $runKey $text" }
        override fun approve(runKey: String, requestKey: Int) { calls += "approve $runKey $requestKey" }
        override fun decline(runKey: String, requestKey: Int) { calls += "decline $runKey $requestKey" }
        override fun openUltronPro(conversationId: String) { calls += "open $conversationId" }
        override fun zoom(on: Boolean) { calls += "zoom $on" }
        override fun openInput() { calls += "openInput" }
        override fun draft(text: String) { calls += "draft $text" }
        override fun send() { calls += "send" }
        override fun freshChat(fresh: Boolean) { calls += "fresh $fresh" }
        override fun loadEarlier() { calls += "earlier" }
        override fun captureScreen() { calls += "capture" }
        override fun dropScreen() { calls += "drop" }
        override fun hideCapsule() { calls += "hide" }
        override fun setFollowUpMode(mode: com.wangzan101.ultronpro.chat.ui.FollowUpMode) { calls += "mode:$mode" }
        override fun teach() { calls += "teach" }
        override fun voiceChat() { calls += "voiceChat" }
    }

    private fun run(key: String, state: TaskState, kind: CapsuleKind, line: String = "", startedAt: Long? = null, ahead: Int = 0) =
        CardRun(CapsuleRun(key, "c-$key", state, goal = "Buy two toothpaste"), kind, line, startedAt, ahead)

    private fun detail(r: CardRun) = CardView.Detail(r, CapsuleCards.content(r))

    private fun show(card: CardView, preview: Bitmap? = null, zoomed: Boolean = false, thread: ChatThread? = null, input: CardInputUi = CardInputUi()) {
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                androidx.compose.runtime.CompositionLocalProvider(com.wangzan101.ultronpro.chat.ui.LocalScreenShots provides shots) {
                    CapsuleCard(card, preview, zoomed, actions, { if (it == null) null else "0:23" }, thread = thread, height = 420.dp, input = input)
                }
            }
        }
    }

    /** Fake screen storage: s1 is a screen of the settings page, s2 is a page that does not allow screenshots. */
    private val at = java.time.LocalDateTime.of(2026, 10, 28, 19, 42).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val shots = com.wangzan101.ultronpro.chat.ui.ScreenShots { _, id ->
        when (id) {
            "s1" -> com.wangzan101.ultronpro.chat.ui.ShownScreen(com.wangzan101.ultronpro.core.screen.user.UserScreen("s1", at, "com.android.settings", "settings"),
                Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888).asImageBitmap())
            "s2" -> com.wangzan101.ultronpro.chat.ui.ShownScreen(com.wangzan101.ultronpro.core.screen.user.UserScreen("s2", at, "com.example.bank", "bank", blocked = true), null)
            else -> null
        }
    }

    private fun idleThread(vararg userTexts: String) = CapsuleThreads.build(
        userTexts.mapIndexed { i, t -> PastTurn(com.wangzan101.ultronpro.core.agent.Turn(t, "Copy that", "succeeded", runId = "r$i")) },
        CapsuleThreads.PAGE, emptyList(),
    )

    private fun footerTextLayout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private fun assertEightDpVerticalLinkPadding(text: String) {
        val bounds = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot
        val textHeight = footerTextLayout(text).size.height
        assertEquals(with(compose.density) { 16.dp.toPx() }, bounds.height - textHeight, 1f)
    }

    @Test fun shortFooterLinksStayOnOneRow() {
        val primary = "A primary link over sixteen chars"
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                Box(Modifier.width(360.dp).testTag("short-footer")) {
                    FooterLinks(actions, primary to { calls += "primary" })
                }
            }
        }

        val first = compose.onNodeWithText(primary).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText(CardCopy.HIDE_CAPSULE).fetchSemanticsNode().boundsInRoot
        val separator = compose.onNodeWithText("·").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("short-footer").fetchSemanticsNode().boundsInRoot
        assertEquals("measured short links stay together despite character count", first.center.y, second.center.y, 1f)
        assertTrue(first.right <= separator.left && separator.right <= second.left)
        assertTrue(first.left >= footer.left && second.right <= footer.right)
        assertEquals(1, footerTextLayout(primary).lineCount)
        assertEquals(1, footerTextLayout(CardCopy.HIDE_CAPSULE).lineCount)
        assertEightDpVerticalLinkPadding(primary)
        assertEightDpVerticalLinkPadding(CardCopy.HIDE_CAPSULE)
        compose.onNodeWithText(primary).performTouchInput { click(center) }
        compose.onNodeWithText(CardCopy.HIDE_CAPSULE).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("primary", "hide"), calls) }
    }

    @Test fun longFooterLinksWrapByMeasuredWidth() {
        // Twelve wide glyphs at large font need more width than the narrow card; a character-count rule would keep one row.
        val primary = "WWWWWWWWWWWW"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                UltronProTheme(dark = false, reduceMotion = true) {
                    Box(Modifier.width(220.dp).testTag("long-footer")) {
                        FooterLinks(actions, primary to { calls += "primary" })
                    }
                }
            }
        }

        val first = compose.onNodeWithText(primary).fetchSemanticsNode().boundsInRoot
        val second = compose.onNodeWithText(CardCopy.HIDE_CAPSULE).fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("long-footer").fetchSemanticsNode().boundsInRoot
        assertTrue("second complete link wraps below the first: $first / $second", first.bottom <= second.top + 1f)
        assertTrue(first.left >= footer.left && first.right <= footer.right)
        assertTrue(second.left >= footer.left && second.right <= footer.right)
        val primaryLayout = footerTextLayout(primary)
        val hideLayout = footerTextLayout(CardCopy.HIDE_CAPSULE)
        assertTrue("primary layout: ${primaryLayout.lineCount} lines, ${primaryLayout.size}", primaryLayout.lineCount > 1)
        assertTrue("primary clipped: ${primaryLayout.lineCount} lines, ${primaryLayout.size}", !primaryLayout.hasVisualOverflow)
        assertEquals(1, hideLayout.lineCount)
        val hideGlyphWidth = hideLayout.getLineRight(0) - hideLayout.getLineLeft(0)
        assertTrue("complete hide label fits its measured link: $hideGlyphWidth / ${hideLayout.size.width}", hideGlyphWidth <= hideLayout.size.width + 1f)
        assertEightDpVerticalLinkPadding(primary)
        assertEightDpVerticalLinkPadding(CardCopy.HIDE_CAPSULE)
        compose.onNodeWithText(primary).performTouchInput { click(center) }
        compose.onNodeWithText(CardCopy.HIDE_CAPSULE).performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(listOf("primary", "hide"), calls) }
    }

    @Test fun threadShowsScreenMessageWithTagAndWords() {
        show(CardView.Chat("c1", title = "t"), thread = idleThread("[[screen:s1]]", "[[screen:s1]] Is there a pit in \n3?", "[[screen:s2]]"))
        val tag = "Your screen at this moment... set up.."
        // The card was parked on the latest line: the second screen and the screen that won't be stopped, the first screen was on it and it was not out
        compose.waitUntil(5_000) { compose.onAllNodesWithText(tag, useUnmergedTree = true).fetchSemanticsNodes().size == 1 }
        compose.onAllNodesWithTag("screen-thumb", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("Is there a pit in third?", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText(com.wangzan101.ultronpro.chat.ui.ScreenCopy.BLOCKED, useUnmergedTree = true).assertIsDisplayed()
        // The line with the screen does not appear as a word for the numbering line
        compose.onAllNodesWithText("[[screen:", substring = true, useUnmergedTree = true).assertCountEquals(0)
        // Turn up to the first sentence: only the screen was fired, no bubbles were attached
        compose.onNodeWithTag("capsule-thread").performScrollToIndex(0)
        compose.waitUntil(5_000) { compose.onAllNodesWithText(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(tag, useUnmergedTree = true)[0].assertIsDisplayed()
        compose.onAllNodesWithText("[[screen:", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun cameraButtonLeftOfInputCapturesScreen() {
        show(CardView.Chat("c1", title = "t"), thread = idleThread())
        compose.onNodeWithTag("capsule-camera").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("capture"), calls) }
        val camera = compose.onNodeWithTag("capsule-camera").fetchSemanticsNode().boundsInRoot
        val field = compose.onNodeWithTag("capsule-input").fetchSemanticsNode().boundsInRoot
        assertTrue("The screen-stop button is left of the input box", camera.right <= field.left)
    }

    @Test fun attachmentChipShowsScreenAndCanBeSentOrRemoved() {
        val screen = com.wangzan101.ultronpro.core.screen.user.UserScreen("", at, "com.android.settings", "Settings")
        val pending = PendingScreen(com.wangzan101.ultronpro.core.screen.user.CapturedScreen(byteArrayOf(1), screen),
            Bitmap.createBitmap(90, 200, Bitmap.Config.ARGB_8888).asImageBitmap())
        show(CardView.Chat("c1", title = "t"), thread = idleThread(), input = CardInputUi(screen = pending))
        compose.onNodeWithTag("capsule-attachment").assertIsDisplayed()
        compose.onNodeWithText(com.wangzan101.ultronpro.chat.ui.ScreenCopy.TAG, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Setup . 19:42", useUnmergedTree = true).assertIsDisplayed()
        // Just hang on to the screenshot and send it without writing
        compose.onNodeWithTag("capsule-send").performClick()
        compose.onNodeWithTag("capsule-attachment-remove").performClick()
        compose.runOnIdle { assertEquals(listOf("send", "drop"), calls) }
    }

    @Test fun blockedChipSaysNotCaptured() {
        val screen = com.wangzan101.ultronpro.core.screen.user.UserScreen("", at, "com.example.bank", "Bank", blocked = true)
        show(CardView.Chat("c1", title = "t"), thread = idleThread(),
            input = CardInputUi(screen = PendingScreen(com.wangzan101.ultronpro.core.screen.user.CapturedScreen(null, screen), null)))
        compose.onNodeWithText(com.wangzan101.ultronpro.chat.ui.ScreenCopy.BLOCKED, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun chat(r: CardRun) = CardView.Chat(r.run.conversationId, r, CapsuleCards.content(r))

    /** [n] Rounds of question and answer, each round has [lines] lines of answers. */
    private fun history(n: Int, lines: Int = 1) = CapsuleThreads.build(
        (1..n).map { i -> PastTurn(com.wangzan101.ultronpro.core.agent.Turn("Question $i", (1..lines).joinToString("\n") { "Answer $i line $it" }, "succeeded", runId = "r$i")) },
        CapsuleThreads.PAGE, emptyList(),
    )

    @Test fun runningShowsStepsElapsedStopAndLink() {
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Looking for toothpaste", startedAt = 0L)))
        compose.onNodeWithText("Buy two toothpaste").assertIsDisplayed()
        compose.onNodeWithText("Working on it. 0:23").assertIsDisplayed()
        compose.onNodeWithText("Looking for toothpaste").assertIsDisplayed()
        // Stop on the right side of the input box (black stop key), no longer a separate text button
        compose.onAllNodesWithText(CardCopy.STOP).assertCountEquals(0)
        compose.onNodeWithContentDescription(CardCopy.STOP).performClick()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).performClick()
        compose.onNodeWithContentDescription(CardCopy.COLLAPSE).performClick()
        assertEquals(listOf("stop a", "open c-a", "collapse"), calls)
    }

    @Test fun previewShowsAndZooms() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")), preview = frame)
        compose.onNodeWithContentDescription(CardCopy.SCREEN).performClick()
        assertEquals(listOf("zoom true"), calls)
    }

    @Test fun zoomedClosesOnTap() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")), preview = frame, zoomed = true)
        compose.onNodeWithTag("capsule-zoom").performClick()
        assertEquals(listOf("zoom false"), calls)
    }

    @Test fun noPreviewWithoutFrames() {
        show(detail(run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")))
        compose.onAllNodesWithTag("capsule-screen").assertCountEquals(0)
    }

    @Test fun takeoverHasTakeOverAndStop() {
        show(detail(run("a", TaskState.WaitingTakeover("payment", "Enter the payment password"), CapsuleKind.NeedTakeover, "Need you: Pay")))
        compose.onNodeWithText("Enter the payment password").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.TAKE_OVER).performClick()
        compose.onNodeWithText(CardCopy.STOP).performClick()
        assertEquals(listOf("takeOver a", "stop a"), calls)
    }

    @Test fun queuedTakeoverCannotTakeOverYet() {
        show(detail(run("a", TaskState.WaitingTakeover("login", "Please log in"), CapsuleKind.NeedTakeover, "Need you: Login", ahead = 1)))
        compose.onNodeWithText(CapsuleCards.QUEUED_AHEAD).assertIsDisplayed()
        compose.onAllNodesWithTag("capsule-card").assertCountEquals(1)
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertDoesNotExist()
    }

    // Only the action of spending money is agreed: only "only this time" and "no" on the card
    @Test fun confirmOffersOnceOrDecline() {
        val r = run("a", TaskState.Idle, CapsuleKind.NeedConfirm)
        show(CardView.Detail(r, CardContent.Confirm("You agree:", "Amount: ¥19.9", 9)))
        compose.onNodeWithText(ConfirmationCopy.NOTE).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.APPROVE_ONCE_ONLY).performClick()
        compose.onNodeWithText(CardCopy.DECLINE).performClick()
        assertEquals(listOf("approve a 9", "decline a 9"), calls)
    }

    @Test fun questionOptionsAnswer() {
        show(detail(run("a", TaskState.WaitingInput("Which one?", listOf("Big", "Small")), CapsuleKind.NeedAnswer)))
        compose.onNodeWithText("Small").performClick()
        assertEquals(listOf("answer a Small"), calls)
    }

    @Test fun questionInputOpensOnTap() {
        show(detail(run("a", TaskState.WaitingInput("What time do we leave?"), CapsuleKind.NeedAnswer)))
        compose.onNodeWithTag("capsule-input").performClick()
        assertEquals(listOf("openInput"), calls)
    }

    @Test fun openInputTypesAndSends() {
        var ui by mutableStateOf(CardInputUi(open = true))
        val typing = object : CardActions by actions {
            override fun draft(text: String) { ui = ui.copy(draft = text) }
        }
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, typing, { null }, input = ui) }
        }
        compose.onNodeWithTag("capsule-field").performTextInput("I'll change the mint")
        compose.onNodeWithContentDescription(CardCopy.SEND).performClick()
        assertEquals("I'll change the mint", ui.draft)
        assertEquals(listOf("send"), calls)
    }

    @Test fun keptDraftShowsClosedAndTypingContinuesAtTheEnd() {
        var ui by mutableStateOf(CardInputUi(draft = "Help me with this"))
        val typing = object : CardActions by actions {
            override fun draft(text: String) { ui = ui.copy(draft = text) }
        }
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, typing, { null }, input = ui) }
        }
        compose.onNodeWithText("Help me with this").assertIsDisplayed()
        ui = ui.copy(open = true)
        compose.onNodeWithTag("capsule-field").performTextInput("Word")
        compose.runOnIdle { assertEquals("Help me with this", ui.draft) }
        // After the words were taken from the outside, the next one was the last one
        ui = ui.withSpoken("Send it to Wang")
        compose.onNodeWithTag("capsule-field").performTextInput("Yeah")
        compose.runOnIdle { assertEquals("Send this to Wang for me", ui.draft) }
    }

    @Test fun noInputWhileTakeoverOrConfirm() {
        show(detail(run("a", TaskState.WaitingTakeover("login", "Please log in"), CapsuleKind.NeedTakeover, "Need you: Login")))
        compose.onAllNodesWithTag("capsule-input").assertCountEquals(0)
    }

    @Test fun idleTeachStaysFoldedAboveTheInput() {
        show(CardView.Chat("c1", title = "- Get toothpaste"), thread = history(1))
        compose.onNodeWithText("ULTRON-PRO").assertDoesNotExist()
        val shelf = compose.onNodeWithTag("capsule-teach-shelf").assertIsDisplayed().fetchSemanticsNode()
        val input = compose.onNodeWithTag("capsule-input").fetchSemanticsNode()
        assertTrue("Arrow above input bar", shelf.boundsInRoot.bottom <= input.boundsInRoot.top)
        with(compose.density) {
            assertTrue("Only one arrow left when closing", shelf.boundsInRoot.height <= 32.dp.toPx())
        }
        assertEquals("Expand ULTRON-PRO", shelf.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("ULTRON-PRO").assertIsDisplayed().performClick()
        assertEquals(listOf("teach"), calls)
        val opened = compose.onNodeWithTag("capsule-teach-shelf").fetchSemanticsNode()
        val inputAfter = compose.onNodeWithTag("capsule-input").fetchSemanticsNode()
        assertEquals("ULTRON-PRO", opened.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
        assertTrue("The rear arrow is still entered above the column", opened.boundsInRoot.bottom <= inputAfter.boundsInRoot.top)
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("ULTRON-PRO").assertDoesNotExist()
    }

    @Test fun idleShelfOffersVoiceChat() {
        show(CardView.Chat("c1", title = "- Get toothpaste"), thread = history(1))
        compose.onNodeWithText("Voice Chat").assertDoesNotExist()
        compose.onNodeWithTag("capsule-teach-shelf").performClick()
        compose.onNodeWithText("Voice Chat").assertIsDisplayed().performClick()
        assertEquals(listOf("voiceChat"), calls)
    }

    @Test fun runningChatDoesNotShowTeachShelf() {
        val r = run("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onAllNodesWithTag("capsule-teach-shelf").assertCountEquals(0)
        compose.onNodeWithText("ULTRON-PRO").assertDoesNotExist()
    }

    @Test fun idleCardContinuesOrStartsFresh() {
        show(CardView.Chat("c1", title = "- Get toothpaste"), thread = history(1))
        compose.onNodeWithText("Then we'll talk about \"Buy toothpaste.\"").assertIsDisplayed()
        compose.onNodeWithText("Answer 1, 1 line").assertIsDisplayed()
        compose.onNodeWithText(CapsuleCards.HINT_START).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.NEW_CHAT).performClick()
        assertEquals(listOf("fresh true"), calls)
    }

    @Test fun heldResumesOnlyWhenResumable() {
        show(detail(run("a", TaskState.Held(com.wangzan101.ultronpro.core.agent.GateReason("x", "When you turn on the location,", resumable = true)), CapsuleKind.Held)))
        compose.onNodeWithText("When you turn on the location,").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.RESUME).performClick()
        assertEquals(listOf("resume a"), calls)
    }

    @Test fun finishedRunIsAChatCardWithItsConversation() {
        val r = run("a", TaskState.Succeeded("Toothpaste's on the list"), CapsuleKind.Done)
        val past = listOf(PastTurn(com.wangzan101.ultronpro.core.agent.Turn("Morning", "Good morning", "succeeded", runId = "r0")))
        val thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, listOf(r)) { listOf("Shopping") }
        show(chat(r), thread = thread)
        // The previous back and forth, the line where the app was operated, and the full text of the answer are all there; there are no steps or small screens.
        // The first word of the conversation is "early," and the bubble below is "early": both are here
        compose.onAllNodesWithText("Morning").assertCountEquals(2)
        compose.onNodeWithText("♪ ♪ Shopping, shopping, done ♪").assertIsDisplayed()
        compose.onNodeWithText("Toothpaste's on the list").assertIsDisplayed()
        compose.onAllNodesWithTag("capsule-screen").assertCountEquals(0)
        compose.onNodeWithText(CapsuleCards.HINT_CONTINUE).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.BACK_TO_ULTRONPRO).performClick()
        assertEquals(listOf("open c-a"), calls)
    }

    @Test fun chatInputOpensOnTapAndStreamingChatHasStop() {
        val r = run("a", TaskState.Running(1, "n"), CapsuleKind.Running)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onNodeWithTag("capsule-input").performClick()
        compose.onNodeWithContentDescription(CardCopy.STOP).performClick()
        assertEquals(listOf("openInput", "stop a"), calls)
    }

    @Test fun chatQuestionKeepsItsOptionsPinned() {
        val r = run("a", TaskState.WaitingInput("Which one?", listOf("Big", "Small")), CapsuleKind.NeedAnswer)
        show(chat(r), thread = CapsuleThreads.build(emptyList(), CapsuleThreads.PAGE, listOf(r)))
        compose.onNodeWithText("Which one?").assertIsDisplayed()
        compose.onNodeWithText("Small").performClick()
        assertEquals(listOf("answer a Small"), calls)
    }

    @Test fun chatOpensAtTheLatestQuestionAndScrollsUpForEarlier() {
        show(CardView.Chat("c1", title = "Problem 1"), thread = history(25, lines = 3))
        // Open with the latest question
        compose.onNodeWithText("Problem 25").assertIsDisplayed()
        compose.onNodeWithText("Problem 20").assertIsNotDisplayed()
        repeat(30) { compose.onNodeWithTag("capsule-thread").performTouchInput { swipeDown() } }
        compose.onNodeWithText("Problem 16").assertIsDisplayed()
        // Roll to top: Load forward
        compose.runOnIdle { assertTrue("earlier" in calls) }
    }

    @Test fun longTakeoverScrollsWhileButtonsStay() {
        val body = (1..60).joinToString("\n") { "Line $it" }
        show(detail(run("a", TaskState.WaitingTakeover("login", body), CapsuleKind.NeedTakeover, "Need you: Login")))
        // The entire description is a text node: by height and location - scrolling area is shorter than full text, slides up text, and goes up, but the buttons remain unscathed
        val area = compose.onNodeWithTag("capsule-scroll").fetchSemanticsNode()
        val text = compose.onNodeWithText("Line 1", substring = true).fetchSemanticsNode()
        org.junit.Assert.assertTrue("capped: ${area.size.height} < ${text.size.height}", area.size.height < text.size.height)
        val before = text.positionInRoot.y
        repeat(3) { compose.onNodeWithTag("capsule-scroll").performTouchInput { swipeUp() } }
        val after = compose.onNodeWithText("Line 1", substring = true).fetchSemanticsNode().positionInRoot.y
        org.junit.Assert.assertTrue("scrolled: $after < $before", after < before)
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).assertIsDisplayed()
    }

    @Test fun chatCardIsFixedWhateverTheContent() {
        var card by mutableStateOf<CardView>(chat(run("b", TaskState.Succeeded("Okay"), CapsuleKind.Done)))
        var thread by mutableStateOf(history(1))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, actions, { null }, thread = thread, height = 420.dp) }
        }
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        // It's that high again and again. Get out of there
        thread = history(10, lines = 8)
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        // Same thing with the free cards
        card = CardView.Chat(null)
        thread = ChatThread(emptyList())
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
    }

    @Test fun taskCardWrapsItsContentAndTheChatCardDoesNot() {
        val height = 520.dp
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        val r = run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching")
        var card by mutableStateOf<CardView>(CardView.Detail(r, CardContent.Working(listOf("Open the shopping", "Search for toothpaste", "Pick the first one"))))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, frame, false, actions, { null }, thread = history(1), height = height) }
        }
        val task = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        val screen = compose.onNodeWithTag("capsule-screen").fetchSemanticsNode().size.height
        val full = with(compose.density) { height.roundToPx() }
        // Sets the height to guide / queue controls below the ceiling: the validation mission card is close by content and the dialogue card is still fixed high
        assertTrue("wraps: $task < $full", task < full)
        assertTrue("fits the preview: $task > $screen", task > screen)
        compose.onNodeWithTag("capsule-screen").assertIsDisplayed()
        compose.onNodeWithText("Pick the first one").assertIsDisplayed()
        // For Dialogue Card: Fixed High
        card = chat(run("a", TaskState.Succeeded("Okay"), CapsuleKind.Done))
        compose.waitForIdle()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(height)
    }

    @Test fun longTaskCardIsCappedAndScrollsWhileButtonsStay() {
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        val body = (1..60).joinToString("\n") { "Line $it" }
        show(detail(run("a", TaskState.WaitingTakeover("login", body), CapsuleKind.NeedTakeover, "Need you: Login")), preview = frame)
        // The length of the card, the task card is as high as the conversation card, the text is rolling inside, the buttons and links are visible
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(420.dp)
        val area = compose.onNodeWithTag("capsule-scroll").fetchSemanticsNode()
        val text = compose.onNodeWithText("Line 1", substring = true).fetchSemanticsNode()
        assertTrue("capped: ${area.size.height} < ${text.size.height}", area.size.height < text.size.height)
        compose.onNodeWithTag("capsule-screen").assertIsDisplayed()
        compose.onNodeWithText(CardCopy.TAKE_OVER).assertIsDisplayed()
        compose.onNodeWithText(CardCopy.SEE_PROCESS).assertIsDisplayed()
    }

    /** If it is not drawn in the list (it has been removed and not queued in), it is not visible. */
    private fun offScreen(text: String) {
        val nodes = compose.onAllNodesWithText(text)
        if (nodes.fetchSemanticsNodes().isNotEmpty()) nodes[0].assertIsNotDisplayed()
    }

    private fun working(n: Int) = CardView.Detail(
        run("a", TaskState.Running(3, "n", "tap"), CapsuleKind.Running, "Searching"), CardContent.Working((1..n).map { "$it Step" }),
    )

    @Test fun manyStepsFitThePreviewHeightNewestAtTheBottom() {
        val height = 520.dp
        val frame = Bitmap.createBitmap(36, 80, Bitmap.Config.ARGB_8888)
        var card by mutableStateOf<CardView>(working(30))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, frame, false, actions, { null }, height = height) }
        }
        val steps = compose.onNodeWithTag("capsule-steps").fetchSemanticsNode().size.height
        val screen = compose.onNodeWithTag("capsule-screen").fetchSemanticsNode().size.height
        val cardHeight = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        // The steps are as high as the small images; the height limit is enough for the fixed controls and the cards are not reached by the steps
        assertTrue("steps fit the preview: $steps <= $screen", steps <= screen + 1)
        assertTrue("card not stretched: $cardHeight < ${with(compose.density) { height.roundToPx() }}", cardHeight < with(compose.density) { height.roundToPx() })
        compose.onNodeWithText("30 Step").assertIsDisplayed()
        offScreen("1 Step")
        // And there's a new step at the bottom: follow it
        card = working(31)
        compose.waitForIdle()
        compose.onNodeWithText("31 Step").assertIsDisplayed()
        compose.onNodeWithTag("capsule-card").assertHeightIsEqualTo(with(compose.density) { cardHeight.toDp() })
        // Turn up to the earliest step
        repeat(10) { compose.onNodeWithTag("capsule-steps").performTouchInput { swipeDown() } }
        compose.onNodeWithText("1 Step").assertIsDisplayed()
        // And then there was a new step in the flipping: not to pull back to the bottom
        card = working(32)
        compose.waitForIdle()
        compose.onNodeWithText("1 Step").assertIsDisplayed()
        offScreen("32 Step")
    }

    @Test fun stepsWithoutPreviewAreCappedAndFewStaysCompact() {
        var card by mutableStateOf<CardView>(working(2))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) { CapsuleCard(card, null, false, actions, { null }, height = 420.dp) }
        }
        val few = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        compose.onNodeWithText("1 Step").assertIsDisplayed()
        card = working(40)
        compose.waitForIdle()
        val many = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().size.height
        val full = with(compose.density) { 420.dp.roundToPx() }
        // When steps are less high, they are higher than the size of the main screen, and not the highest
        assertTrue("few is compact: $few < $many", few < many)
        assertTrue("many is capped: $many < $full", many < full)
        compose.onNodeWithText("40 Step").assertIsDisplayed()
        offScreen("1 Step")
    }

    @Test fun chatAnswerRendersMarkdownInsideTheCard() {
        val answer = "## Result\n\n**Toothpaste.**Listed\n\n| Commodities | Number | Unit price | Subtotal | Remarks |\n|---|---|---|---|---|\n| A big, mint toothpaste home outfit. | 2 | ¥9.95 | ¥19.9 | Tomorrow at the door. |\n\n[Order details](https://example.com/order)"
        val past = listOf(PastTurn(com.wangzan101.ultronpro.core.agent.Turn("- Get toothpaste", answer, "succeeded", runId = "r1")))
        show(CardView.Chat("c1", title = "- Get toothpaste"), thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList()))
        // The tag is no longer visible
        compose.onNodeWithText("Result").assertExists()
        compose.onNodeWithText("Toothpaste is on the list").assertExists()
        compose.onNodeWithText("A big, mint toothpaste home outfit").assertExists()
        compose.onAllNodesWithText("|", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("**", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Order details", substring = true).assertCountEquals(1)
        // The broad forms slide around your own piece, the cards remain wide
        val card = compose.onNodeWithTag("capsule-card").fetchSemanticsNode().boundsInRoot
        val thread = compose.onNodeWithTag("capsule-thread").fetchSemanticsNode().boundsInRoot
        assertTrue("thread inside card: $thread in $card", thread.right <= card.right && thread.left >= card.left)
    }

    @Test fun headerReportsItsHandleAndDraggingItTapsNothing() {
        var handle: android.graphics.Rect? = null
        val card = detail(run("a", TaskState.Running(1, "n"), CapsuleKind.Running, "Searching"))
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleCard(card, null, false, actions, { null }, height = 420.dp, onHandle = { handle = it })
            }
        }
        compose.runOnIdle { assertTrue("header bounds reported", handle?.isEmpty == false) }
        // Drag in title bar (including from the drop button): do not close or click on any button
        compose.onNodeWithTag("capsule-header").performTouchInput { swipeDown() }
        compose.onNodeWithContentDescription(CardCopy.COLLAPSE).performTouchInput { swipe(center, center + Offset(0f, 300f)) }
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }

    @Test fun steerInputOffersGuidingOrQueueing() {
        show(detail(run("a", TaskState.Running(1, "Searching"), CapsuleKind.Running, "Searching")))
        compose.onNodeWithTag("capsule-follow-up-mode").assertIsDisplayed()
        compose.onNodeWithTag("capsule-follow-up-queue").performClick()
        compose.runOnIdle { assertEquals(listOf("mode:Queue"), calls) }
    }

    @Test fun queuedLineOpensTheChatWhenThereAreQueuedFollowUps() {
        compose.setContent {
            UltronProTheme(dark = false, reduceMotion = true) {
                CapsuleCard(
                    detail(run("a", TaskState.Running(1, "Searching"), CapsuleKind.Running, "Searching")), null, false, actions, { null },
                    height = 420.dp, queuedCount = 2, onQueued = { calls += "openQueued" },
                )
            }
        }
        compose.onNodeWithTag("capsule-queued").assertIsDisplayed().performClick()
        compose.onNodeWithText("Lined up. 2", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("openQueued"), calls) }
    }

    @Test fun chatThreadShowsScrollToBottomWhenAwayFromTailAndReturnsOnClick() {
        val longAnswer = (1..30).joinToString("\n\n") { "The capsule. $it Paragraph answer" } + "\n\nThe end of the capsule.-CAPSULE_END"
        val past = listOf(
            PastTurn(com.wangzan101.ultronpro.core.agent.Turn("First sentence", "First response", "succeeded", runId = "r1")),
            PastTurn(com.wangzan101.ultronpro.core.agent.Turn("Second sentence", longAnswer, "succeeded", runId = "r2")),
        )
        show(CardView.Chat("c1", title = "Second sentence"), thread = CapsuleThreads.build(past, CapsuleThreads.PAGE, emptyList()))

        // When it opens, the anchor stops at the beginning of the last question, and the answer goes beyond the height of the card and shows the bottom button directly
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("capsule-scroll-to-bottom").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("CAPSULE_END", substring = true).assertIsDisplayed()

        // And then, after turning up history, it's happening again
        repeat(3) { compose.onNodeWithTag("capsule-thread").performTouchInput { swipeDown() } }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("capsule-scroll-to-bottom").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("capsule-scroll-to-bottom").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("CAPSULE_END", substring = true).assertIsDisplayed()
    }
}
