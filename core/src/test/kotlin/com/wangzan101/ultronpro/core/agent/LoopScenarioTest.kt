package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.learn.knowledge.KnowledgeStore
import com.wangzan101.ultronpro.core.learn.knowledge.GuideCatalog
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.Role
import com.wangzan101.ultronpro.core.cap.sandbox.FakeSandbox
import com.wangzan101.ultronpro.core.screen.uistate.ActionResult
import com.wangzan101.ultronpro.core.testing.FakeChatModel
import com.wangzan101.ultronpro.core.testing.InterruptibleStream
import com.wangzan101.ultronpro.core.run.RunId
import com.wangzan101.ultronpro.core.run.RunInbox
import com.wangzan101.ultronpro.core.run.RunInput
import com.wangzan101.ultronpro.core.run.RunSpec
import com.wangzan101.ultronpro.core.testing.LoopSnapshot
import com.wangzan101.ultronpro.core.testing.Screen
import com.wangzan101.ultronpro.core.testing.ScriptedScreen
import com.wangzan101.ultronpro.core.testing.button
import com.wangzan101.ultronpro.core.testing.fakeModel
import com.wangzan101.ultronpro.core.testing.field
import com.wangzan101.ultronpro.core.testing.label
import com.wangzan101.ultronpro.core.tool.FakeScreen
import com.wangzan101.ultronpro.core.tool.ScriptWebPort
import com.wangzan101.ultronpro.core.tool.ToolDispatcher
import com.wangzan101.ultronpro.core.safety.verify.Verifier
import com.wangzan101.ultronpro.core.agent.AttachedPage
import com.wangzan101.ultronpro.core.cap.web.FakeWebPort
import com.wangzan101.ultronpro.core.cap.web.PageText
import com.wangzan101.ultronpro.core.cap.web.ScriptRun
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import com.wangzan101.ultronpro.core.testing.WEB_SCRIPT_TOOL
import com.wangzan101.ultronpro.core.assembly.toolDispatcher

