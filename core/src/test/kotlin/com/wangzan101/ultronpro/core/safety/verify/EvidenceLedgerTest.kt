package com.wangzan101.ultronpro.core.safety.verify

import com.wangzan101.ultronpro.core.screen.observation.ObsKind
import com.wangzan101.ultronpro.core.agent.FakeModel
import com.wangzan101.ultronpro.core.eval.Checks
import com.wangzan101.ultronpro.core.eval.RunFacts
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.StopReason
import com.wangzan101.ultronpro.core.run.record.Redactor
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.testing.RECORDED_TOOLS
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceLedgerTest {
    private val goal = "Which is longer than the Yangtze and Yellow River?,How long?"
    private val answer = "Longer.:Yangtze! 6300 Kilometres,Yellow River 5464 Kilometres\nBasis: 「The Yangtze all along. 6300 Kilometres」「The Yellow River is long. 5464 Kilometres」"
    private val criteria = Criteria(listOf("Answers give the length of the two rivers and compare them."), "read", fallback = false)
    private val pass = """{"checks": [{"criterion": "Answers give the length of the two rivers and compare them.", "status": "met", "quote": "6300 Kilometres"}], "verdict": "pass", "reason": "Yes."}"""
    private fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private fun filler(i: Int) = "Current Page:https://news.example.com/$i\n" + "It's not a relevant news article.。".repeat(700)

    /** Two lines of words in front of you.,There's a lot of pages in the back.:Old.「Most recently 3 Screen」They're not in the window anymore.。 */
    private fun ledger(): EvidenceLedger = EvidenceLedger().apply {
        add(2, ObsKind.Read, "https://wiki.example.com/Yangtze!", 1, "Web body(https://wiki.example.com/Yangtze!)\nThe Yangtze all along. 6300 Kilometres,It's the Asia's first river.")
        add(4, ObsKind.Read, "https://wiki.example.com/Yellow River", 2, "Web body(https://wiki.example.com/Yellow River)\nThe Yellow River is long. 5464 Kilometres")
        for (i in 1..20) add(4 + i, ObsKind.Read, "https://news.example.com/$i", 2L + i, filler(i))
    }

    @Test fun earlyPagesRelevantToTheAnswerAreChosen() {
        val l = ledger()
        val chosen = l.forAnswer(goal, answer)
        assertTrue(chosen.any { "6300" in it.text } && chosen.any { "5464" in it.text })
        // Selected by the read order;Only one that's been read recently.
        assertEquals(chosen.sortedBy { it.step }, chosen)
        assertEquals(listOf(2, 4, 24), chosen.map { it.step })
        assertEquals(true, Grounding.check(goal, answer, chosen.map { it.text }).found)
        // The extracts are given to the verification model.:There's a maximum word count.,The lines that contain answers to the truth are all there.
        val shown = Verifier.excerpts(goal, answer, chosen, EvidenceLedger.EXCERPT_CHARS)
        assertTrue(shown.sumOf { it.text.length } <= EvidenceLedger.EXCERPT_CHARS)
        assertTrue(shown.any { "The Yangtze all along. 6300 Kilometres" in it.text } && shown.any { "The Yellow River is long. 5464 Kilometres" in it.text })
    }

    @Test fun verifierPassesOnPagesReadLongAgo() = runTest {
        val m = FakeModel(reply(pass))
        val e = Evidence(freshOf(filler(20)), null, ledger(), listOf("I'm sorry.24Step web_observe() Entry into force"), protected = false)
        val v = Verifier(m, null).verify(goal, criteria, answer, e)
        assertEquals(Verdict.Pass, v.verdict)
        val body = (m.requests.single().single().parts.single() as Part.Text).text
        // Bringing in.:Step one.、Which source?、Which address?
        assertTrue(body, "\"step\":2" in body && "\"kind\":\"read\"" in body && "wiki.example.com" in body)
    }

    // The books only show what they read.:Numbers not read in the answer.,I can't prove it.
    @Test fun ledgerCannotVouchForWhatWasNeverRead() = runTest {
        val wrong = "Longer.:Yangtze! 6397 Kilometres,Yellow River 5464 Kilometres\nBasis: 「The Yangtze all along. 6397 Kilometres」「The Yellow River is long. 5464 Kilometres」"
        val l = ledger()
        assertFalse(l.forAnswer(goal, wrong).any { "6397" in it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify(goal, criteria, wrong,
            Evidence(freshOf(filler(20)), null, l, emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.NOT_IN_READS, v.reason)
        assertTrue(v.notFound.toString(), v.notFound.any { "6397" in it })
        assertFalse(Checks.grounded(wrong, l.forAnswer(goal, wrong).map { it.text }, 2, goal))
    }

    // The assistant types the input box himself(Revert)No answer to testify.
    @Test fun typedEchoCannotVouch() = runTest {
        val l = EvidenceLedger().apply {
            noteTyped("Yangtze! 6300 Kilometres")
            add(3, ObsKind.Read, "com.example.search", 1, "Current App:com.example.search\nYangtze! 6300 Kilometres\nNo results were found.")
        }
        assertFalse(l.forAnswer(goal, answer).any { "6300" in it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify(goal, criteria, answer, Evidence(freshOf(""), null, l, emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
    }

    // Just cover it up before you go in. Key;Keep the authentication code as it is.,User Ask「What's the authentication code?」I can get the time card.
    @Test fun keysAreRedactedButCodesStay() {
        val key = "sk-" + "a".repeat(30)
        val l = EvidenceLedger().apply { add(1, ObsKind.Read, null, 1, "Text message:Your authentication code 482913,5 It's working in a minute.\nKey $key") }
        val t = l.all.single().text
        assertFalse(t, key in t)
        assertTrue(t, "482913" in t)
        assertTrue(l.forAnswer("What's my authentication code?", "The authentication code is... 482913").any { "482913" in it.text })
    }

    @Test fun boundedByTotalSizeOldestFirstAndDeduplicated() {
        val l = EvidenceLedger(capChars = 10_000)
        for (i in 1..5) l.add(i, ObsKind.Read, null, i.toLong(), "I'm sorry.${i}Screen\n" + "Word".repeat(3_000))
        assertEquals(listOf(3, 4, 5), l.all.map { it.step })
        // The same original is only the last one left.,Come and update.
        l.add(9, ObsKind.Read, null, 9, "I'm sorry.4Screen\n" + "Word".repeat(3_000))
        assertEquals(listOf(3, 5, 9), l.all.map { it.step })
        assertEquals(9L, l.all.last().atMs)
    }

    // Check and check of assessments from the same record、The same way to get evidence.:There's a common view of the same answer.
    @Test fun evalAndVerifierReadTheSameLedger() {
        fun page(step: Int, url: String, text: String) =
            RunEvent.ToolResult(step.toLong(), step, "web_read_page", """{"ok":true,"url":"$url","text":"$text"}""", null, null)
        val events = listOf(RunEvent.TaskStarted(0, goal, "m")) +
            page(2, "https://wiki.example.com/cj", "The Yangtze all along. 6300 Kilometres") + page(4, "https://wiki.example.com/hh", "The Yellow River is long. 5464 Kilometres") +
            (1..8).map { page(4 + it, "https://news.example.com/$it", "It's not a relevant news article. I'm sorry.${it}Title") } +
            RunEvent.ModelReply(30, 13, "", "finish", """{"answer":${kotlinx.serialization.json.JsonPrimitive(answer)}}""", null, null, null) +
            RunEvent.Verifier(31, "pass", "{}", 13)
        val (v, f) = RecordedVerifications.pairs(events).single()
        for ((a, ok) in listOf(answer to true, answer.replace("6300", "6397") to false)) {
            val forVerifier = RecordedVerifications.ledgerSources(events, v, f, goal, a)
            val forEval = RunFacts.evidence(events, RECORDED_TOOLS, goal, a)
            assertEquals(a, ok, Grounding.check(goal, a, forVerifier).found == true)
            assertEquals(a, ok, Checks.grounded(a, forEval, 2, goal))
        }
    }

    // ---------- What's the value of it?:Verification of model determination,The code ensures it sees where it comes from. ----------

    private val shopGoal = "The valet. 9 How much?"
    private fun shop(): EvidenceLedger = EvidenceLedger().apply {
        add(2, ObsKind.Read, "https://shop.example.com/a", 1, "Web body\nMi's bracelet. 9\nSale price ¥299", title = "Mi's bracelet. 9")
        add(6, ObsKind.Read, "https://shop.example.com/b", 2, "Web body\nThe valet. 9\nSale price ¥399", title = "The valet. 9")
    }
    private val shopCriteria = Criteria(listOf("Answer the question, give me the wava. 9 The sale price."), "read", fallback = false)
    private val shopPass = """{"checks": [{"criterion": "Answer the question, give me the wava. 9 The sale price.", "status": "met", "quote": "¥299"}], "verdict": "pass", "reason": "Yes."}"""
    private val shopUnmet = """{"checks": [{"criterion": "Answer the question, give me the wava. 9 The sale price.", "status": "unmet", "quote": "¥299"}], "verdict": "fail", "reason": "¥299 It's Mi's bracelet. 9 That page."}"""

    /** Book entry for verification model(JSON)。 */
    private fun shownLedger(m: FakeModel) = (m.requests.single().single().parts.first() as Part.Text).text
        .let { kotlinx.serialization.json.Json.parseToJsonElement(it.substring(it.indexOf('{'))) }
        .let { (it as kotlinx.serialization.json.JsonObject)["ledger"] as kotlinx.serialization.json.JsonArray }
        .map { e -> (e as kotlinx.serialization.json.JsonObject).mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content } }

    // Invert:A Pages ¥299 Speaking of which. B Price。Code Only Text(¥299 I did.),Who belongs to the verification model?:
    // It's got two pages of each.(Website、Title、Step one.)And the price line.,The hint clears the rule.
    @Test fun valueFromAnotherPageIsTheModelsCallWithProvenance() = runTest {
        val wrong = "The valet. 9 Sale price ¥299。\nBasis:「¥299」"
        assertEquals(true, Grounding.check(shopGoal, wrong, shop().forAnswer(shopGoal, wrong).map { it.text }).found)
        val m = FakeModel(reply(shopUnmet))
        val v = Verifier(m, null).verify(shopGoal, shopCriteria, wrong, Evidence(freshOf("Web Title:The valet. 9\nSale price ¥399"), null, shop(), emptyList(), protected = false))
        assertEquals(Verdict.Fail, v.verdict)
        val shown = shownLedger(m)
        val a = shown.single { it["where"] == "https://shop.example.com/a" }
        assertEquals("Mi's bracelet. 9", a["title"]); assertEquals("2", a["step"]); assertTrue(a["text"]!!, "Mi's bracelet. 9\nSale price ¥299" in a["text"]!!)
        // The one that was read later.(Answer that thing you said.)- Yeah.
        assertTrue(shown.toString(), shown.any { it["title"] == "The valet. 9" && "¥399" in it["text"]!! })
        assertTrue(Verifier.PROMPT, "It's worth the answer to that." in Verifier.PROMPT && "where、title" in Verifier.PROMPT && "Same page on the other line" in Verifier.PROMPT)
        // Answers to the right question.:The code and the model are gone.
        val right = "The valet. 9 Sale price ¥399。\nBasis:「¥399」"
        val ok = Verifier(FakeModel(reply(shopPass.replace("299", "399"))), null).verify(shopGoal, shopCriteria, right,
            Evidence(freshOf("Web Title:The valet. 9\nSale price ¥399"), null, shop(), emptyList(), protected = false))
        assertEquals(Verdict.Pass, ok.verdict)
        assertTrue(Checks.grounded(right, shop().forAnswer(shopGoal, right).map { it.text }, 1, shopGoal))
    }

    // ---------- The entries that must be read ----------

    // The same page that was read later might contradict the answer.:The last time that page is going to be handed over to the checker.
    @Test fun latestReadOfTheAnswersPlaceIsAlwaysIncluded() {
        val l = EvidenceLedger().apply {
            add(2, ObsKind.Read, "https://shop.example.com/b", 1, "Web Title:The valet. 9\nSale price ¥299")
            for (i in 3..20) add(i, ObsKind.Read, "https://news.example.com/$i", 2, filler(i))
            add(21, ObsKind.Read, "https://shop.example.com/b", 3, "Web Title:The valet. 9\nSale price ¥399(Rearranged)")
            for (i in 22..24) add(i, ObsKind.Read, "https://news.example.com/$i", 4, filler(i))
        }
        val chosen = l.forAnswer(shopGoal, "The valet. 9 Sale price ¥299\nBasis:「¥299」")
        assertEquals(listOf(2, 21, 24), chosen.map { it.step })
    }

    // ---------- Enter box resonance by control ----------

    @Test fun echoIsJudgedByTheFieldNotTheText() {
        val l = EvidenceLedger().apply {
            noteTyped("Long Yangtze")
            // Input box focused:The words in the box and the connections that begin with it don't count.
            add(3, ObsKind.Read, "com.example.search", 1, "Long Yangtze\nThe length of the Yangtze is 6300 Kilometres\nLong and Yellow Rivers", inputs = listOf("Long Yangtze"), focused = "Long Yangtze")
            // Result Page:The words in the box don't count.,The same results as the search word.
            add(5, ObsKind.Read, "com.example.search", 2, "Long Yangtze\nLong Yangtze\nAll length 6211 Kilometres", inputs = listOf("Long Yangtze"))
        }
        val texts = l.forAnswer("How long is Yangtze?", "Long Yangtze 6211 Kilometres").associate { it.step to it.text }
        assertFalse(texts.toString(), texts[3].orEmpty().contains("6300"))
        assertEquals("Long Yangtze\nAll length 6211 Kilometres", texts[5])
        // Only the number in the box.,I can't prove it.
        assertFalse(Grounding.check("How long is Yangtze?", "Yangtze. 6300 Kilometres", l.forAnswer("How long is Yangtze?", "Yangtze. 6300 Kilometres").map { it.text }).found == true)
    }

    // ---------- De-emergence. ----------

    @Test fun codesNearCodeWordsAreMaskedInEitherDirection() {
        for (raw in listOf("Authentication Code 4 8 2 9 1 3,5 It's working in a minute.", "482913 It's your login authentication code.", "Text message code: 4829", "Your OTP is 7712-3390")) {
            val t = Redactor.evidence(raw)
            assertFalse(t, Regex("\\d(?:[ \\-]?\\d){3,}").containsMatchIn(t))
        }
        // And the same number of words that are not different.
        assertEquals("Sale price ¥2026,Inventory 1288 Annex", Redactor.evidence("Sale price ¥2026,Inventory 1288 Annex"))
    }

    // The words that the user fills in the input box are not entered when taking over;The assistant's playing the usual.
    @Test fun fieldsFilledByTheUserDuringTakeoverAreNotKept() {
        val l = EvidenceLedger().apply {
            noteTyped("Beijing")
            noteTakeover()
            add(9, ObsKind.Read, "com.example.app", 1, "Cell phone number\n13800138000\nBeijing\nLogin", inputs = listOf("13800138000", "Beijing"))
        }
        assertEquals("Cell phone number\nBeijing\nLogin", l.all.single().text)
    }

    // ---------- The assistant doesn't testify to what he wrote. ----------

    @Test fun agentAuthoredOutputCannotVouch() {
        fun reply(step: Int, tool: String, args: String) = RunEvent.ModelReply(step.toLong(), step, "", tool, args, null, null, null)
        fun result(step: Int, tool: String, json: String) = RunEvent.ToolResult(step.toLong(), step, tool, json, null, null)
        val events = listOf(
            reply(1, "run_command", """{"command":"echo 6300"}"""), result(1, "run_command", """{"ok":true,"exitCode":0,"output":"6300\n"}"""),
            reply(2, "write_file", """{"path":"out/a.txt","content":"Yellow River 5464 Kilometres"}"""),
            result(2, "write_file", """{"ok":true,"path":"/workspace/out/a.txt","bytesWritten":20,"size":20}"""),
            reply(3, "read_file", """{"path":"out/a.txt"}"""), result(3, "read_file", """{"ok":true,"path":"/workspace/out/a.txt","content":"Yellow River 5464 Kilometres"}"""),
        )
        val texts = RunFacts.ledger(events, RECORDED_TOOLS).all.joinToString("\n") { it.text }
        assertFalse(texts, "6300" in texts.replace("Exit Code 0", "") || "5464" in texts)
        assertTrue(texts, "/workspace/out/a.txt" in texts)
    }

    // ---------- What's the value of it?(Continuation):The lines that leave the extracts to the verification model with their names and values. ----------

    // Native App The same package name is two pages in one.:What steps are you taking?,Both pages are in their names and prices.
    @Test fun nativeAppPagesAcrossStepsKeepTheirSteps() = runTest {
        val l = EvidenceLedger().apply {
            add(5, ObsKind.Read, "com.example.shop", 1, "Current App:com.example.shop\nMi's bracelet. 9\nSale price ¥299")
            add(7, ObsKind.Read, "com.example.shop", 2, "Current App:com.example.shop\nThe valet. 9\nSale price ¥399")
        }
        val fresh = "Current App:com.example.shop\nThe valet. 9\nSale price ¥399"
        val wrong = "The valet. 9 Sale price ¥299。\nBasis:「¥299」"
        val m = FakeModel(reply(shopUnmet))
        assertEquals(Verdict.Fail, Verifier(m, null).verify(shopGoal, shopCriteria, wrong, Evidence(freshOf(fresh), null, l, emptyList(), protected = false)).verdict)
        val shown = shownLedger(m)
        assertTrue(shown.toString(), shown.any { it["step"] == "5" && "Mi's bracelet. 9\nSale price ¥299" in it["text"]!! })
        assertTrue(shown.toString(), shown.any { it["step"] == "7" && "The valet. 9\nSale price ¥399" in it["text"]!! })
    }

    // Two lines on one screen、Weather by city:Long Pages Only for Excerpt,The value of the pair is left with the name before and after it.
    @Test fun excerptKeepsTheRowAroundEachValue() {
        val rows = (1..300).joinToString("\n") { "It's not a line. $it" }
        val page = "Web body\n$rows\nMi's bracelet. 9\n¥299\nThe valet. 9\n¥399\n$rows"
        val e = obs(3, ObsKind.Read, "https://shop.example.com/list", page)
        val shown = Verifier.excerpts("Mi's bracelet. 9 ♪ And the fragrance is the ring ♪ 9 How much is it?", "The valet. 9 ¥299\nBasis:「¥299」", listOf(e), 2_000).single().text
        assertTrue(shown, shown.length < 2_000 && "Mi's bracelet. 9\n¥299\nThe valet. 9" in shown && "[Ignore" in shown)
        val cities = "Tomorrow.\nBeijing Ame! 12℃/9℃\nShanghai Vulcan 23℃/17℃\nGuangzhou Cloudy 30℃/20℃\n" + rows
        val c = Verifier.excerpts("Beijing、Shanghai、The highest temperature in Guangzhou tomorrow.", "Beijing:Highest 23℃\nBasis:City List", listOf(e.copy(text = cities)), 2_000).single().text
        assertTrue(c, "Beijing Ame! 12℃/9℃\nShanghai Vulcan 23℃/17℃" in c)
        // One page per city,The page's own title is given to the verification model
        val l = EvidenceLedger().apply {
            add(2, ObsKind.Read, "https://weather.example.com/bj", 1, "25Day(Tomorrow.) Ame! 12℃/9℃", title = "Beijing weather forecast")
            add(4, ObsKind.Read, "https://weather.example.com/sh", 2, "25Day(Tomorrow.) Vulcan 23℃/17℃", title = "Shanghai Weather Forecast")
        }
        val chosen = l.forAnswer("Beijing、Shanghai's highest temperature tomorrow.", "Beijing:Highest 23℃\nShanghai:Highest 12℃\nBasis:City forecast pages")
        assertEquals(listOf("Beijing weather forecast", "Shanghai Weather Forecast"), chosen.map { it.title })
    }

    // Not one.:There are a lot of entries that answer the truth.、Long time.,Every one is shorter,But it's all here.,The lines are all right.
    @Test fun excerptsNeverDropAnEntryWithAClaim() {
        val entries = (1..20).map { i -> obs(i, ObsKind.Read, "https://x.example.com/$i", "Word".repeat(3_000) + "\nPrice ${1000 + i} Dollar\n" + "Word".repeat(3_000)) }
        val answer = (1..20).joinToString(",") { "${1000 + it} Dollar" }
        val shown = Verifier.excerpts("", answer, entries, EvidenceLedger.EXCERPT_CHARS)
        assertEquals(20, shown.size)
        assertTrue(shown.sumOf { it.text.length } <= 20 * EvidenceLedger.MIN_EXCERPT + 20 * 40)
        for (i in 1..20) assertTrue(shown[i - 1].text, "Price ${1000 + i} Dollar" in shown[i - 1].text)
    }

    // I don't know one of the units.:¥5 + $3 = 8 Not counting.
    @Test fun unknownUnitsAreTheirOwnDimension() {
        val a = "Total 8:¥5 + $3 = 8\nBasis:「¥5」「$3」"
        assertFalse(Grounding.check("", a, listOf("Tickets. ¥5", "Drinks. $3")).found == true)
        assertTrue(Grounding.check("", "Total ¥8:¥5 + ¥3 = ¥8\nBasis:「Tickets. ¥5」「Drinks. ¥3」", listOf("Tickets. ¥5", "Drinks. ¥3")).found == true)
    }

    // The coded cover doesn't touch the unit.、Year、Number of currencies
    @Test fun codeMaskingSparesQuantities() {
        assertEquals("Text message:2026 Year 10 Monthly bill ¥1288,Total 3000 Dollar", Redactor.evidence("Text message:2026 Year 10 Monthly bill ¥1288,Total 3000 Dollar"))
        assertFalse(Redactor.evidence("Text Authentication Code 7712").contains("7712"))
    }
}
