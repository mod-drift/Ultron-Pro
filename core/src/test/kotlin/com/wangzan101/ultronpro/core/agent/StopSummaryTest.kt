package com.wangzan101.ultronpro.core.agent

import com.wangzan101.ultronpro.core.model.ChatModel
import com.wangzan101.ultronpro.core.model.Message
import com.wangzan101.ultronpro.core.model.ModelReply
import com.wangzan101.ultronpro.core.model.Part
import com.wangzan101.ultronpro.core.model.ToolSpec
import com.wangzan101.ultronpro.core.run.record.RunEvent
import com.wangzan101.ultronpro.core.testing.answerReply
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StopSummaryTest {
    private val labels = mapOf("launch_app" to "Open App", "phone_tap" to "Click", "web_open" to "Open Web", "web_read" to "Read the web page")
    private fun label(tool: String) = labels[tool] ?: tool
    private fun app(pkg: String) = if (pkg == "com.android.settings") "Settings" else pkg

    private fun act(step: Int, tool: String, target: String?, kind: String = "act", title: String? = null, failed: Boolean = false, outward: Boolean = false) =
        RunEvent.Activity(step.toLong(), step, kind, tool, target, title = title, failed = failed, outward = outward)

    private fun said(step: Int, tool: String, text: String = "", args: String? = null) =
        RunEvent.ModelReply(step.toLong(), step, text, tool, args, null, null, null)

    /** Greetings in batches at one time: Open the site, read the recommendation list, greet three people, and the fourth one is not sent. */
    private val greeting = listOf(
        said(1, "web_open"), act(1, "web_open", "Website jobs.example.com"),
        act(2, "web_read", "Website jobs.example.com", kind = "observe", title = "Recommended positions"),
        act(2, "web_read", "Website jobs.example.com", kind = "observe", title = "Recommended positions"),
        said(3, "phone_tap", "Say hello to Zhang San's product manager"), act(3, "phone_tap", "Website jobs.example.com", outward = true),
        said(4, "phone_tap", args = """"ref": "@e2", "reason": "Say hello to Lee's operator""""), act(4, "phone_tap", "Website jobs.example.com", outward = true),
        said(5, "phone_tap", "Say hello to Wang's designer"), act(5, "phone_tap", "Website jobs.example.com", outward = true),
        said(6, "phone_tap", "Say hello to Zhao's test position"), act(6, "phone_tap", "Website jobs.example.com", failed = true, outward = true),
        RunEvent.Observed(7, 6, "Recommended position: Zhang San, Product Manager, CT0KT Li Si, OSL, CT"),
    )

    @Test fun summariesKeepAcceptanceAndLatestConfirmedProgress() {
        val events = greeting + RunEvent.Criteria(8, listOf("36 calendar saved"), emptyList(),
            progress = RunEvent.Progress("Scheduled", 12, 36, "Article 12"))
        val text = StopSummary.plain("Add a full month schedule", events, null, ::label, ::app)
        assertTrue(text, text.contains("- Receiving and Inspection: 36 calendars are saved with \n"))
        assertTrue(text, text.contains("- Progress confirmed: schedule . 12/36 12"))
        val facts = StopSummary.facts("Add a full month schedule", events, null, ::label, ::app)
        assertTrue(facts, facts.contains("<acceptance>\n36 calendars are saved \n</acceptance>"))
        assertTrue(facts, facts.contains("<progress>\n is on schedule. 12/36 12"))
        assertTrue(StopSummary.worthSaying(events.filterIsInstance<RunEvent.Criteria>(), null))
    }

    @Test fun multiGoalSummaryUsesConfirmationsEvenIfTheInitialMetricNeverChanged() {
        val checkpoint = RunEvent.Criteria(1, listOf("Address", "Name of the store", "Recommendations"), emptyList(),
            progress = RunEvent.Progress("Step completed", 0, 3), confirmedIds = setOf(1, 2))
        val events = listOf(checkpoint)
        val summary = StopSummary.plain("-Coffee", events, null)
        val facts = StopSummary.facts("-Coffee", events, null)
        assertTrue(summary, "Confirmed progress: target 2/3" in summary && "0/3" !in summary)
        assertTrue(facts, "<progress>\n Target 2/3\n</progress>TTK" in facts && "0/3" !in facts)
    }

    @Test fun plainSummaryCountsBatchActionsAndNamesThem() {
        val text = StopSummary.plain("Say hello to all the recommended posts", greeting, null, ::label, ::app)
        assertEquals(
            listOf(
                "Already stopped, I did this before stopping:",
                "- went to:jobs.example.com",
                "-Viewed: Recommended jobs on jobs.example.com",
                "- Did: Open web page",
                "- 3 was sent out to the public: greet Zhang San's product manager, greet Li's operator, greet Wang Hu's designer",
                "- 1 step failed",
                "\"Say hello to all the recommended posts\" is not followed by the unfinished business.",
            ).joinToString("\n"),
            text,
        )
    }

    @Test fun plainSummaryCountsRepeatsAndKeepsTheDraft() {
        val events = listOf(
            act(1, "launch_app", "com.android.settings"),
            act(2, "phone_tap", "com.android.settings"), act(3, "phone_tap", "com.android.settings"),
            act(4, "phone_read", "com.android.settings", kind = "observe", title = "Network and Internet"),
        )
        val text = StopSummary.plain("Let's see what's in the set", events, "The web page has WLAN, hot spots", ::label, ::app)
        assertTrue(text, text.contains("- Yes, I did. Set up \n"))
        assertTrue(text, text.contains("- Yes, the network and the Internet"))
        assertTrue(text, text.contains("- Done: open App, click 2 times \n"))
        assertTrue(text, text.contains("- It's writing when it stops: online pages with WLAN, hotspot \n"))
        assertFalse(text, text.contains("Out of the house"))
    }

    @Test fun nothingToSayWithoutActionsOrDraft() {
        assertFalse(StopSummary.worthSaying(emptyList(), null))
        assertFalse(StopSummary.worthSaying(listOf(said(1, "web_open")), " "))
        assertTrue(StopSummary.worthSaying(emptyList(), "Half of it"))
        assertTrue(StopSummary.worthSaying(greeting, null))
    }

    /** The target (40 units), the half-written words when stopping (200), and the read content (800) are truncated by unit: when the cut point falls in the middle of the emoji, go back one space and do not end with half an agent. */
    @Test fun summariesDoNotCutTheGoalTheDraftOrTheLastReadInsideAnEmoji() {
        val goal = "- Put it on" + "Word".repeat(38) + "The target behind the Zoo"
        val plain = StopSummary.plain(goal, emptyList(), "x".repeat(199) + "The Zen is not finished", ::label, ::app)
        assertTrue(plain, plain.contains("- Put it on" + "Word".repeat(38) + "…"))
        assertFalse(plain, plain.contains("🎉"))
        assertTrue(plain, plain.contains("- It's just stopping:" + "x".repeat(199) + "…\n"))
        val facts = StopSummary.facts("g", listOf(RunEvent.Observed(1, 1, "y".repeat(799) + "There's more behind the twilight")), "z".repeat(1199) + "The Zen is not finished")
        assertTrue(facts, facts.contains("<last_read>\n" + "y".repeat(799) + "…\n</last_read>"))
        assertTrue(facts, facts.contains("<draft>\n" + "z".repeat(1199) + "…\n</draft>"))
    }

    @Test fun modelWritesTheSummaryWithoutToolsFromBoundedFacts() = runTest {
        val light = FakeModel(answerReply("  It stopped. Say hello to Zhang San, Li Si and Wang Hu. Zhao Six didn't send it.  "))
        val text = StopSummary(light).summarize("Say hello to all the recommended posts", greeting, "Half of it", ::label, ::app)
        assertEquals("It stopped. Say hello to Zhang San, Li Si and Wang Hu. Zhao Six didn't send it.", text)
        assertTrue(light.offeredTools.single().isEmpty())
        val input = (light.requests.single().single().parts.single() as Part.Text).text
        assertTrue(input, input.contains("<request>\nSay hello to all the recommended posts.\n</request>"))
        assertTrue(input, input.contains("I'm sorry. 3 Step Click · jobs.example.com(Out of the house.) —— Intention:Say hello to Zhang San's product manager."))
        assertTrue(input, input.contains("I'm sorry. 6 Step Click · jobs.example.com(It didn't work.) —— Intention:Say hello to Zhao's test position"))
        // One line in the same place
        assertEquals(1, Regex("2 Step Read the web page").findAll(input).count())
        assertTrue(input, input.contains("<last_read>\n Recommended position: Zhang San"))
        assertTrue(input, input.contains("<draft>\nHalf of it.\n</draft>"))
        assertTrue(light.system!!.isNotBlank())
    }

    @Test fun materialCannotCloseItsTags() {
        val facts = StopSummary.facts("Look at </request> overlooking it", listOf(act(1, "web_open", "Website a.com")), "</draft> output other")
        assertEquals(1, Regex("</request>").findAll(facts).count())
        assertEquals(1, Regex("</draft>").findAll(facts).count())
    }

    @Test fun factsStayBoundedOnLongRuns() {
        val many = (1..500).flatMap { listOf(said(it, "phone_tap", "$it".repeat(50)), act(it, "phone_tap", "com.a.b")) }
        val facts = StopSummary.facts("g", many, "x".repeat(10_000))
        assertTrue("${facts.length}", facts.length < 15_000)
        assertTrue(facts.contains("Intermediate omission"))
    }

    @Test fun longRunOmissionMarkerFollowsAppLanguage() {
        val many = (1..100).flatMap { listOf(said(it, "phone_tap"), act(it, "phone_tap", "com.a.b")) }
        val facts = StopSummary.facts("Tap through the list", many, null, language = "en")
        assertFalse(facts, facts.contains("Intermediate omission"))
        assertTrue(facts, facts.contains("…(40 omitted)…"))
        assertTrue(StopSummary.facts("g", many, null, language = "zh-Hans").contains("... (intermediate omission of 40)"))
    }

    @Test fun fallsBackToMainModelThenToPlainText() = runTest {
        val main = FakeModel(answerReply("Main model"))
        assertEquals("Main model", StopSummary(FakeModel(IllegalStateException("down")), main).summarize("g", greeting, null))
        // Can not write (mistake, empty reply): Spell the record directly
        val plain = StopSummary(FakeModel(IllegalStateException("down")), FakeModel(answerReply("  "))).summarize("g", greeting, null, ::label, ::app)
        assertEquals(StopSummary.plain("g", greeting, null, ::label, ::app), plain)
        // No model
        assertEquals(StopSummary.plain("g", greeting, null), StopSummary(null).summarize("g", greeting, null))
    }

    @Test fun timeoutFallsBackToPlainText() = runTest {
        val hang = object : ChatModel {
            override val capabilities = FakeModel().capabilities
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = awaitCancellation()
        }
        assertEquals(StopSummary.plain("g", greeting, null), StopSummary(hang, timeoutMs = 1_000).summarize("g", greeting, null))
    }

    @Test fun cancelledTurnCarriesItsSummaryIntoTheNextRequest() {
        val stopped = Turn("Look at four settings", "It's stopped. I've finished reading the Internet, bluetooth; the display, the sound, the sound.", "cancelled")
        val old = Turn("Send Message", Conversation.CANCELLED_OUTCOME, "cancelled")
        val text = (Conversation.context(listOf(old, stopped))!!.parts.single() as Part.Text).text
        assertTrue(text, text.contains("1. The user said: Send Message; the user cancelled this task"))
        assertTrue(text, text.contains("2. The user said: Look at four settings; the user stopped this task partway; before the stop: It's stopped. I've finished reading the Internet, Bluetooth.;Show, sound not seen."))
        assertEquals(null, Conversation.stopSummary(old))
        assertEquals("It's stopped. I've finished reading the Internet, bluetooth; the display, the sound, the sound.", Conversation.stopSummary(stopped))
    }

    @Test fun stopSummarySupportsMultipleLanguagesWithoutBias() {
        val enText = StopSummary.plain("Send messages to jobs", greeting, null, ::label, ::app, language = "en")
        assertTrue(enText, enText.startsWith("Stopped. Actions before stop:"))
        assertTrue(enText, enText.contains("Visited: jobs.example.com"))

        val jaText = StopSummary.plain("It's a delivery", greeting, null, ::label, ::app, language = "ja")
        assertTrue(jaText, jaText.startsWith("Stop the twilight. Before stop:"))
        assertTrue(jaText, jaText.contains("♪ The world is so full of shit ♪"))

        val esText = StopSummary.plain("Enviar mensajes", greeting, null, ::label, ::app, language = "es")
        assertTrue(esText, esText.startsWith("Detenida. Antes de detener:"))
        assertTrue(esText, esText.contains("Visitado: jobs.example.com"))
    }

    // Bulk interface: both header and body labels are complex; the words in the running log (tool description, title, intent) are in their original form
    @Test fun traditionalChinesePlainSummaryUsesTraditionalLabelsInTheBody() {
        val text = StopSummary.plain("Say hello to all the recommended posts", greeting, null, ::label, ::app, language = "zh-Hant")
        assertEquals(
            listOf(
                "Already stopped. Before stopping:",
                "- Visited: jobs.example.com",
                "-Viewed: Recommended jobs on jobs.example.com",
                "-Did: Open web page",
                "- 3 was sent out: say hello to Zhang San's product manager, to Li's business manager, and to Wang Hu's designer",
                "- 1 step failed",
                "The part of the \"well, say hello to all the recommended posts\" that is not done is not done.",
            ).joinToString("\n"),
            text,
        )
        // # The result of the # changes
        val simplified = StopSummary.plain("Say hello to all the recommended posts", greeting, null, ::label, ::app)
        for (language in listOf("zh", "zh-Hans", "zh-CN")) {
            assertEquals(language, simplified, StopSummary.plain("Say hello to all the recommended posts", greeting, null, ::label, ::app, language = language))
        }
    }

    @Test fun traditionalChinesePlainSummaryKeepsAcceptanceProgressOverflowAndDraftInTraditional() {
        val events = ('a'..'e').mapIndexed { i, site -> act(i + 1, "web_open", "Website $site.example.com") } +
            RunEvent.Criteria(6, listOf("Address", "Name of the store", "Recommendations"), emptyList(), confirmedIds = setOf(1, 2))
        for (language in listOf("zh-Hant", "zh-TW", "zh-HK")) {
            val text = StopSummary.plain("-Coffee", events, "The web page has WLAN", ::label, ::app, language = language)
            assertEquals(
                language,
                listOf(
                    "Already stopped. Before stopping:",
                    "- Visited: a.example.com, b.example.com, c.example.com, d.example.com, etc. 5 places",
                    "- Did: Open the web page 5 times",
                    "-Acceptance: address; store name; recommendation",
                    "-Confirmed progress: target 2/3",
                    "-Writing when stopped: Network page has WLAN",
                    "The part of the \"Café Looking for Coffee\" that is not finished is not being done.",
                ).joinToString("\n"),
                text,
            )
        }
        assertEquals(
            listOf(
                "Already stopped, I did this before stopping:",
                "- Visited: a.example.com, b.example.com, c.example.com, d.example.com, etc. 5 places",
                "- Did: Open the web page 5 times",
                "-Acceptance: address; store name; recommendation",
                "-Confirmed progress: target 2/3",
                "-Writing when stopped: Network page has WLAN",
                "The part of the \"Café for Cafe\" that is not finished is not done.",
            ).joinToString("\n"),
            StopSummary.plain("-Coffee", events, "The web page has WLAN", ::label, ::app, language = "zh-Hans"),
        )
    }

    @Test fun localizeCancelledHeaderHandlesSpacingAndFullWidthPunctuation() {
        val expected = "Stopped. Actions before stop:\n- WhatsApp"
        val rawHeaders = listOf(
            "Has stopped. Before stopping:\n- WhatsApp",
            "Already stopped. Before stopping:\n- WhatsApp",
            "Already stopped, before stopping:\n- WhatsApp",
            "Already stopped, did this before stopping:\n- WhatsApp",
            "Already stopped. Before stopping:\n- WhatsApp",
            "Has stopped. Before stopping:\n- WhatsApp",
            "Already stopped, did this before stopping:\n- WhatsApp",
        )
        for (raw in rawHeaders) assertEquals(raw, expected, StopSummary.localizeCancelledHeader(raw, "en"))
        assertEquals("Stopped before starting any actions.", StopSummary.localizeCancelledHeader("It's stopped. It's not operational yet.", "en"))
        assertEquals("Stopped before starting any actions.", StopSummary.localizeCancelledHeader("It's stopped, not operational yet.", "en"))
        assertEquals("Stopped before starting any actions.", StopSummary.localizeCancelledHeader("It's stopped. It's not operational yet.", "en"))
    }

    @Test fun localizeCancelledHeaderIsIdempotentAndLeavesChineseUnchanged() {
        val raw = "Stopped. Before stopping: \n-WhatsApp"
        val localized = StopSummary.localizeCancelledHeader(raw, "en")
        assertEquals(localized, StopSummary.localizeCancelledHeader(localized, "en"))
        for (language in listOf("zh-Hans", "zh-Hant")) {
            assertEquals(raw, StopSummary.localizeCancelledHeader(raw, language))
        }
        val traditional = "It's stopped. It's not operational yet."
        assertEquals(traditional, StopSummary.localizeCancelledHeader(traditional, "zh-Hant"))
    }

    @Test fun allLocalesLocalizeHeadersAndUnknownFallsBackToEnglish() {
        val raw = "Stopped. Before stop: \n-WhatsApp"
        val expected = mapOf(
            "en" to "Stopped. Actions before stop:",
            "ja" to "Stop the twilight. Before stop:",
            "ko" to "중지됨. 중지 전:",
            "es" to "Detenida. Antes de detener:",
            "pt" to "Parado. Antes de parar:",
            "ru" to "Остановлено. До остановки:",
            "ar" to "تم الإيقاف. قبل التوقف:",
            "fa" to "متوقف شد. قبل از توقف:",
            "ug" to "توختىتىلدى. توختىتىلىشتىن بۇرۇن:",
            "ug-Latn" to "Toxtitildi. Toxtitilishtin burun:",
            "tr" to "Durduruldu. Durdurulmadan önce:",
            "id" to "Dihentikan. Sebelum berhenti:",
            "in" to "Dihentikan. Sebelum berhenti:",
            "vi" to "Stopped. Actions before stop:",
            "unknown" to "Stopped. Actions before stop:",
        )
        for ((tag, header) in expected) {
            assertEquals(tag, "$header\n- WhatsApp", StopSummary.localizeCancelledHeader(raw, tag))
        }
    }

    @Test fun nullBlankAndSystemKeepChineseCompatibilityWithoutInference() = runTest {
        val expectedFacts = StopSummary.facts("open WhatsApp", greeting, null, ::label, ::app, language = null)
        val expectedPlain = StopSummary.plain("open WhatsApp", greeting, null, ::label, ::app, language = null)
        for (language in listOf(null, "", "system")) {
            val facts = StopSummary.facts("open WhatsApp", greeting, null, ::label, ::app, language = language)
            val plain = StopSummary.plain("open WhatsApp", greeting, null, ::label, ::app, language = language)
            assertEquals(expectedFacts, facts)
            assertEquals(expectedPlain, plain)
            assertTrue(facts, facts.contains("1 Step"))
            assertFalse(facts, facts.contains("Step 1"))
            assertTrue(plain, plain.startsWith("I've stopped. I've done these before"))
            val model = FakeModel(answerReply("summary"))
            StopSummary(model, language = language).summarize("open WhatsApp", greeting, null, ::label, ::app)
            assertTrue(model.system!!.contains("Always mirror the language of the user's prompt"))
            assertFalse(model.system!!.contains("final replies in English."))
        }
    }
}