/**
 * It's a fake model. AgentLoop It's a typical run.:The end.,And compare the sequence of messages and the gold for each of the models sent.,
 * Reconstruct(Implementation portal、Tool Registration Form、Capacity interface、Main cycle thin.)The same thing that happened to the back and back models.。
 * Generate gold:./gradlew :core:test --tests '*LoopScenarioTest' -PupdateSnapshots
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoopScenarioTest {
    private val bundled by lazy { KnowledgeStore(KnowledgeStore.loadBundled()) }
    private val catalog by lazy { GuideCatalog.loadBundled() }

    private fun loop(
        model: FakeChatModel, tools: ToolDispatcher, maxSteps: Int = 20,
        checker: FakeChatModel? = null,
        knowledge: KnowledgeStore? = null, skills: GuideCatalog? = null,
        installed: List<Pair<String, String>> = emptyList(), flags: SpeedFlags = SpeedFlags.OFF,
    ) = AgentLoop(
        model, tools, SystemPrompt.identity(), maxSteps, knowledge = knowledge, installedApps = { installed },
        verifier = checker?.let { Verifier(it, null) },
        flags = flags, clock = { CLOCK }, skills = skills, zone = ZoneOffset.UTC,
    )

    private fun snapshot(name: String, end: TaskState, vararg models: Pair<String, FakeChatModel>) {
        models.forEach { (role, m) -> assertEquals("$role The scripts are not running out.", 0, m.remaining) }
        LoopSnapshot.check(name, LoopSnapshot.render(end.toString(), models.toList()))
    }

    /** Full text of last run-time status in this request。 */
    private fun List<com.wangzan101.ultronpro.core.model.Message>.runtimeState(): String =
        flatMap { it.parts }.filterIsInstance<Part.Text>().last { ContextBuilder.kindOf(it.text) == ContextKind.RuntimeState }.text

    private fun FakeChatModel.lastResult(i: Int): String =
        requests[i].messages.last { it.role == Role.Tool }.parts.filterIsInstance<Part.ToolResult>().first().content

    // (a) Cell phone.:Watch the screen.(Progress statement)→ Points → Watch the screen. → Text Answer;The quotes in the answers read it.,No, no, no, no, no, no, no, no, no, no, no, no, no.;References by desk App Injection
    @Test fun simplePhoneTask() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(SETTINGS, listOf(label("@e1", "Settings", 80), button("@e2", "Bluetooth.", 300), button("@e3", "WLAN", 400))),
            Screen(SETTINGS, listOf(label("@e1", "Bluetooth.", 80), label("@e2", "Open", 300))),
        ))
        val main = fakeModel("main") {
            reply { thinking("Watch the screen first."); text("Check the setup front page"); call("phone_observe") }
            call("phone_tap", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_observe")
            answer("Bluetooth is on.:Bluetooth Page Display「Open」。")
        }
        val checker = fakeModel("checker") { }
        val end = loop(main, toolDispatcher(screen, skills = catalog), checker = checker,
            knowledge = bundled, skills = catalog, installed = listOf(SETTINGS to "Settings")).run("See if you can open the blue teeth.")
        end as TaskState.Succeeded
        assertEquals("Bluetooth is on.:Bluetooth Page Display「Open」。", end.answer)
        assertTrue(end.verified)
        // It's from reading.「Open」The screen.(I'm sorry. 3 Step)
        assertEquals(listOf(3), end.sources.map { it.step })
        assertEquals(listOf("tap @e2 s1"), screen.calls)
        assertTrue(checker.requests.isEmpty())
        snapshot("a_simple_phone", end, "main" to main)
    }

    // (b) Web:Injecting site knowledge by domain name when opening site;The sandbox is in.
    @Test fun webTaskWithSiteKnowledge() = runTest {
        val web = FakeWebPort().apply {
            title = "I know."
            page = pageText("https://www.zhihu.com/hot", "I know.", "Hot list\n1. Today's topic")
        }
        val main = fakeModel("main") {
            call("web_navigate", "url" to "https://www.zhihu.com/hot")
            call("web_read_page")
            answer("I'm sure the hottest is「Today's topic」")
        }
        val tools = toolDispatcher(FakeScreen(), skills = catalog, web = web, sandbox = FakeSandbox())
        val end = loop(main, tools, knowledge = bundled, skills = catalog).run("Check the hot list on the web page.")
        assertTrue("$end", end is TaskState.Succeeded)
        val refs = main.requests[1].messages.contextBodies(ContextKind.SiteKnowledge)
        assertEquals(1, refs.size)
        snapshot("b_web_site_knowledge", end, "main" to main)
    }

    // (c) Empty Reply:Just one reminder.;And finally, the answer is in the fraction.,Put it in order.
    @Test fun emptyReplyIsNudged() = runTest {
        val main = fakeModel("main") {
            reply { thinking("Think about it.") }
            call("phone_observe")
            reply { text("Found it.,", "On the front page.「Search」button") }
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find search buttons")
        assertEquals("Found it.,On the front page.「Search」button", (end as TaskState.Succeeded).answer)
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(main.requests[1].messages.withoutRuntime().last()))
        snapshot("c_empty_reply_nudge", end, "main" to main)
    }

    // (d) Expiration of numbering:Port Report ref_expired,Models re-watch the screen.
    @Test fun staleRefThenReobserve() = runTest {
        val screen = ScriptedScreen(
            listOf(Screen(APP, listOf(button("@e1", "Search", 100))), Screen(APP, listOf(label("@e1", "Search Results", 100)))),
            results = listOf(ActionResult.Failed("ref_expired")),
        )
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_tap", "ref" to "@e1", "snapshotId" to "s1")
            call("phone_observe")
            call("phone_tap", "ref" to "@e1", "snapshotId" to "s2")
            answer("Opened the search.")
        }
        val end = loop(main, toolDispatcher(screen)).run("Point Search")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue("ref_expired" in main.lastResult(2))
        assertTrue(main.lastResult(2), "\"cause\":\"element_lost\"" in main.lastResult(2))
        snapshot("d_ref_expired", end, "main" to main)
    }

    // (e) Unreversible Operation:Stopped. → Confirmation of application → User disagrees → Just give up.
    @Test fun irreversibleDeclined() = runTest {
        // You only ask when you're paying for it.:The submission of the order was stopped.,Application granted.,User disagrees
        val screen = ScriptedScreen(listOf(
            Screen(APP, listOf(label("@e1", "Headphone shop.", 40), label("@e2", "Total ¥25", 800), button("@e3", "Submission of orders", 950))),
        ))
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s1")
            call("request_confirmation", "action" to "order", "target" to "Headphone shop.", "content" to "A headset.", "amount" to "¥25", "app" to APP)
            reportFailure("User did not agree to the order.")
        }
        val l = loop(main, toolDispatcher(screen))
        val run = async { l.run("Buy a headphone.") }
        advanceUntilIdle()
        assertTrue("${l.state.value}", l.state.value is TaskState.WaitingConfirmation)
        l.answerConfirmation(false)
        val end = run.await()
        assertEquals(TaskState.Failed("User did not agree to the order.", FailKind.GaveUp), end)
        assertFalse(screen.calls.any { it.startsWith("tap @e3") })
        assertTrue("confirmation_required" in main.lastResult(2))
        assertTrue("confirmation_declined" in main.lastResult(3))
        snapshot("e_irreversible_declined", end, "main" to main)
    }

    // (f) One step at a time.(do_steps):Count one step in the whole batch.,Step by step
    @Test fun batchSteps() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(APP, listOf(field("@e1", "Search for commodities", 100), button("@e2", "Search", 200))),
            Screen(APP, listOf(field("@e1", "Coffee.", 100, hint = false), button("@e2", "Search", 200))),
            Screen(APP, listOf(label("@e1", "Coffee beans. ¥89", 300))),
        ))
        val steps = listOf(
            mapOf("tool" to "phone_type_text", "args" to mapOf("text" to "Coffee.", "ref" to "@e1", "snapshotId" to "s1")),
            mapOf("tool" to "phone_tap", "args" to mapOf("ref" to "@e2", "snapshotId" to "s1")),
        )
        val main = fakeModel("main") {
            call("phone_observe")
            call(DO_STEPS_TOOL, "steps" to steps)
            // You can't take this back after the batch.(Models without pictures):You can't say price until you read it.
            call("phone_observe")
            answer("Coffee beans. ¥89")
        }
        val end = loop(main, toolDispatcher(screen), flags = SpeedFlags(batchSteps = true)).run("Check the price of coffee.")
        assertTrue("$end", end is TaskState.Succeeded)
        assertEquals(listOf("type @e1 Coffee.", "tap @e2 s1"), screen.calls)
        snapshot("f_batch_steps", end, "main" to main)
    }

    // (g) Page Script:Normal substep execution,Unreversible steps are blocked and not executed.
    @Test fun browserScriptWithGatedSubAction() = runTest {
        val web = FakeWebPort().apply {
            elements = listOf(button("@e1", "Search", 100).copy(resourceId = "#go"), button("@e2", "Submission of orders", 300).copy(resourceId = "#order"))
        }
        val port = ScriptWebPort(web) { b ->
            b.call("snapshot", JsonObject(emptyMap()))
            b.call("tap", buildJsonObject { put("ref", "@e1") })
            b.call("snapshot", JsonObject(emptyMap()))
            b.call("tap", buildJsonObject { put("ref", "@e2") })
            ScriptRun.Done("\"unreachable\"")
        }
        val main = fakeModel("main") {
            call("web_navigate", "url" to "https://shop.example.com/")
            call(WEB_SCRIPT_TOOL, "code" to "await ultronpro.tap('@e1'); await ultronpro.tap('@e2')")
            reportFailure("The next order requires user confirmation,Script not executed")
        }
        val end = loop(main, toolDispatcher(FakeScreen(), web = port)).run("Search and then make a list.")
        assertTrue("$end", end is TaskState.Failed)
        assertEquals(1, web.calls.count { it.startsWith("tapRef") })
        assertTrue("confirmation_required" in main.lastResult(2))
        snapshot("g_browser_script_gated", end, "main" to main)
    }

    // (h) Service Error:Limited flow、Network、5xx It's all a temporary failure.,Reissuance of the same request(The model sees the same things.),And then finish.
    @Test fun providerErrors() = runTest {
        val main = fakeModel("main") {
            rateLimited(retryAfterMs = 500)
            networkError()
            call("phone_observe")
            serverError(503)
            answer("Found it.")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find search buttons")
        com.wangzan101.ultronpro.core.testing.assertAnswered("Found it.", end)
        assertEquals(5, main.requests.size)
        // It's the same request.
        assertEquals(main.requests[3], main.requests[4])
        snapshot("h_provider_errors", end, "main" to main)
    }

    // (i) The context is too long:And then it's back.,One step and then we'll do it again.
    @Test fun contextOverflowCompressesAndContinues() = runTest {
        val main = fakeModel("main") {
            for (i in 1..8) call("wait", "seconds" to 1 + i / 10.0)
            contextOverflow()
            answer("It's over.")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Wait a minute.")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue(main.requests[9].messages.size < main.requests[8].messages.size)
        snapshot("i_context_overflow", end, "main" to main)
    }

    // (j) Step is over.:The last round is for you. end_not_done,When you're done, answer in words.
    @Test fun stepBudgetExhausted() = runTest {
        val main = fakeModel("main") {
            for (i in 1..3) call("wait", "seconds" to 1 + i / 10.0)
            reportFailure("Checked homepages and menus,I didn't find it.")
        }
        val end = loop(main, toolDispatcher(FakeScreen()), maxSteps = 3).run("Find the night mode.")
        assertEquals(TaskState.Failed("Checked homepages and menus,I didn't find it.", FailKind.GaveUp), end)
        assertEquals(listOf("end_not_done"), main.requests.last().toolNames)
        snapshot("j_step_budget", end, "main" to main)
    }

    // (k) Output is cut.(Only half text,Not an answer.,Reminder once)It's not legal with the parameters. JSON Call(s)
    @Test fun truncatedAndMalformed() = runTest {
        val main = fakeModel("main") {
            truncated("I'll open it first.")
            malformedCall("phone_tap")
            answer("Found it.")
        }
        val end = loop(main, toolDispatcher(FakeScreen())).run("Find search buttons")
        assertTrue("$end", end is TaskState.Succeeded)
        assertTrue("invalid_arguments" in main.lastResult(2))
        snapshot("k_truncated_malformed", end, "main" to main)
    }

    // (l) The price in the answer never read it.:Please check the model. → One back.,- Call it in. → Still not true.,Hand it over and marked as unrecognized.
    @Test fun ungroundedValueIsNudgedOnceThenLabelled() = runTest {
        val screen = ScriptedScreen(listOf(Screen(APP, listOf(label("@e1", "Coffee beans. ¥89", 300)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer("Coffee beans. ¥79")
            answer("Coffee beans. ¥79(See on page)")
        }
        val checker = fakeModel("checker") {
            verdict("fail", "It says on the screen, ¥89", "Look at the price of the coffee beans." to null)
            verdict("fail", "It says on the screen, ¥89", "Look at the price of the coffee beans." to null)
        }
        val end = loop(main, toolDispatcher(screen), checker = checker).run("Look at the price of the coffee beans.")
        end as TaskState.Succeeded
        assertFalse(end.verified)
        assertEquals(listOf("79", "It says on the screen, ¥89"), end.unconfirmed)
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(main.requests[2].messages.withoutRuntime().last()))
        snapshot("l_unconfirmed_labelled", end, "main" to main, "verifier" to checker)
    }

    // (m) Unreversible Operation:Stopped. → Confirmation of application → User consent → Send → Read「Sent」→ Answer;I've done some things.,Please check the model.
    // Send it without paying.:No, no, no, no.,Directly.,Read it and check it.
    @Test fun irreversibleDoneDirectlyIsVerified() = runTest {
        val screen = ScriptedScreen(listOf(
            Screen(CHAT, listOf(label("@e1", "Zhang San", 40), field("@e2", "Send Message"), button("@e3", "+", 950))),
            Screen(CHAT, listOf(label("@e1", "Zhang San", 40), field("@e2", "See you tomorrow.", hint = false), button("@e3", "Send", 950))),
            Screen(CHAT, listOf(label("@e1", "Zhang San", 40), label("@e4", "See you tomorrow.", 600), label("@e5", "Sent", 640), field("@e2", "Send Message"))),
        ))
        val main = fakeModel("main") {
            call("phone_observe")
            call("phone_type_text", "text" to "See you tomorrow.", "ref" to "@e2", "snapshotId" to "s1")
            call("phone_tap", "ref" to "@e3", "snapshotId" to "s1")
            call("phone_observe")
            answer("It's been given to Chang three.「See you tomorrow.」,Show in Chat「Sent」。")
        }
        val checker = fakeModel("checker") { verdict("pass", "Show sent in chat", "I'll see you tomorrow." to "Sent") }
        val end = loop(main, toolDispatcher(screen), checker = checker).run("I'll see you tomorrow.")
        assertTrue("$end", end is TaskState.Succeeded && end.verified)
        assertTrue(screen.calls.any { it.startsWith("tap @e3") })
        snapshot("m_irreversible_verified", end, "main" to main, "verifier" to checker)
    }

    // (n) English Question、Answer in Chinese:Return it once before handing it over.,Change the entire section of the model to the user's language;The English version of the answer is as it should be.
    @Test fun answerInOtherLanguageIsNudgedOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About the phone.", 80), label("@e2", "Android Version 14", 300),
            label("@e3", "Used 250.53 GB / 512 GB", 400)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer(CHINESE_ANSWER)
            answer("Android version: 14 (Android Version). Storage: 250.53 GB of 512 GB is used (Used), as shown on About phone (About the phone.).")
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone on, and how much storage is used?")
        end as TaskState.Succeeded
        assertTrue(end.answer, end.answer.startsWith("Android version: 14"))
        val notice = main.requests[2].messages.withoutRuntime().last()
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(notice))
        assertTrue("translation (original)" in (notice.parts.single() as Part.Text).text)
        snapshot("n_answer_language_nudge", end, "main" to main)
    }

    // It's a different language after it's rewritten.:No more returns.,Give it up.
    @Test fun answerLanguageIsNudgedOnlyOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About the phone.", 80), label("@e2", "Android Version 14", 300),
            label("@e3", "Used 250.53 GB / 512 GB", 400)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer(CHINESE_ANSWER)
            answer(CHINESE_ANSWER)
        }
        val end = loop(main, toolDispatcher(screen)).run("What Android version is this phone on, and how much storage is used?")
        assertEquals(CHINESE_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(0, main.remaining)
        assertEquals(3, main.requests.size)
    }

    // Browser Page Ask:The sentence is on page.(Fixed English)Start,Language tip and answer language check only for user type,The Chinese answer is no return.
    @Test fun browserPageAnswerFollowsTheUserWords() = runTest {
        val attached = AttachedPage.Page("https://shop.example.com/s?k=Noise-mitigator", "Noise-mitigator - Search Results")
        val web = FakeWebPort().apply {
            title = attached.title
            page = pageText(attached.url, attached.title, "Noise-mitigating earphones B2 Pro 649 Dollar\nHead-on-headphones. C3 Max 899 Dollar")
        }
        val answer = "In this page, 700 Only in-heart-alert headsets are within the dollar. B2 Pro,Price 649 Dollar;Head-dressed. C3 Max Yes. 899 Dollar,Over budget,So choose. B2 Pro。"
        val main = fakeModel("main") {
            call("web_read_page")
            answer(answer)
        }
        val end = loop(main, toolDispatcher(FakeScreen(), web = web)).run(AttachedPage.compose(attached, "In this page, 700 Pick one inside."))
        assertEquals(answer, (end as TaskState.Succeeded).answer)
        assertEquals(2, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"In this page, 700 Pick one inside.\"" in hint)
    }

    // Browser Page with newly selected words:Words typed in the quotations of language tips,The Chinese answer is no return.
    @Test fun browserPageSteerFollowsTheUserWords() = runTest {
        browserPageSteer("Just look at this one.", quoted = "Just look at this one.")
    }

    // The interpositions are only word selection.、No typing.:Language hint to the opening phrase,The Chinese answer is no return.
    @Test fun selectionOnlySteerKeepsTheOpeningWords() = runTest {
        browserPageSteer("", quoted = "In this page, 700 Pick one inside.")
    }

    /** Pages with English titles begin in Chinese,The interpolation with the newly selected words and [words];The model answers directly to Chinese.。 */
    private suspend fun browserPageSteer(words: String, quoted: String) {
        val attached = AttachedPage.Page("https://shop.example.com/s?k=headphones", "Noise Cancelling Headphones - Search Results")
        val web = FakeWebPort().apply {
            title = attached.title
            page = pageText(attached.url, attached.title, "Noise-mitigating earphones B2 Pro 649 Dollar\nHead-on-headphones. C3 Max 899 Dollar")
        }
        val answer = "The one that was selected was the ear-dropper. B2 Pro,Price 649 Dollar,Yes. 700 Within dollar;Head-dressed. C3 Max Yes. 899 Dollar,Over budget,So choose. B2 Pro。"
        val main = fakeModel("main") { answer(answer) }
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", AttachedPage.compose(attached.copy(selection = "B2 Pro 649"), words))) }
        val end = loop(main, toolDispatcher(FakeScreen(), web = web))
            .run(RunSpec(RunId("r1"), AttachedPage.compose(attached, "In this page, 700 Pick one inside."), "thread-1"), inbox)
        assertEquals(answer, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"$quoted\"" in hint)
    }

    // I'm in. UltronPro The previous English response、One more short Chinese.:You'll be able to change the language by the whole sentence.;The quote is not a user's word.,Text where language hints are drawn,The Chinese answer is no return.
    @Test fun quotedReplyFollowsTheUserWords() = runTest {
        val goal = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, ENGLISH_REPLY), "Which one is more valuable?")
        assertNotNull(ReplyLanguage.mismatch(goal, HEADPHONES_ANSWER))
        val main = fakeModel("main") { answer(HEADPHONES_ANSWER) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(goal)
        assertEquals(HEADPHONES_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"Which one is more valuable?\"" in hint)
    }

    // The bullet leads to the English answer.:Just the typed stuff in the plug.
    @Test fun quotedSteerFollowsTheUserWords() = runTest {
        val steer = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.UltronPro, ENGLISH_REPLY), "Which one is more valuable?")
        assertNotNull(ReplyLanguage.mismatch(steer, HEADPHONES_ANSWER))
        val main = fakeModel("main") { answer(HEADPHONES_ANSWER) }
        val inbox = RunInbox().apply { send(RunInput.Steer("m1", steer)) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(RunSpec(RunId("r1"), "Let's compare these two noise-mitigating headsets.", "thread-1"), inbox)
        assertEquals(HEADPHONES_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"Which one is more valuable?\"" in hint)
    }

    // It's short.、The attachment is long English.:You'll be able to change the language by the whole sentence.;If the attachments are not user-friendly,,The Chinese answer is no return.
    @Test fun attachedFileFollowsTheUserWords() = runTest {
        val goal = AttachmentLines.compose("Let's get this straight.", listOf("/workspace/inbox/Quarterly_Financial_Report_Final_v2.pdf" to "2 KB"))
        assertNotNull(ReplyLanguage.mismatch(goal, REPORT_ANSWER))
        val main = fakeModel("main") { answer(REPORT_ANSWER) }
        val end = loop(main, toolDispatcher(FakeScreen())).run(goal)
        assertEquals(REPORT_ANSWER, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
        val hint = main.requests[0].messages.runtimeState()
        assertTrue(hint, "latest message: \"Let's get this straight.\"" in hint)
    }

    // (o) Tool Call has been omitted to text(Service does not resolve to call):Unresponding.,One back.;The model is re-routed through the tool interface and is done as usual.
    @Test fun toolCallLeakedAsTextIsNudgedOnce() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About the phone.", 80), label("@e2", "Android Version 14", 300)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            call("phone_observe")
            answer(ANDROID_14)
        }
        val end = loop(main, toolDispatcher(screen)).run("This phone is Andre.?")
        assertEquals(ANDROID_14, (end as TaskState.Succeeded).answer)
        val notice = main.requests[1].messages.withoutRuntime().last()
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(notice))
        assertTrue("`phone_observe`" in (notice.parts.single() as Part.Text).text)
        snapshot("o_tool_call_as_text_nudge", end, "main" to main)
    }

    // Back to text.:End,Do not give the user the original tag
    @Test fun toolCallLeakedTwiceEndsTheTask() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About the phone.", 80)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            answer(LEAKED_OBSERVE)
        }
        val end = loop(main, toolDispatcher(screen)).run("This phone is Andre.?")
        end as TaskState.Failed
        assertEquals(FailKind.Model, end.kind)
        assertFalse(end.reason, "<tool_call>" in end.reason)
        assertEquals(2, main.requests.size)
    }

    // Once again after normal transfer of tools.:I can always return it once.(Occasional service end problems,There's more than one long assignment.)
    @Test fun toolCallLeakAfterARealCallIsNudgedAgain() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "About the phone.", 80), label("@e2", "Android Version 14", 300)))))
        val main = fakeModel("main") {
            answer(LEAKED_OBSERVE)
            call("phone_observe")
            answer(LEAKED_OBSERVE)
            answer(ANDROID_14)
        }
        val end = loop(main, toolDispatcher(screen)).run("This phone is Andre.?")
        assertEquals(ANDROID_14, (end as TaskState.Succeeded).answer)
        assertEquals(0, main.remaining)
    }

    // That's the way it's supposed to be.,But there's no mention of any of the tools.:Hand it over normally.
    @Test fun answerAboutToolCallMarkupIsDelivered() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "Settings", 80)))))
        val explanation = "When some model writing tools are called <tool_call> Pack it up.,It's in there. <function=Toolname> and several <parameter=Parameter Name>。"
        val main = fakeModel("main") { answer(explanation) }
        val end = loop(main, toolDispatcher(screen)).run("What's the model's tool call format??")
        assertEquals(explanation, (end as TaskState.Succeeded).answer)
        assertEquals(1, main.requests.size)
    }

    // (p) Interpols interrupt the response to the current output:The word that the user saw is recorded as text-only reply in history,The plugs are behind it.,The model is asking both questions.
    @Test fun steerKeepsTheInterruptedReply() = runTest {
        val screen = ScriptedScreen(listOf(Screen(SETTINGS, listOf(label("@e1", "Bluetooth.", 80), label("@e2", "Open", 300)))))
        val main = fakeModel("main") {
            call("phone_observe")
            answer("Bluetooth is on.:Bluetooth Page Display「Open」。")
        }
        val model = InterruptibleStream(main, listOf("Let me see first.", "Let me see first. WLAN Is it open or not?"))
        val inbox = RunInbox()
        val running = async {
            AgentLoop(model, toolDispatcher(screen), SystemPrompt.identity(), clock = { CLOCK }, zone = ZoneOffset.UTC, streamReplies = true)
                .run(RunSpec(RunId("r1"), "Look at that. WLAN Is it open or not?", "thread-1"), inbox)
        }
        model.entered.await()
        inbox.send(RunInput.Steer("m1", "No, it's not. WLAN,Bluetooth."))
        val end = running.await()
        assertTrue(model.cancelled)
        assertEquals("Bluetooth is on.:Bluetooth Page Display「Open」。", (end as TaskState.Succeeded).answer)
        val seen = main.requests[0].messages
        val kept = seen.indexOfFirst { it.role == Role.Assistant }
        assertEquals(listOf(Part.Text("Let me see first. WLAN Is it open or not?")), seen[kept].parts)
        assertTrue((seen[kept + 1].parts.first() as Part.Text).text.startsWith(AgentLoop.STEER_MARKER))
        // Language hints are used by users in the plugins.,No interpolation tags
        val hint = seen.runtimeState()
        assertTrue(hint, "latest message: \"No, it's not. WLAN,Bluetooth.\"" in hint)
        snapshot("p_steer_keeps_interrupted_reply", end, "main" to main)
    }

    private companion object {
        const val LEAKED_OBSERVE = "<tool_call>\n<function=phone_observe>\n</function>\n</tool_call>"
        const val ANDROID_14 = "The Android version of this phone is... 14,It's on the phone page.。"
        const val ENGLISH_REPLY = "The first pair costs 399 dollars and has the best noise cancelling. " +
            "The second pair costs 429 dollars and is more comfortable on long flights."
        const val HEADPHONES_ANSWER = "See what you care about more.:First one's cheap. 30 United States dollars,Better to reduce the noise.;Second one's more comfortable with it.,It's a long flight.。If it's only for the price of money, you'll have to choose the first one.。"
        const val REPORT_ANSWER = "Three points are highlighted in this quarterly report.:Income increased slightly from previous quarter,Cost control is good.,Next quarter, the focus will be on expanding overseas markets。"
        const val CHINESE_ANSWER = "I've got the phone page on.：The Android version of this phone is... 14，Storage used 250.53 GB，Total 512 GB，Both numbers are on the page.。"
        const val CLOCK = 1_761_300_000_000L
        const val SETTINGS = "com.android.settings"
        const val CHAT = "com.chat"
        const val APP = "com.x"
        fun pageText(url: String, title: String, text: String) =
            PageText(url, title, text, emptyList(), emptyList(), false, null)
    }
}
